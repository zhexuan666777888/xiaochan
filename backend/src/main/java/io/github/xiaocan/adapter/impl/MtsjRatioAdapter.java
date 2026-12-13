package io.github.xiaocan.adapter.impl;

import io.github.xiaocan.adapter.RatioRebatePlatformAdapter;
import io.github.xiaocan.model.StoreActivityKey;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.service.XiaoChanService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 小蚕「美团赏金」按比例返适配器。
 *
 * <h3>为什么不能按"游标是否推进"来停页</h3>
 * 上游 {@code SilkwormFusion.FusionService.GetMeiTuanPromotions} 的 {@code pv_id} 是
 * <b>服务端会话级分页令牌</b>：同一游标反复回传，服务端会持续返回<b>后续页</b>，
 * 而响应体里的 {@code pv_id} 往往原样回显（== 传入值）。
 * 实测（无锡惠山万达，2026-09-21）：连续回传同一游标可稳定取到 9 页共 167 条不同活动；
 * 一旦按「返回游标 == 传入游标 就 break」，池子只剩 40 条，覆盖率 24% —— 这正是
 * 「常态页无结果、搜索时才有」的根因。
 *
 * <p>因此这里改为<b>按"本页是否带来新活动"驱动翻页</b>：只要还有新数据就继续翻，
 * 连续 {@link #MAX_EMPTY_ROUNDS} 轮无新增才认为池子耗尽。该策略对两种游标语义
 * （服务端推进 / 回显）都成立。
 */
@Slf4j
@Component
public class MtsjRatioAdapter implements RatioRebatePlatformAdapter {

    /**
     * 常态翻页上限：10页游标。配合连续2页无新增与5km配送距离熔断，通常4~6页即可完成全量覆盖。
     */
    private static final int MAX_PAGES = 10;

    /** 连续多少轮"本页无新数据"才判定池子耗尽 */
    private static final int MAX_EMPTY_ROUNDS = 2;

    /** 单页失败重试次数（上游会间歇性返回 code=1 内部错误） */
    private static final int PAGE_RETRY = 2;

    /** 翻页自适应节流间隔（80ms），降低被风控概率并保证快速响应 */
    private static final long PAGE_INTERVAL_MS = 80L;

    /** 重试前的等待 */
    private static final long RETRY_INTERVAL_MS = 300L;

    @Resource
    private XiaoChanService xiaoChanService;

    @Override
    public String getPlatformCode() {
        return "MEITUAN_SHANGJIN";
    }

    @Override
    public String getPlatformName() {
        return "美团赏金";
    }

    @Override
    public List<StoreInfo> fetchRatioStores(String longitude, String latitude, String keyword) {
        try {
            if (StringUtils.isNotBlank(keyword)) {
                return fetchByKeyword(longitude, latitude, keyword);
            }
            return fetchForStack(longitude, latitude, null, null, ignored -> {}).stores();
        } catch (Exception e) {
            log.error("拉取美团赏金比例返异常", e);
        }
        return Collections.emptyList();
    }

    /** 有搜索词时走上游搜索接口（结果已高度相关，无需翻页） */
    private List<StoreInfo> fetchByKeyword(String longitude, String latitude, String keyword) {
        XcMeituanshangjinDTO dto = new XcMeituanshangjinDTO();
        dto.setLongitude(longitude);
        dto.setLatitude(latitude);
        dto.setName(keyword);
        XcMeituanshangjinPageVO vo = xiaoChanService.getXcMeituanshangjinPageVO(dto);
        if (vo == null || vo.getStoreInfos() == null) {
            return Collections.emptyList();
        }
        return vo.getStoreInfos().stream()
                .filter(s -> s.getRebateRatio() != null)
                .toList();
    }

    public record PageResult(List<StoreInfo> stores, String issue) {}

    /** 工作线程没有前端请求上下文，必须显式带上已验证的地址及城市。 */
    public PageResult fetchForStack(String longitude, String latitude, Long locationId, Integer cityCode,
                                    java.util.function.Consumer<List<StoreInfo>> progress) {
        Map<StoreActivityKey, StoreInfo> uniq = new LinkedHashMap<>();
        String pvId = "";
        int emptyRounds = 0;
        String issue = null;

        for (int page = 0; page < MAX_PAGES; page++) {
            XcMeituanshangjinPageVO vo = fetchPageWithRetry(longitude, latitude, pvId, page, locationId, cityCode);
            String source = xiaoChanService.consumeQuerySource();
            if ("snapshot".equals(source) || "none".equals(source) || "stale".equals(source)) {
                // 该回退列表可能混有其他来源的历史赏金，不得重新打成美团实时库存。
                issue = uniq.isEmpty() ? "unavailable" : "partial";
                break;
            }
            if (vo == null) {
                // 逐页容错：某一页请求失败时保留前面已拿到的数据。
                log.warn("美团赏金第 {} 页拉取失败，保留已获取的 {} 条（不再整体丢弃）", page + 1, uniq.size());
                issue = uniq.isEmpty() ? "unavailable" : "partial";
                break;
            }
            if (vo.getStoreInfos() == null || vo.getStoreInfos().isEmpty()) {
                log.debug("美团赏金翻页终止：第 {} 页无数据", page + 1);
                break;
            }

            int before = uniq.size();
            Integer pageLastDist = null;
            int pageDistCount = 0;
            int pageOver5kmCount = 0;

            for (StoreInfo s : vo.getStoreInfos()) {
                Integer dist = s.getDistance();
                if (dist != null) {
                    pageLastDist = dist;
                    pageDistCount++;
                    if (dist > 5000) {
                        pageOver5kmCount++;
                    }
                }
                if (s.getRebateRatio() == null) {
                    continue;
                }
                uniq.put(StoreActivityKey.from(s), s);
            }
            if (uniq.size() > before) progress.accept(List.copyOf(uniq.values()));

            // 1. 增量动态熔断：连续 2 页无新增有效赏金门店，即刻退出
            if (uniq.size() == before) {
                if (++emptyRounds >= MAX_EMPTY_ROUNDS) {
                    log.info("美团赏金翻页终止：连续 {} 轮无新增，池子耗尽于第 {} 页，共 {} 条",
                            emptyRounds, page + 1, uniq.size());
                    break;
                }
            } else {
                emptyRounds = 0;
            }

            // 2. 距离熔断：若当前页门店距离已超过配送半径（5km），即刻退出循环，避免无效探测
            if (pageDistCount > 0 && ((pageLastDist != null && pageLastDist > 5000 && (pageOver5kmCount >= (pageDistCount + 2) / 3 || pageLastDist > 8000)) || pageOver5kmCount == pageDistCount)) {
                log.info("美团赏金翻页熔断：第 {} 页门店距离已超过配送半径 5km (末尾距离: {}m)，终止继续探测，当前获取 {} 条",
                        page + 1, pageLastDist, uniq.size());
                break;
            }

            // 关键：即使上游回显同一游标也要继续回传，服务端会推进到下一页
            if (StringUtils.isNotBlank(vo.getPagePvId())) {
                pvId = vo.getPagePvId();
            }

            // 自适应节流：首页不休眠，后续页按 80ms 节流
            if (page > 0) {
                try {
                    Thread.sleep(PAGE_INTERVAL_MS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    issue = "partial";
                    break;
                }
            }
        }

        log.info("美团赏金比例返池拉取完成: 去重后 {} 条", uniq.size());
        return new PageResult(new ArrayList<>(uniq.values()), issue);
    }

    /**
     * 取一页数据，失败自动重试。全部尝试失败返回 null（由调用方决定是否保留已有数据）。
     */
    private XcMeituanshangjinPageVO fetchPageWithRetry(String longitude, String latitude, String pvId, int page,
                                                        Long locationId, Integer cityCode) {
        for (int attempt = 1; attempt <= PAGE_RETRY; attempt++) {
            try {
                XcMeituanshangjinDTO dto = new XcMeituanshangjinDTO();
                dto.setLongitude(longitude);
                dto.setLatitude(latitude);
                dto.setLocationId(locationId);
                dto.setCityCode(cityCode);
                dto.setPvId(pvId);
                XcMeituanshangjinPageVO vo = xiaoChanService.getXcMeituanshangjinPageVO(dto);
                if (vo != null) {
                    return vo;
                }
            } catch (Exception e) {
                log.warn("美团赏金第 {} 页第 {}/{} 次请求失败: {}", page + 1, attempt, PAGE_RETRY, e.getMessage());
                if (attempt < PAGE_RETRY) {
                    try {
                        Thread.sleep(RETRY_INTERVAL_MS);
                    } catch (InterruptedException ignored) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                }
            }
        }
        return null;
    }
}
