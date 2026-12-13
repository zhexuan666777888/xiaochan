package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreSearchDTO;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.service.StoreSearchService;
import io.github.xiaocan.service.WmmtService;
import io.github.xiaocan.service.XiaoChanService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 通用门店搜索服务实现
 */
@Service
@Slf4j
public class StoreSearchServiceImpl implements StoreSearchService {

    @Resource
    private XiaoChanService xiaoChanService;

    @Resource
    private WmmtService wmmtService;

    @Resource
    private io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter xiaoxiaoRatioAdapter;

    @Resource
    private io.github.xiaocan.service.LocationService locationService;

    @Override
    public List<StoreInfo> search(StoreSearchDTO dto) {
        if (dto == null || org.apache.commons.lang3.StringUtils.isBlank(dto.getName())) {
            return Collections.emptyList();
        }

        // 拆解查询词（分离品牌与分店）
        io.github.xiaocan.util.StoreNameMatcher.NormalizedSearchQuery norm =
                io.github.xiaocan.util.StoreNameMatcher.normalizeSearchQuery(dto.getName());
        String brandQuery = org.apache.commons.lang3.StringUtils.isNotBlank(norm.brandKeyword) ? norm.brandKeyword : dto.getName().trim();

        // 绑定当前上下文的本地行政区
        java.util.Set<String> localDistricts = null;
        boolean districtsPushed = false;
        if (dto.getLocationId() != null && locationService != null) {
            try {
                io.github.xiaocan.model.entity.LocationEntity loc = locationService.getById(dto.getLocationId());
                if (loc != null) {
                    // 用带置信度的解析：乱码地址只有城市名时不做异地分店剔除，
                    // 否则该定位下所有带区县名的店都会被判异地、搜索结果直接空掉。
                    io.github.xiaocan.util.StoreNameMatcher.LocalDistricts ctx =
                            io.github.xiaocan.util.StoreNameMatcher.resolveLocalDistricts(
                                    loc.getAddress(), loc.getName(), loc.getCityCode());
                    localDistricts = ctx.tokens();
                    if (!ctx.districtLevel()) {
                        log.warn("搜索定位[{}]未能解析出区县级行政区，本次只做同城过滤", loc.getName());
                    }
                }
            } catch (Exception ignored) {}
        }
        if (localDistricts != null) {
            io.github.xiaocan.util.StoreNameMatcher.pushLocalDistricts(localDistricts);
            districtsPushed = true;
        }

        List<StoreInfo> rawResult = new ArrayList<>();
        try {
            // 1. 小蚕满减搜索
            //    语义：storeTypeEnum 表示"用户点进来时所在的那条活动是什么类型"，
            //    只用于在第 5 步把来源门店自己排掉，<b>不是</b>用来决定"要搜哪些渠道"。
            //    旧实现写成 `if (dto.getStoreTypeEnum() != XC_MANJIAN)`，于是：
            //      - 点「小蚕满减」卡片进来（storeTypeEnum=XC_MANJIAN）→ 跳过小蚕满减搜索；
            //      - 前端其它场景传 null → null != XC_MANJIAN 成立，反而会搜。
            //    而"跨平台比价"的核心就是要看这条小蚕活动在别的平台有没有更好的返利，
            //    恰恰最需要小蚕满减这一路。实测（23:12 线上）：点茶百道小蚕卡片搜"茶百道"，
            //    返回 17 条里 XC_MANJIAN 一条都没有，该渠道被整条跳过。
            //    现在改为：任何入口都搜全部渠道，由第 5 步负责剔除来源门店。
            try {
                rawResult.addAll(xiaoChanService.searchList(brandQuery, dto.getCityCode(), dto.getLongitude(), dto.getLatitude(), dto.getLocationId()));
            } catch (Exception e) {
                log.error("小蚕满减搜索失败", e);
            }

            // 2. 小蚕美团赏金搜索（同理，不再按 storeTypeEnum 跳过）
            try {
                XcMeituanshangjinDTO mtsjDto = new XcMeituanshangjinDTO();
                mtsjDto.setName(brandQuery);
                mtsjDto.setLatitude(dto.getLatitude());
                mtsjDto.setLongitude(dto.getLongitude());
                XcMeituanshangjinPageVO pageVO = xiaoChanService.getXcMeituanshangjinPageVO(mtsjDto);
                if (pageVO != null && pageVO.getStoreInfos() != null) {
                    rawResult.addAll(pageVO.getStoreInfos());
                }
            } catch (Exception e) {
                log.error("小蚕美团赏金搜索失败", e);
            }

            // 3. 歪麦搜索
            try {
                WmmtShopListDTO wmmtDto = new WmmtShopListDTO();
                wmmtDto.setName(brandQuery);
                wmmtDto.setLocationId(dto.getLocationId());
                wmmtDto.setLatitude(dto.getLatitude());
                wmmtDto.setLongitude(dto.getLongitude());
                WmPageVO wmPageVO = wmmtService.getShopList(wmmtDto);
                if (wmPageVO != null && wmPageVO.getStoreInfos() != null) {
                    rawResult.addAll(wmPageVO.getStoreInfos());
                }
            } catch (Exception e) {
                log.error("歪麦搜索失败", e);
            }

            // 4. 晓晓搜索（比例返+满减）
            try {
                rawResult.addAll(xiaoxiaoRatioAdapter.searchAllActivities(dto.getLongitude(), dto.getLatitude(), brandQuery));
            } catch (Exception e) {
                log.error("晓晓搜索失败", e);
            }

            // 5. 过滤掉来源门店本身
            //    注意只排"同一个平台的同一条活动"，不能按品牌名前缀整批删——
            //    同一品牌的其它分店（如"茶百道（迎春东路店）"）正是比价要看的对象。
            List<StoreInfo> filtered = rawResult.stream()
                    .filter(s -> {
                        if (dto.getStoreTypeEnum() == null || dto.getUniqId() == null) {
                            return true;
                        }
                        boolean samePlatform = s.getStoreTypeEnum() == dto.getStoreTypeEnum();
                        boolean sameStore = dto.getUniqId().equals(s.getUniqId());
                        return !(samePlatform && sameStore);
                    })
                    .toList();

            // 6. 去重与智能重排（按分店精准匹配度与物理距离综合评分）
            java.util.Map<String, StoreInfo> uniqueMap = new java.util.LinkedHashMap<>();
            for (StoreInfo s : filtered) {
                String key = (s.getType() != null ? s.getType() : 0) + "_"
                        + (s.getStoreTypeEnum() != null ? s.getStoreTypeEnum().name() : "") + "_"
                        + (s.getUniqId() != null ? s.getUniqId() : s.getName()) + "_"
                        + (s.getPromotionId() != null ? s.getPromotionId() : "");
                uniqueMap.putIfAbsent(key, s);
            }

            List<StoreInfo> ranked = new ArrayList<>(uniqueMap.values());
            final String targetName = dto.getName().trim();
            ranked.sort((a, b) -> {
                double simA = io.github.xiaocan.util.StoreNameMatcher.calculateSimilarity(targetName, a.getName());
                double simB = io.github.xiaocan.util.StoreNameMatcher.calculateSimilarity(targetName, b.getName());

                // 分店名吻合度强优先
                if (norm.hasBranch()) {
                    boolean aBranchHit = a.getName() != null && a.getName().contains(norm.branchKeyword);
                    boolean bBranchHit = b.getName() != null && b.getName().contains(norm.branchKeyword);
                    if (aBranchHit != bBranchHit) {
                        return aBranchHit ? -1 : 1;
                    }
                }

                // 相似度差异明显（相差 >= 0.15）时，高相似度优先
                if (Math.abs(simA - simB) >= 0.15) {
                    return Double.compare(simB, simA);
                }

                // 距离相近优先
                Integer distA = a.getDistance();
                Integer distB = b.getDistance();
                if (distA != null && distB != null) {
                    int cmp = distA.compareTo(distB);
                    if (cmp != 0) return cmp;
                } else if (distA != null) {
                    return -1;
                } else if (distB != null) {
                    return 1;
                }

                // 名额有库存优先
                int stockA = (a.getLeftNumber() != null && a.getLeftNumber() > 0) ? 1 : 0;
                int stockB = (b.getLeftNumber() != null && b.getLeftNumber() > 0) ? 1 : 0;
                return Integer.compare(stockB, stockA);
            });

            return ranked;
        } finally {
            if (districtsPushed) {
                io.github.xiaocan.util.StoreNameMatcher.popLocalDistricts();
            }
        }
    }
}
