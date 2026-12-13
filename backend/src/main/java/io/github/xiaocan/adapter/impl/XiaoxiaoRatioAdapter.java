package io.github.xiaocan.adapter.impl;

import io.github.xiaocan.adapter.RatioRebatePlatformAdapter;
import io.github.xiaocan.http.XiaoxiaoHttp;
import io.github.xiaocan.model.StoreActivityKey;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.util.*;
import java.util.function.Consumer;

/**
 * 晓晓返利平台适配器
 * <p>
 * 接入晓晓优选小程序外卖霸王餐比例返现活动。
 * 支持免登录/配置 token 抓取，翻页采用"本页是否带来新活动驱动 + 5km距离熔断"，
 * 具备逐页失败容错与自适应防风控节流。
 */
@Slf4j
@Component
public class XiaoxiaoRatioAdapter implements RatioRebatePlatformAdapter {

    /** 翻页最大页数 */
    private static final int MAX_PAGES = 10;

    /** 连续多少轮无新增有效赏金门店判定池子耗尽 */
    private static final int MAX_EMPTY_ROUNDS = 2;

    /** 单页翻页节流间隔（120ms），保护上游风控并保证并发吞吐 */
    private static final long PAGE_INTERVAL_MS = 120L;

    @Resource
    private io.github.xiaocan.service.UserService userService;

    @Value("${system.xiaoxiao.token:}")
    private String xiaoxiaoToken;

    /**
     * 行政区划代码兜底（如 320206）。晓晓列表接口实测不带 adCode 时返回空列表，
     * 有地址或显式城市参数时优先使用该次查询的城市，未指定时使用此配置。
     */
    @Value("${system.xiaoxiao.ad-code:320206}")
    private String xiaoxiaoAdCode;

    @Value("${system.xiaoxiao.enabled:true}")
    private boolean enabled;

    /** 跨用户回退开关（亲友模式默认开）：关闭后用户未配置晓晓 token 时不再借用机主的 token */
    @Value("${system.xiaoxiao-fallback-owner-token:true}")
    private boolean fallbackOwnerToken;

    @Override
    public String getPlatformCode() {
        return "XIAOXIAO";
    }

    @Override
    public String getPlatformName() {
        return "晓晓返利";
    }

    @Override
    public List<StoreInfo> fetchRatioStores(String longitude, String latitude, String keyword) {
        if (!enabled) {
            log.debug("晓晓返利适配器已禁用，跳过拉取");
            return Collections.emptyList();
        }
        String token = resolveToken();
        if (StringUtils.isBlank(token)) {
            log.warn("晓晓 token 未配置，上游未登录时仅返回模拟占位假数据，跳过拉取");
            return Collections.emptyList();
        }

        try {
            if (StringUtils.isNotBlank(keyword)) {
                return fetchByKeyword(token, longitude, latitude, keyword, true, xiaoxiaoAdCode);
            }
            return fetchAllByPaging(token, longitude, latitude, true, xiaoxiaoAdCode);
        } catch (Exception e) {
            log.error("拉取晓晓返利异常: lon={}, lat={}, keyword={}", longitude, latitude, keyword, e);
            return Collections.emptyList();
        }
    }

    /**
     * 按活动类型拉取晓晓门店（监控任务/免单判定用，参照 WmmtService.fetchWmStoreInfos 模式）。
     * <p>
     * keyword 非空走关键词搜索（单页 20 条，监控指定门店足够），否则翻页拉全量池；
     * 拉取不做比例返过滤，最后按 storeType 过滤返回（XX_MANJIAN=满减，XX_MTSJ=比例返）。
     */
    public List<StoreInfo> fetchStoreInfos(StoreTypeEnum storeType,
                                           io.github.xiaocan.model.entity.LocationEntity location,
                                           String keyword) {
        if (!enabled) {
            return Collections.emptyList();
        }
        String token = resolveToken(location, null);
        if (StringUtils.isBlank(token)) {
            log.warn("晓晓 token 未配置，跳过 {} 类型拉取", storeType);
            return Collections.emptyList();
        }
        String longitude = location.getLongitude();
        String latitude = location.getLatitude();
        String adCode = resolveAdCode(location.getCityCode());
        try {
            List<StoreInfo> all;
            if (StringUtils.isNotBlank(keyword)) {
                all = fetchByKeyword(token, longitude, latitude, keyword, false, adCode);
            } else {
                all = fetchAllByPaging(token, longitude, latitude, false, adCode);
            }
            return all.stream()
                    .filter(s -> s.getStoreTypeEnum() == storeType)
                    .toList();
        } catch (Exception e) {
            log.error("拉取晓晓门店异常: storeType={}, lon={}, lat={}, keyword={}", storeType, longitude, latitude, keyword, e);
            return Collections.emptyList();
        }
    }

    /**
     * 关键词搜索晓晓全部活动类型（聚合搜索/找同店用，比例返与满减都返回）。
     */
    public List<StoreInfo> searchAllActivities(String longitude, String latitude, String keyword) {
        if (!enabled) {
            return Collections.emptyList();
        }
        String token = resolveToken();
        if (StringUtils.isBlank(token)) {
            return Collections.emptyList();
        }
        try {
            return fetchByKeyword(token, longitude, latitude, keyword, false, xiaoxiaoAdCode);
        } catch (Exception e) {
            log.error("晓晓聚合搜索异常: lon={}, lat={}, keyword={}", longitude, latitude, keyword, e);
            return Collections.emptyList();
        }
    }

    /**
     * 拉取晓晓满减活动池（叠加管线基准侧/比价用）：翻页拉全量活动后仅保留满减类型。
     */
    public List<StoreInfo> fetchManjianStores(String longitude, String latitude) {
        if (!enabled) {
            return Collections.emptyList();
        }
        String token = resolveToken();
        if (StringUtils.isBlank(token)) {
            return Collections.emptyList();
        }
        try {
            return fetchAllByPaging(token, longitude, latitude, false, xiaoxiaoAdCode).stream()
                    .filter(s -> s.getStoreTypeEnum() == StoreTypeEnum.XX_MANJIAN)
                    .toList();
        } catch (Exception e) {
            log.error("拉取晓晓满减异常: lon={}, lat={}", longitude, latitude, e);
            return Collections.emptyList();
        }
    }

    /** 一次翻页的合并产物：满减池（叠加基准侧）+ 比例返池（叠加目标侧） */
    public record XiaoxiaoCombinedResult(List<StoreInfo> manjianStores, List<StoreInfo> ratioStores, String issue) {
        public XiaoxiaoCombinedResult(List<StoreInfo> manjianStores, List<StoreInfo> ratioStores) {
            this(manjianStores, ratioStores, null);
        }

        public XiaoxiaoCombinedResult {
            manjianStores = manjianStores == null ? Collections.emptyList() : manjianStores;
            ratioStores = ratioStores == null ? Collections.emptyList() : ratioStores;
        }
    }

    /**
     * 一次翻页同时产出「满减池 + 比例返池」。
     * <p>
     * 旧流程同一轮叠加分析会按两种语义各翻最多 10 页（info.log 实测 152+149 两份并行），
     * 上游请求量翻倍还叠加风控风险。合并为一次全量翻页后按活动类型在内存里分流：
     * 满减池与 {@link #fetchManjianStores} 完全同口径；比例返池因全量翻页看到的活动
     * 更多，覆盖率只会比旧的 ratioOnly 模式持平或更好。
     */
    public XiaoxiaoCombinedResult fetchCombinedStores(String longitude, String latitude) {
        return fetchCombinedStores(longitude, latitude, null);
    }

    public XiaoxiaoCombinedResult fetchCombinedStores(String longitude, String latitude, String customToken) {
        return fetchCombinedStores(longitude, latitude, customToken, null);
    }

    public XiaoxiaoCombinedResult fetchCombinedStores(String longitude, String latitude, String customToken,
                                                     Integer cityCode) {
        return fetchCombinedStores(longitude, latitude, customToken, cityCode, null);
    }

    /** 叠加查询有整体等待上限。每页发布一份独立快照，慢页完成后再更新完整结果。 */
    public XiaoxiaoCombinedResult fetchCombinedStores(String longitude, String latitude, String customToken,
                                                     Integer cityCode, Consumer<XiaoxiaoCombinedResult> progress) {
        if (!enabled) {
            return new XiaoxiaoCombinedResult(List.of(), List.of(), "disabled");
        }
        String token = resolveToken(null, customToken);
        if (StringUtils.isBlank(token)) {
            log.warn("晓晓 token 未配置，跳过综合池拉取");
            return new XiaoxiaoCombinedResult(List.of(), List.of(), "unbound");
        }
        try {
            var pages = fetchPages(token, longitude, latitude, false, resolveAdCode(cityCode), 20, progress);
            return splitActivities(pages.stores(), pages.issue());
        } catch (Exception e) {
            log.error("拉取晓晓综合池异常: lon={}, lat={}", longitude, latitude, e);
            return new XiaoxiaoCombinedResult(List.of(), List.of(), "unavailable");
        }
    }

    private static XiaoxiaoCombinedResult splitActivities(Collection<StoreInfo> all, String issue) {
        var full = all.stream().filter(s -> s.getStoreTypeEnum() == StoreTypeEnum.XX_MANJIAN).toList();
        var ratio = all.stream().filter(s -> s.getStoreTypeEnum() == StoreTypeEnum.XX_MTSJ
                && s.getRebateRatio() != null && s.getRebateRatio().signum() > 0).toList();
        return new XiaoxiaoCombinedResult(full, ratio, issue);
    }

    /** token 四级回退：传入的显式 token → 传入 location 对应用户的 token → 当前登录用户 → 机主(id=1) → yaml 配置 */
    public String resolveToken(io.github.xiaocan.model.entity.LocationEntity location, String customToken) {
        if (StringUtils.isNotBlank(customToken)) {
            return customToken;
        }
        String token = null;
        if (location != null && location.getUserId() != null) {
            try {
                io.github.xiaocan.model.entity.UserEntity u = userService.getById(location.getUserId());
                if (u != null && StringUtils.isNotBlank(u.getXiaoxiaoToken())) {
                    token = u.getXiaoxiaoToken();
                }
            } catch (Exception ignored) {
            }
        }
        if (StringUtils.isBlank(token)) {
            try {
                io.github.xiaocan.model.entity.UserEntity currentUser = userService.getByCurrentRequest();
                if (currentUser != null && StringUtils.isNotBlank(currentUser.getXiaoxiaoToken())) {
                    token = currentUser.getXiaoxiaoToken();
                }
            } catch (Exception ignored) {
            }
        }
        if (StringUtils.isBlank(token) && fallbackOwnerToken) {
            try {
                io.github.xiaocan.model.entity.UserEntity u1 = userService.getById(1);
                if (u1 != null && StringUtils.isNotBlank(u1.getXiaoxiaoToken())) {
                    token = u1.getXiaoxiaoToken();
                }
            } catch (Exception ignored) {
            }
        }
        if (StringUtils.isBlank(token)) {
            token = xiaoxiaoToken;
        }
        return token;
    }

    private String resolveToken() {
        return resolveToken(null, null);
    }

    private String resolveAdCode(Integer cityCode) {
        return cityCode != null ? cityCode.toString() : xiaoxiaoAdCode;
    }

    /**
     * 关键词搜索模式
     *
     * @param ratioOnly true 时仅保留比例返活动（比例返池语义），false 时保留全部活动类型
     */
    private List<StoreInfo> fetchByKeyword(String token, String longitude, String latitude, String keyword,
                                         boolean ratioOnly, String adCode) {
        log.info("晓晓返利关键词搜索: lon={}, lat={}, keyword={}", longitude, latitude, keyword);
        XiaoxiaoHttp.XiaoxiaoPageVO pageVO = XiaoxiaoHttp.getTaskList(
                token, latitude, longitude, 1, 20, keyword, null, null, adCode);

        if (pageVO == null || pageVO.getStoreInfos() == null) {
            return Collections.emptyList();
        }

        return pageVO.getStoreInfos().stream()
                .filter(s -> !ratioOnly || (s.getRebateRatio() != null && s.getRebateRatio().compareTo(BigDecimal.ZERO) > 0))
                .toList();
    }

    /**
     * 全量活动池分页拉取模式（增量驱动 + 5km距离熔断 + 逐页容错）
     *
     * @param ratioOnly true 时仅保留比例返活动（比例返池语义），false 时保留全部活动类型（含满减）
     */
    private List<StoreInfo> fetchAllByPaging(String token, String longitude, String latitude, boolean ratioOnly,
                                           String adCode) {
        return fetchPages(token, longitude, latitude, ratioOnly, adCode, 10, null).stores();
    }

    private record Pages(List<StoreInfo> stores, String issue) {}

    private Pages fetchPages(String token, String longitude, String latitude, boolean ratioOnly,
                             String adCode, int pageSize, Consumer<XiaoxiaoCombinedResult> progress) {
        Map<StoreActivityKey, StoreInfo> uniq = new LinkedHashMap<>();
        String pagePvId = null;
        String requestId = null;
        int emptyRounds = 0;

        for (int page = 1; page <= MAX_PAGES; page++) {
            XiaoxiaoHttp.XiaoxiaoPageVO pageVO;
            try {
                pageVO = XiaoxiaoHttp.getTaskList(
                        token, latitude, longitude, page, pageSize, null, pagePvId, requestId, adCode);
            } catch (Exception e) {
                log.warn("晓晓返利第 {} 页拉取异常，保留已获取的 {} 条: {}", page, uniq.size(), e.getMessage());
                pageVO = null;
            }

            if (pageVO == null || pageVO.getStoreInfos() == null) {
                return new Pages(new ArrayList<>(uniq.values()), uniq.isEmpty() ? "unavailable" : "partial");
            }
            if (pageVO.getStoreInfos().isEmpty()) {
                log.debug("晓晓返利翻页终止：第 {} 页无数据", page);
                break;
            }

            int before = uniq.size();
            Integer pageLastDist = null;
            int pageDistCount = 0;
            int pageOver5kmCount = 0;

            for (StoreInfo s : pageVO.getStoreInfos()) {
                Integer dist = s.getDistance();
                if (dist != null) {
                    pageLastDist = dist;
                    pageDistCount++;
                    if (dist > 5000) {
                        pageOver5kmCount++;
                    }
                }

                // 比例返池语义下仅保留有效比例返活动；全量池语义保留满减等其它类型
                if (ratioOnly && (s.getRebateRatio() == null || s.getRebateRatio().compareTo(BigDecimal.ZERO) <= 0)) {
                    continue;
                }

                uniq.put(StoreActivityKey.from(s), s);
            }
            if (progress != null && uniq.size() > before) {
                progress.accept(splitActivities(uniq.values(), "partial"));
            }

            log.info("晓晓返利第 {} 页探测: 原始门店数={}, 有效赏金累计={}, pageDistCount={}, pageLastDist={}, pageOver5kmCount={}",
                    page, pageVO.getStoreInfos().size(), uniq.size(), pageDistCount, pageLastDist, pageOver5kmCount);

            // 1. 增量动态熔断：连续 2 页无新增有效赏金门店，判定池子耗尽
            if (uniq.size() == before) {
                if (++emptyRounds >= MAX_EMPTY_ROUNDS) {
                    log.info("晓晓返利翻页终止：连续 {} 轮无新增，池子耗尽于第 {} 页，共 {} 条",
                            emptyRounds, page, uniq.size());
                    break;
                }
            } else {
                emptyRounds = 0;
            }

            // 2. 距离熔断：若当前页门店距离已超过配送半径（5km），即刻退出循环
            if (pageDistCount > 0 && ((pageLastDist != null && pageLastDist > 5000 && pageOver5kmCount >= (pageDistCount + 1) / 2) || pageOver5kmCount == pageDistCount)) {
                log.info("晓晓返利翻页熔断：第 {} 页门店距离已超过配送半径 5km (末尾距离: {}m)，终止继续探测，当前获取 {} 条",
                        page, pageLastDist, uniq.size());
                break;
            }

            // 更新游标与追踪 ID
            if (StringUtils.isNotBlank(pageVO.getPagePvId())) {
                pagePvId = pageVO.getPagePvId();
            }
            if (StringUtils.isNotBlank(pageVO.getRequestId())) {
                requestId = pageVO.getRequestId();
            }

            // 自适应节流：首页不休眠，后续页按 120ms 节流
            if (page > 1) {
                try {
                    Thread.sleep(PAGE_INTERVAL_MS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    return new Pages(new ArrayList<>(uniq.values()), "partial");
                }
            }
        }

        log.info("晓晓返利比例返池拉取完成: 去重后 {} 条", uniq.size());
        return new Pages(new ArrayList<>(uniq.values()), null);
    }
}
