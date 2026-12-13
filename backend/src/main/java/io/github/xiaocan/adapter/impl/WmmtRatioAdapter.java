package io.github.xiaocan.adapter.impl;

import io.github.xiaocan.adapter.RatioRebatePlatformAdapter;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.service.WmmtService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

@Slf4j
@Component
public class WmmtRatioAdapter implements RatioRebatePlatformAdapter {

    /** 歪麦比例返翻页上限（5页游标） */
    private static final int MAX_PAGES = 5;

    /** 连续多少轮无新增有效赏金门店才判定池子耗尽 */
    private static final int MAX_EMPTY_ROUNDS = 2;

    /** 翻页自适应节流间隔（80ms） */
    private static final long PAGE_INTERVAL_MS = 80L;

    @Resource
    private WmmtService wmmtService;

    @Resource
    private io.github.xiaocan.service.UserService userService;

    @Override
    public String getPlatformCode() {
        return "WAIMAI_MTSJ";
    }

    @Override
    public String getPlatformName() {
        return "歪麦比例返";
    }

    @Override
    public List<StoreInfo> fetchRatioStores(String longitude, String latitude, String keyword) {
        // 提取用户 token：优先当前上下文，异步线程 fallback 到本地默认机主(id=1)，防止匿名被 4000010 拦截
        String token = null;
        try {
            io.github.xiaocan.model.entity.UserEntity currentUser = userService.getByCurrentRequest();
            if (currentUser != null && org.apache.commons.lang3.StringUtils.isNotBlank(currentUser.getWaimaiToken())) {
                token = currentUser.getWaimaiToken();
            }
        } catch (Exception ignored) {
        }
        if (org.apache.commons.lang3.StringUtils.isBlank(token)) {
            try {
                io.github.xiaocan.model.entity.UserEntity u1 = userService.getById(1);
                if (u1 != null && org.apache.commons.lang3.StringUtils.isNotBlank(u1.getWaimaiToken())) {
                    token = u1.getWaimaiToken();
                }
            } catch (Exception ignored) {
            }
        }

        Map<String, StoreInfo> uniq = new java.util.LinkedHashMap<>();
        Object scrollPageData = null;
        int emptyRounds = 0;
        int maxPages = org.apache.commons.lang3.StringUtils.isNotBlank(token) ? MAX_PAGES : 1;

        for (int page = 0; page < maxPages; page++) {
            WmPageVO pageVO;
            try {
                WmmtShopListDTO dto = new WmmtShopListDTO();
                dto.setLongitude(longitude);
                dto.setLatitude(latitude);
                dto.setName(keyword);
                dto.setScrollPageData(scrollPageData);
                pageVO = org.apache.commons.lang3.StringUtils.isNotBlank(token)
                        ? wmmtService.getShopList(token, dto)
                        : wmmtService.getShopList(dto);
            } catch (Exception e) {
                // 逐页容错：歪麦会间歇性返回 4000010「请登录」或网关错误，保留已获取的条数
                log.warn("歪麦比例返第 {} 页拉取失败，保留已获取的 {} 条: {}",
                        page + 1, uniq.size(), e.getMessage());
                break;
            }
            if (pageVO == null || pageVO.getStoreInfos() == null || pageVO.getStoreInfos().isEmpty()) {
                log.debug("歪麦比例返翻页终止：第 {} 页无数据", page + 1);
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
                boolean isRatio = (s.getStoreTypeEnum() == StoreTypeEnum.WM_MTSJ
                        || (s.getRebateRatio() != null && s.getRebateRatio().doubleValue() > 0))
                        && (s.getType() == null || Integer.valueOf(1).equals(s.getType()));
                if (!isRatio) {
                    continue;
                }
                String key = (s.getUniqId() != null ? s.getUniqId() : "") + "_"
                        + (s.getPromotionId() != null ? s.getPromotionId() : "") + "_"
                        + (s.getName() != null ? s.getName() : "");
                uniq.putIfAbsent(key, s);
            }

            log.info("歪麦比例返第 {} 页探测: 原始门店数={}, 有效赏金累计={}, pageDistCount={}, pageLastDist={}, pageOver5kmCount={}",
                    page + 1, pageVO.getStoreInfos().size(), uniq.size(), pageDistCount, pageLastDist, pageOver5kmCount);

            // 1. 增量动态熔断：连续 2 页无新增有效赏金门店，即刻退出
            if (uniq.size() == before) {
                if (++emptyRounds >= MAX_EMPTY_ROUNDS) {
                    log.info("歪麦比例返翻页终止：连续 {} 轮无新增，池子耗尽于第 {} 页，共 {} 条",
                            emptyRounds, page + 1, uniq.size());
                    break;
                }
            } else {
                emptyRounds = 0;
            }

            // 2. 距离熔断：若当前页门店距离已超过配送半径（5km），即刻退出循环，避免无效探测
            if (pageDistCount > 0 && ((pageLastDist != null && pageLastDist > 5000 && pageOver5kmCount >= pageDistCount / 2) || pageOver5kmCount == pageDistCount)) {
                log.info("歪麦比例返翻页熔断：第 {} 页门店距离已超过配送半径 5km (末尾距离: {}m)，终止继续探测，当前获取 {} 条",
                        page + 1, pageLastDist, uniq.size());
                break;
            }

            if (pageVO.getScrollPageData() == null) {
                break;
            }
            scrollPageData = pageVO.getScrollPageData();

            // 3. 微调翻页节流：首页不休眠，后续页自适应节流 80ms
            if (page > 0) {
                try {
                    Thread.sleep(PAGE_INTERVAL_MS);
                } catch (InterruptedException ignored) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        log.info("歪麦比例返池拉取完成: 去重后 {} 条", uniq.size());
        return new ArrayList<>(uniq.values());
    }
}
