package io.github.xiaocan.service.impl;

import io.github.xiaocan.constant.StoreConstant;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.mapper.FavoriteStoreMapper;
import io.github.xiaocan.mapper.LocationMapper;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.mapper.StoreInventoryHistoryMapper;
import io.github.xiaocan.mapper.StorePushedHistoryMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.entity.FavoriteStoreEntity;
import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.entity.StorePushedHistoryEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.QueryListVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.service.StoreInventoryHistoryService;
import io.github.xiaocan.service.XiaoChanService;
import io.github.xiaocan.service.FavoriteStoreService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.model.vo.XcSnapshot;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import io.github.xiaocan.util.StoreNameMatcher;
import io.github.xiaocan.util.StackRebateCalculator;
import java.util.*;
import java.util.concurrent.*;
import java.util.stream.Collectors;

@Service
@Slf4j
public class XiaoChanServiceImpl implements XiaoChanService {

    @Resource
    private StoreInventoryHistoryService storeInventoryHistoryService;
    @Resource
    private OfferLedger ledger;
    @Resource
    private RefreshSettings refreshSettings;

    @Resource
    private StoreInventoryHistoryMapper storeInventoryHistoryMapper;

    @Resource
    private StorePushedHistoryMapper storePushedHistoryMapper;

    @Resource
    private FavoriteStoreMapper favoriteStoreMapper;

    @Lazy
    @Resource
    private FavoriteStoreService favoriteStoreService;



    @Resource
    private UserService userService;

    @Resource
    private LocationMapper locationMapper;

    private final XcOfferBook offers = new XcOfferBook();

    /**
     * 搜索接口 RecService.SearchStorePromotionList 的 number 上限。
     * <p>
     * ⚠️ 上游对 {@code number > 20} 直接返回 {@code {"status":{"code":2,"msg":"参数错误"}}}。
     * 实测边界（2026-09-22）：5/10/15/20 正常返回，25/30/50 全部报参数错误。
     * 旧代码这里传 30，导致整条关键词回退链路**必然全部失败**，
     * 表现为「小蚕满减」页签静默空白（success=true + data=[]）。
     */
    private static final int SEARCH_PAGE_SIZE = 20;

    private final Map<String, CacheEntry> fallbackCache = new ConcurrentHashMap<>();

    private static class CacheEntry {
        long timestamp;
        List<StoreInfo> stores;
        final String source;

        CacheEntry(long timestamp, List<StoreInfo> stores) {
            this(timestamp, stores, "snapshot");
        }

        CacheEntry(long timestamp, List<StoreInfo> stores, String source) {
            this.timestamp = timestamp;
            this.stores = copyStores(stores);
            this.source = source;
        }
    }

    private static final long LIST_CACHE_TTL_MS = 480_000L;
    private static final int LIST_FETCH_BUDGET = 300;

    /**
     * 最近一次 query() 的数据来源标记，随响应头 X-XC-Source 暴露给前端展示
     * 「上游受限，展示本地快照」类提示。取值：live / search / cache / stale /
     * fallback（实时搜索兜底）/ snapshot（本地快照兜底）/ none。
     */
    private static final ThreadLocal<String> QUERY_SOURCE = new ThreadLocal<>();

    @Override
    public String consumeQuerySource() {
        String source = QUERY_SOURCE.get();
        QUERY_SOURCE.remove();
        return source;
    }

    public Long resolveLocationIdByCoords(String longitude, String latitude) {
        if (StringUtils.isBlank(longitude) || StringUtils.isBlank(latitude)) {
            return null;
        }
        // 后台任务必须显式传地址；不能把无请求上下文当作机主来推断私有历史。
        if (org.springframework.web.context.request.RequestContextHolder.getRequestAttributes() == null) {
            return null;
        }
        try {
            UserEntity user = userService.getByCurrentRequest();
            if (user == null || user.getId() == null) return null;
            double lng = Double.parseDouble(longitude.trim());
            double lat = Double.parseDouble(latitude.trim());
            List<LocationEntity> locations = locationMapper.selectList(
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<LocationEntity>()
                            .eq(LocationEntity::getUserId, user.getId()));
            if (locations != null) {
                for (LocationEntity loc : locations) {
                    if (Objects.equals(loc.getUserId(), user.getId()) && loc.getId() != null
                            && StringUtils.isNotBlank(loc.getLongitude()) && StringUtils.isNotBlank(loc.getLatitude())) {
                        try {
                            double lLng = Double.parseDouble(loc.getLongitude().trim());
                            double lLat = Double.parseDouble(loc.getLatitude().trim());
                            if (Math.abs(lng - lLng) < 0.00001 && Math.abs(lat - lLat) < 0.00001) {
                                return loc.getId();
                            }
                        } catch (Exception ignored) {}
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    public static Integer resolveCityCode(Integer cityCode, String longitude, String latitude) {
        if (cityCode != null && cityCode > 0 && !cityCode.equals(110100)) {
            return cityCode;
        }
        if (StringUtils.isNotBlank(longitude) && StringUtils.isNotBlank(latitude)) {
            try {
                double lng = Double.parseDouble(longitude.trim());
                double lat = Double.parseDouble(latitude.trim());
                if (lng >= 119.85 && lng <= 120.05 && lat >= 32.40 && lat <= 32.55) {
                    return 321200; // 泰州市
                }
            } catch (Exception ignored) {}
        }
        return cityCode != null ? cityCode : 321200;
    }

    @Override
    public List<StoreInfo> query(QueryListVO queryListVO) {
        if (StringUtils.isBlank(queryListVO.getLongitude())) {
            queryListVO.setLongitude("119.940028");
        }
        if (StringUtils.isBlank(queryListVO.getLatitude())) {
            queryListVO.setLatitude("32.478346");
        }
        if (queryListVO.getLocationId() == null) {
            queryListVO.setLocationId(resolveLocationIdByCoords(queryListVO.getLongitude(), queryListVO.getLatitude()));
        }
        queryListVO.setCityCode(resolveCityCode(queryListVO.getCityCode(), queryListVO.getLongitude(), queryListVO.getLatitude()));
        List<StoreInfo> result;
        Integer pageNum = queryListVO.getPageNum();
        pageNum = pageNum == null ? 0 : pageNum - 1;

        if (StringUtils.isNotBlank(queryListVO.getName())) {
            // 搜索走专门的接口
            if (pageNum > 0) {
                return Collections.emptyList();
            }
            if (queryListVO.isLocalOnly()) {
                var scope = new XcOfferBook.Scope(queryListVO.getCityCode(),queryListVO.getLongitude(),
                        queryListVO.getLatitude(),queryListVO.getLocationId());
                var recent = offers.localSearch(scope,queryListVO.getName(),listInterval(queryListVO.getLocationId()));
                QUERY_SOURCE.set(recent.source());
                result = recent.stores();
            } else {
                result = searchList(queryListVO.getName(), queryListVO.getCityCode(),
                        queryListVO.getLongitude(), queryListVO.getLatitude(), queryListVO.getLocationId());
            }
            result = sortStoreList(result, queryListVO.getOrderType());
            result = filter(result, queryListVO);
        } else {
            // 获取小蚕店铺列表（实时拉取当前定位周边真实门店）
            // 带上 locationId：列表接口被上游 WAF 拦截时，回退才能把「今天的历史推送」也算进来
            List<StoreInfo> all;
            if (queryListVO.isLocalOnly()) {
                var recent = snapshot(queryListVO.getCityCode(),queryListVO.getLongitude(),
                        queryListVO.getLatitude(),queryListVO.getLocationId());
                QUERY_SOURCE.set(recent == null ? "none" : recent.source());
                all = recent == null ? List.of() : recent.stores();
            } else {
                all = getList(queryListVO.getCityCode(), queryListVO.getLongitude(),
                        queryListVO.getLatitude(), 300, queryListVO.getLocationId());
            }
            result = sortStoreList(all, queryListVO.getOrderType());
            result = filter(result, queryListVO);

            // 分页切片
            int pageSize = queryListVO.getPageSize() != null && queryListVO.getPageSize() > 0 ? queryListVO.getPageSize() : 30;
            int fromIndex = pageNum * pageSize;
            if (fromIndex >= result.size()) {
                return Collections.emptyList();
            }
            int pages = queryListVO.isLocalOnly() && pageNum == 0 ? queryListVO.getVisiblePages() : 1;
            int toIndex = Math.min(fromIndex + pageSize * pages, result.size());
            result = new ArrayList<>(result.subList(fromIndex, toIndex));
        }

        // 填充收藏ID
        if (queryListVO.getLocationId() != null) {
            try {
                Integer userId = userService.getByCurrentRequest().getId();
                favoriteStoreService.fillFavoriteIds(result, userId, queryListVO.getLocationId());
            } catch (Exception ignored) {}
        }
        return result;
    }

    public List<StoreInfo> fetchFallbackStores(Integer cityCode, String longitude, String latitude, Long locationId) {
        Long targetLocId = locationId != null ? locationId : resolveLocationIdByCoords(longitude, latitude);
        String cacheKey = cityCode + "_" + longitude + "_" + latitude + "_" + (targetLocId != null ? targetLocId : 0);
        long now = System.currentTimeMillis();
        CacheEntry cached = fallbackCache.get(cacheKey);
        if (cached != null && (now - cached.timestamp < 180_000L)) {
            QUERY_SOURCE.set(cached.source);
            return copyStores(cached.stores);
        }

        // 失败时只读取本地历史，避免列表或店名的一次失败放大为多轮无关请求。

        // 读取今天0点以来的历史记录 (严格限定当前 targetLocId)
        List<StoreInfo> historyList = new ArrayList<>();
        if (targetLocId != null) {
            LocalDateTime todayStart = LocalDate.now().atStartOfDay();
            try {
                com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<StorePushedHistoryEntity> pushWrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
                pushWrapper.ge(StorePushedHistoryEntity::getCreateTime, todayStart)
                        .eq(StorePushedHistoryEntity::getLocationId, targetLocId)
                        // 排除叠加任务写下的派生物（notify_type=STACK_REBATE）：
                        // 它的 price/rebatePrice 是聚合值，不是上游原始活动
                        .ne(StorePushedHistoryEntity::getNotifyType,
                                io.github.xiaocan.model.enums.MonitorTypeEnums.STACK_REBATE)
                        .isNotNull(StorePushedHistoryEntity::getPrice)
                        .isNotNull(StorePushedHistoryEntity::getRebatePrice);
                List<StorePushedHistoryEntity> pushedList = storePushedHistoryMapper.selectList(pushWrapper);
                if (pushedList != null) {
                    for (StorePushedHistoryEntity p : pushedList) {
                        StoreInfo s = new StoreInfo();
                        s.setName(p.getName());
                        s.setUniqId(p.getUniqId());
                        s.setPromotionId(p.getPromotionId());
                        s.setType(p.getType() != null ? p.getType() : 1);
                        s.setStoreTypeEnum(p.getStoreTypeEnum() != null ? p.getStoreTypeEnum() : StoreTypeEnum.XC_MANJIAN);
                        s.setStartTime(p.getStartTime());
                        s.setEndTime(p.getEndTime());
                        s.setLeftNumber(p.getLeftNumber() != null ? p.getLeftNumber() : 0);
                        s.setDistanceStr(p.getDistanceStr());
                        s.setPrice(p.getPrice());
                        s.setRebatePrice(p.getRebatePrice());
                        s.setRebateConditionStr(p.getRebateConditionStr());
                        s.setIcon(p.getIcon());
                        if (p.getCreateTime()!=null) s.setObservedAt(p.getCreateTime().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
                        historyList.add(s);
                    }
                }
            } catch (Exception e) {
                log.warn("读取今天推送历史失败", e);
            }
        }

        // 本地快照池：今天 store_inventory_history 里的 XC_MANJIAN 快照。
        // 每次成功拉取都会写入该表（sku_name 形如「满35返8」），实时与推送历史都缺位时，
        // 这是唯一不依赖网络的兜底数据源——上游被 WAF 全面拦截时页面不再空白。
        List<StoreInfo> snapshotList = fetchLocalSnapshotStores(targetLocId);

        Map<io.github.xiaocan.model.StoreActivityKey, StoreInfo> merged = new LinkedHashMap<>();
        for (var batch : List.of(snapshotList == null ? List.<StoreInfo>of() : snapshotList, historyList)) {
            for (StoreInfo item : batch) {
                if (item.getStoreTypeEnum() != StoreTypeEnum.XC_MANJIAN) continue;
                item.setHistorical(true);
                merged.putIfAbsent(io.github.xiaocan.model.StoreActivityKey.from(item),item);
            }
        }
        List<StoreInfo> local = new ArrayList<>(merged.values());
        QUERY_SOURCE.set(local.isEmpty() ? "none" : "snapshot");
        if (!local.isEmpty()) putFallbackCache(cacheKey, new CacheEntry(now,local));
        return local;
    }

    /** fallbackCache 条目上限（键为 cityCode_lon_lat_locationId，防长期运行无限堆积） */
    private static final int FALLBACK_CACHE_MAX = 100;

    private void putFallbackCache(String key, CacheEntry entry) {
        while (fallbackCache.size() >= FALLBACK_CACHE_MAX) {
            String oldestKey = null;
            long oldestTs = Long.MAX_VALUE;
            for (Map.Entry<String, CacheEntry> e : fallbackCache.entrySet()) {
                if (e.getValue().timestamp < oldestTs) {
                    oldestTs = e.getValue().timestamp;
                    oldestKey = e.getKey();
                }
            }
            if (oldestKey == null || fallbackCache.remove(oldestKey) == null) {
                break;
            }
        }
        fallbackCache.put(key, entry);
    }

    /** 本地快照池内存缓存（按 locationId 隔离，60s TTL） */
    private static final long SNAPSHOT_CACHE_TTL_MS = 60_000L;
    private final Map<String, CacheEntry> snapshotPoolCacheByLoc = new ConcurrentHashMap<>();

    /** 优先读取最近确认的活动，再用同一城市、地址和渠道的旧库存记录补齐。 */
    private List<StoreInfo> fetchLocalSnapshotStores(Long locationId) {
        if (locationId == null) {
            return Collections.emptyList();
        }
        long now = System.currentTimeMillis();
        LocationEntity loc = locationMapper.selectById(locationId);
        if (loc == null || loc.getCityCode() == null) {
            return Collections.emptyList();
        }
        Integer cityCode = loc.getCityCode();
        String snapshotKey = locationId + "|" + cityCode + "|" + loc.getLongitude() + "|" + loc.getLatitude();
        CacheEntry cached = snapshotPoolCacheByLoc.get(snapshotKey);
        if (cached != null && (now - cached.timestamp) < SNAPSHOT_CACHE_TTL_MS) {
            return copyStores(cached.stores);
        }

        try {
            // 【2026-10-27 串店事故后的彻底重构】
            //
            // 旧实现靠「该 uniqId 在此 location 的推送历史里出现过」反推归属
            // （validUniqIds 白名单）。这个启发式有三个致命缺陷：
            //   1. store_inventory_history 没有位置字段，全平台门店混在一张表；
            //   2. 多地址用户的同一 uniqId 会同时出现在多个 location 的历史里；
            //   3. 推送历史本身一旦被污染，白名单也跟着被污染（自我强化）。
            // 结果：泰州页面出现广州的「合德记（车陂南店）」「蹄花世家（棠东店）」，
            // 且带着以广州为原点算出的 1.9km/2.4km 距离，看起来完全"合理"。
            //
            // 现在表已加 city_code / location_id，直接按归属过滤，不再做任何反推：
            // 城市与地址必须同时匹配；同一城市不同位置的配送圈也不能互相借用。
            List<StoreInventoryHistoryEntity> rows = storeInventoryHistoryMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<StoreInventoryHistoryEntity>()
                                .eq(StoreInventoryHistoryEntity::getStoreType, StoreTypeEnum.XC_MANJIAN)
                                .eq(StoreInventoryHistoryEntity::getCityCode, cityCode)
                                .eq(StoreInventoryHistoryEntity::getLocationId, locationId)
                                .ge(StoreInventoryHistoryEntity::getCreateTime, LocalDate.now().minusDays(3).atStartOfDay())
                                .orderByDesc(StoreInventoryHistoryEntity::getCreateTime)
                                .orderByDesc(StoreInventoryHistoryEntity::getId)
                                .last("LIMIT 6000"));
            Map<String, StoreInfo> uniq = new LinkedHashMap<>();
            if (ledger != null) {
                for (var store : ledger.snapshots(locationId,cityCode,StoreTypeEnum.XC_MANJIAN,
                        System.currentTimeMillis()-java.time.Duration.ofDays(3).toMillis())) {
                    if (store.getPrice() != null && store.getRebatePrice() != null
                            && io.github.xiaocan.util.StoreNameMatcher.isStoreInCity(store.getName(),cityCode)) {
                        String label = "满"+store.getPrice().stripTrailingZeros().toPlainString()+"返"+store.getRebatePrice().stripTrailingZeros().toPlainString();
                        uniq.putIfAbsent(store.getUniqId()+"_"+label, store);
                    }
                }
            }
            if (rows != null) {
                for (StoreInventoryHistoryEntity row : rows) {
                    if (StringUtils.isBlank(row.getUniqueId())) {
                        continue;
                    }
                    // 双保险：即使库里还有历史脏行（city_code 为空的老数据不会被这条 SQL 命中），
                    // 也再按店名做一次城市校验，防止任何漏网之鱼。
                    if (!io.github.xiaocan.util.StoreNameMatcher.isStoreInCity(row.getName(), cityCode)) {
                        continue;
                    }
                    String key = row.getUniqueId() + "_" + Objects.toString(row.getSkuName(), "");
                    StoreInfo existing = uniq.get(key);
                    if (existing != null) {
                        if (StringUtils.isBlank(existing.getPromotionId()) && StringUtils.isNotBlank(row.getSkuId())) {
                            existing.setPromotionId(row.getSkuId());
                        }
                        continue;
                    }
                    StoreInfo s = snapshotRowToStoreInfo(row);
                    if (s != null) {
                        uniq.put(key, s);
                    }
                }
            }
            List<StoreInfo> result = new ArrayList<>(uniq.values());
            enrichStoresFromLocalHistory(result, locationId);

            var districts = StoreNameMatcher.resolveLocalDistricts(loc.getAddress(),loc.getName(),cityCode);
            final Integer finalCityCode = cityCode;
            result.removeIf(s -> !StackOfferMatcher.matchesArea(s,finalCityCode,districts)
                    || s.getDistance()!=null && (s.getDistance()<0 || s.getDistance()>4500));

            if (rows != null && !rows.isEmpty()) {
                log.info("本地快照池重建(locationId={}): 命中 {} 条可用满减活动", locationId, result.size());
            }
            if (!result.isEmpty()) {
                if (snapshotPoolCacheByLoc.size() > 200) {
                    snapshotPoolCacheByLoc.entrySet().removeIf(e -> now - e.getValue().timestamp >= SNAPSHOT_CACHE_TTL_MS);
                }
                snapshotPoolCacheByLoc.put(snapshotKey, new CacheEntry(now, result));
            }
            return result;
        } catch (Exception e) {
            log.warn("读取本地快照池失败(locationId={})", locationId, e);
            return Collections.emptyList();
        }
    }

    /**
     * 使用本地 store_pushed_history 与 favorite_store 为门店交叉补齐 icon、活动时间、距离文案等展示字段。
     * 注意：距离文案（distanceStr）必须严格匹配当前查询的 locationId，严禁把异地推送历史的虚假距离带给本地用户。
     */
    private void enrichStoresFromLocalHistory(List<StoreInfo> stores, Long locationId) {
        if (locationId == null || stores == null || stores.isEmpty()) {
            return;
        }
        Map<String, StorePushedHistoryEntity> metaByUniq = new HashMap<>();
        try {
            // 窗口必须保持「今天」。曾放宽到 7 天以扩大距离补齐覆盖面，
            // 结果把广州（location_id=91）的距离文案带进了泰州（location_id=1）的门店，
            // 表现为泰州页面出现「1.9km」的广州店——距离是相对另一个城市原点算的。
            // 距离是强位置相关字段，只能取「本次定位、当天」的历史。
            LocalDateTime histStart = LocalDate.now().atStartOfDay();
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<StorePushedHistoryEntity> pushQ =
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<StorePushedHistoryEntity>()
                            .ge(StorePushedHistoryEntity::getCreateTime, histStart)
                            .orderByDesc(StorePushedHistoryEntity::getCreateTime);
            if (locationId != null) {
                pushQ.eq(StorePushedHistoryEntity::getLocationId, locationId);
            }
            pushQ.last("LIMIT 3000");
            List<StorePushedHistoryEntity> pushed = storePushedHistoryMapper.selectList(pushQ);
            if (pushed != null) {
                for (StorePushedHistoryEntity p : pushed) {
                    if (StringUtils.isNotBlank(p.getUniqId()) && locationId.equals(p.getLocationId())) {
                        metaByUniq.putIfAbsent(p.getStoreTypeEnum()+"|"+p.getUniqId(), p);
                    }
                }
            }
        } catch (Exception ignored) {}

        Map<String, FavoriteStoreEntity> favByUniq = new HashMap<>();
        try {
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FavoriteStoreEntity> favQ =
                    new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<FavoriteStoreEntity>();
            if (locationId != null) {
                favQ.eq(FavoriteStoreEntity::getLocationId, locationId);
            }
            favQ.eq(FavoriteStoreEntity::getDeleted, 0);
            favQ.last("LIMIT 1000");
            List<FavoriteStoreEntity> favs = favoriteStoreMapper.selectList(favQ);
            if (favs != null) {
                for (FavoriteStoreEntity f : favs) {
                    if (StringUtils.isNotBlank(f.getUniqId())) {
                        favByUniq.putIfAbsent(f.getUniqId(), f);
                    }
                }
            }
        } catch (Exception ignored) {}

        // Images are stable metadata; their lookup window must not reuse old inventory or distances.
        Map<String, String> historicalIcons = new HashMap<>();
        if (locationId != null) {
            try {
                List<StorePushedHistoryEntity> imageRows = storePushedHistoryMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<StorePushedHistoryEntity>()
                                .select(StorePushedHistoryEntity::getUniqId, StorePushedHistoryEntity::getStoreTypeEnum,
                                        StorePushedHistoryEntity::getIcon)
                                .eq(StorePushedHistoryEntity::getLocationId, locationId)
                                .ge(StorePushedHistoryEntity::getCreateTime, LocalDate.now().minusDays(30).atStartOfDay())
                                .isNotNull(StorePushedHistoryEntity::getIcon)
                                .ne(StorePushedHistoryEntity::getIcon, "")
                                .orderByDesc(StorePushedHistoryEntity::getCreateTime)
                                .last("LIMIT 3000"));
                if (imageRows != null) {
                    for (StorePushedHistoryEntity row : imageRows) {
                        if (row.getStoreTypeEnum() != null && StringUtils.isNotBlank(row.getUniqId())
                                && StringUtils.isNotBlank(row.getIcon())) {
                            historicalIcons.putIfAbsent(row.getStoreTypeEnum() + "|" + row.getUniqId(), row.getIcon());
                        }
                    }
                }
            } catch (Exception e) {
                log.debug("读取历史店铺图片失败(locationId={})", locationId, e);
            }
        }

        for (StoreInfo s : stores) {
            StorePushedHistoryEntity p = s.getUniqId() != null ? metaByUniq.get(s.getStoreTypeEnum()+"|"+s.getUniqId()) : null;
            if (p != null) {
                if (StringUtils.isBlank(s.getIcon()) && StringUtils.isNotBlank(p.getIcon())) {
                    s.setIcon(p.getIcon());
                }
                if (StringUtils.isBlank(s.getStartTime()) && StringUtils.isNotBlank(p.getStartTime())) {
                    s.setStartTime(p.getStartTime());
                }
                if (StringUtils.isBlank(s.getEndTime()) && StringUtils.isNotBlank(p.getEndTime())) {
                    s.setEndTime(p.getEndTime());
                }
                // 距离只在 locationId 确切匹配时填充
                if (locationId != null && Objects.equals(p.getLocationId(), locationId)) {
                    if (StringUtils.isBlank(s.getDistanceStr()) && StringUtils.isNotBlank(p.getDistanceStr())) {
                        s.setDistanceStr(p.getDistanceStr());
                    }
                }
                if (StringUtils.isBlank(s.getRebateConditionStr()) && StringUtils.isNotBlank(p.getRebateConditionStr())) {
                    s.setRebateConditionStr(p.getRebateConditionStr());
                }
            }
            if (StringUtils.isBlank(s.getIcon())) {
                FavoriteStoreEntity f = s.getUniqId() != null ? favByUniq.get(s.getUniqId()) : null;
                if (f != null && StringUtils.isNotBlank(f.getIcon())) {
                    s.setIcon(f.getIcon());
                }
            }
            if (StringUtils.isBlank(s.getIcon())) {
                s.setIcon(historicalIcons.get(s.getStoreTypeEnum() + "|" + s.getUniqId()));
            }
            if (StringUtils.isBlank(s.getStartTime())) {
                s.setStartTime("00:00");
            }
            if (StringUtils.isBlank(s.getEndTime())) {
                s.setEndTime("23:59");
            }
            if (StringUtils.isBlank(s.getPromotionId())) {
                s.setPromotionId((s.getUniqId() != null ? s.getUniqId() : s.getName()) + "_" + s.getPrice() + "_" + s.getRebatePrice());
            }
        }
    }

    private static StoreInfo snapshotRowToStoreInfo(StoreInventoryHistoryEntity row) {
        BigDecimal[] amounts = io.github.xiaocan.util.XiaoChanSnapshotParser.parseManjianSkuName(row.getSkuName());
        if (amounts == null) {
            return null;
        }
        try {
            StoreInfo s = new StoreInfo();
            s.setName(row.getName());
            s.setUniqId(row.getUniqueId());
            s.setPromotionId(StringUtils.isNotBlank(row.getSkuId()) ? row.getSkuId() : (row.getUniqueId() + "_" + row.getSkuName()));
            s.setType(1);
            s.setStoreTypeEnum(StoreTypeEnum.XC_MANJIAN);
            s.setHistorical(true);
            if (row.getCreateTime() != null) {
                s.setObservedAt(row.getCreateTime().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
            }
            s.setPrice(amounts[0]);
            s.setRebatePrice(amounts[1]);
            s.setLeftNumber(row.getInventory() != null ? row.getInventory() : 0);
            s.setStartTime("00:00");
            s.setEndTime("23:59");
            return s;
        } catch (Exception e) {
            return null;
        }
    }

    /** 店铺活动去重键：优先 uniqId，缺失时退化用店名 */
    private static String storeKey(StoreInfo s) {
        return (s.getUniqId() != null ? s.getUniqId() : s.getName()) + "_"
                + (s.getPromotionId() != null ? s.getPromotionId() : "") + "_"
                + (s.getType() != null ? s.getType() : 1);
    }

    @Override
    public List<StoreInfo> searchList(String keyword, Integer cityCode, String longitude, String latitude) {
        return searchList(keyword, cityCode, longitude, latitude, null);
    }

    public List<StoreInfo> searchList(String keyword, Integer cityCode, String longitude, String latitude, Long locationId) {
        if (StringUtils.isBlank(keyword)) {
            return Collections.emptyList();
        }
        Long savedId = locationId != null ? locationId : resolveLocationIdByCoords(longitude, latitude);
        var key = new XcOfferBook.Scope(cityCode,longitude,latitude,savedId);
        var data = offers.search(key,keyword,stamp -> readKeyword(keyword,cityCode,longitude,latitude,savedId,stamp));
        data = offers.withNearby(key,keyword,data,listInterval(savedId));
        QUERY_SOURCE.set(data.source());
        return data.stores();
    }

    private XcOfferBook.Batch readKeyword(String keyword, Integer cityCode, String longitude, String latitude, Long locationId, long started) {
        // 智能拆分搜索词：剥离括号分店，避免上游 RPC 对括号及特殊符号敏感导致返回 0 结果
        io.github.xiaocan.util.StoreNameMatcher.NormalizedSearchQuery norm =
                io.github.xiaocan.util.StoreNameMatcher.normalizeSearchQuery(keyword);
        String brand = StringUtils.isNotBlank(norm.brandKeyword) ? norm.brandKeyword : keyword.trim();
        // 品牌后面的地标留在本地严格筛选，避免要求平台原样命中空格和括号。
        String[] parts = brand.split("[\\s\\p{Z}]+",2);
        String searchTarget = parts[0].length() >= 2 ? parts[0] : brand;

        if (!XiaochanHttp.isBlocked(XiaochanHttp.METHOD_SEARCH)) {
            try {
                // 上游接口单页最大支持 20
                List<StoreInfo> storeInfos = XiaochanHttp.searchList(searchTarget, cityCode, longitude, latitude, 0, SEARCH_PAGE_SIZE);
                List<StoreInfo> merged = new ArrayList<>();
                if (storeInfos != null && !storeInfos.isEmpty()) {
                    merged.addAll(storeInfos);
                    // 若用户输入了明确的分店名，但第 1 页中未发现匹配该分店的门店且刚好满 20 条，尝试深度探针翻第 2 页
                    if (norm.hasBranch() && storeInfos.size() >= SEARCH_PAGE_SIZE) {
                        boolean branchFound = storeInfos.stream().anyMatch(s ->
                                s.getName() != null && s.getName().contains(norm.branchKeyword));
                        if (!branchFound) {
                            try {
                                List<StoreInfo> page2 = XiaochanHttp.searchList(searchTarget, cityCode, longitude, latitude, SEARCH_PAGE_SIZE, SEARCH_PAGE_SIZE);
                                if (page2 != null && !page2.isEmpty()) {
                                    merged.addAll(page2);
                                }
                            } catch (Exception ignored) {}
                        }
                    }

                    // 按分店与原关键词相似度优先排序：目标分店置顶
                    if (norm.hasBranch()) {
                        merged.sort((a, b) -> {
                            boolean aHit = a.getName() != null && a.getName().contains(norm.branchKeyword);
                            boolean bHit = b.getName() != null && b.getName().contains(norm.branchKeyword);
                            if (aHit != bHit) {
                                return aHit ? -1 : 1;
                            }
                            double simA = io.github.xiaocan.util.StoreNameMatcher.calculateSimilarity(keyword, a.getName());
                            double simB = io.github.xiaocan.util.StoreNameMatcher.calculateSimilarity(keyword, b.getName());
                            return Double.compare(simB, simA);
                        });
                    }

                    // 城市归属过滤必须在「落库」之前做：
                    // store_inventory_history 原本没有城市/定位字段，一旦把异地门店写进去，
                    // 后续任何位置的快照池都可能读到它 —— 这正是本次事故的污染源头之一。
                    // 现在表已加 city_code/location_id，落库时强制带归属，双保险。
                    merged = filterByCity(merged, cityCode);
                    if (!merged.isEmpty()) {
                        long received = System.currentTimeMillis();
                        for (var s : merged) { s.setObservedAt(received); s.setReadStartedAt(started); }
                        storeInventoryHistoryService.insertBatch(merged, cityCode, locationId);
                    }
                    return new XcOfferBook.Batch(merged,"search");
                }
                if (storeInfos != null) return new XcOfferBook.Batch(List.of(),"search");
            } catch (Exception e) {
                log.warn("小蚕实时搜店暂不可用，改查本地记录 ({})", e.getClass().getSimpleName());
            }
        }
        var local = searchFallbackStores(keyword, cityCode, longitude, latitude, locationId);
        return new XcOfferBook.Batch(local,local.isEmpty() ? "none" : "snapshot");
    }

    private List<StoreInfo> searchFallbackStores(String keyword, Integer cityCode, String longitude, String latitude, Long locationId) {
        if (StringUtils.isBlank(keyword)) {
            return Collections.emptyList();
        }
        Long targetLocId = locationId != null ? locationId : resolveLocationIdByCoords(longitude, latitude);
        io.github.xiaocan.util.StoreNameMatcher.NormalizedSearchQuery norm =
                io.github.xiaocan.util.StoreNameMatcher.normalizeSearchQuery(keyword);
        String kw = norm.brandKeyword.isEmpty() ? keyword.trim() : norm.brandKeyword;
        Map<String, StoreInfo> uniq = new LinkedHashMap<>();

        // 1. 从当前限定位置的本地快照池中匹配
        List<StoreInfo> snapshot = fetchLocalSnapshotStores(targetLocId);
        if (snapshot != null) {
            for (StoreInfo s : snapshot) {
                if (StackOfferMatcher.containsKeyword(s,keyword)) {
                    uniq.put(storeKey(s), s);
                }
            }
        }

        // 2. 查 store_pushed_history（严格限定 targetLocId 与当天时间窗口）
        if (targetLocId != null) {
            try {
                LocalDateTime histStart = LocalDate.now().atStartOfDay();
                List<StorePushedHistoryEntity> pushedRows = storePushedHistoryMapper.selectList(
                        new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<StorePushedHistoryEntity>()
                                .and(w -> w.like(StorePushedHistoryEntity::getName, kw)
                                           .or().like(StorePushedHistoryEntity::getName, keyword.trim()))
                                .eq(StorePushedHistoryEntity::getLocationId, targetLocId)
                                .ne(StorePushedHistoryEntity::getNotifyType, io.github.xiaocan.model.enums.MonitorTypeEnums.STACK_REBATE)
                                .ge(StorePushedHistoryEntity::getCreateTime, histStart)
                                .orderByDesc(StorePushedHistoryEntity::getCreateTime)
                                .last("LIMIT 100"));
                if (pushedRows != null) {
                    for (StorePushedHistoryEntity p : pushedRows) {
                        if (p.getPrice() == null || p.getRebatePrice() == null
                                || p.getStoreTypeEnum() != StoreTypeEnum.XC_MANJIAN) {
                            continue;
                        }
                        StoreInfo s = new StoreInfo();
                        s.setName(p.getName());
                        s.setUniqId(p.getUniqId());
                        s.setPromotionId(p.getPromotionId());
                        s.setType(1);
                        s.setStoreTypeEnum(p.getStoreTypeEnum() != null ? p.getStoreTypeEnum() : StoreTypeEnum.XC_MANJIAN);
                        s.setPrice(p.getPrice());
                        s.setRebatePrice(p.getRebatePrice());
                        s.setLeftNumber(p.getLeftNumber() != null ? p.getLeftNumber() : 0);
                        s.setIcon(p.getIcon());
                        if (p.getCreateTime()!=null) s.setObservedAt(p.getCreateTime().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
                        s.setDistanceStr(p.getDistanceStr());
                        s.setStartTime(StringUtils.isNotBlank(p.getStartTime()) ? p.getStartTime() : "00:00");
                        s.setEndTime(StringUtils.isNotBlank(p.getEndTime()) ? p.getEndTime() : "23:59");
                        uniq.putIfAbsent(storeKey(s), s);
                    }
                }
            } catch (Exception ignored) {}
        }

        List<StoreInfo> result = new ArrayList<>(uniq.values());
        enrichStoresFromLocalHistory(result, targetLocId);

        LocationEntity loc = targetLocId != null ? locationMapper.selectById(targetLocId) : null;
        if (loc == null || !Objects.equals(cityCode,loc.getCityCode())) return List.of();
        var districts = StoreNameMatcher.resolveLocalDistricts(loc.getAddress(),loc.getName(),cityCode);
        result.removeIf(s -> s.getDistance()==null || s.getDistance()<0 || s.getDistance()>4500
                || !StackOfferMatcher.matchesArea(s,cityCode,districts)
                || !StackOfferMatcher.containsKeyword(s,keyword));

        log.info("本地快照兜底搜索[{}](locationId={}): 过滤后命中 {} 条店铺", kw, targetLocId, result.size());
        result.forEach(s -> s.setHistorical(true));
        return result;
    }


    @Override
    public List<StoreInfo> getList(Integer cityCode, String longitude, String latitude, int maxSize){
        return getList(cityCode, longitude, latitude, maxSize, null);
    }

    @Override
    public List<StoreInfo> getList(Integer cityCode, String longitude, String latitude, int maxSize, Long locationId) {
        Long savedId = locationId != null ? locationId : resolveLocationIdByCoords(longitude,latitude);
        var scope = new XcOfferBook.Scope(cityCode,longitude,latitude,savedId);
        var view = offers.list(scope,listInterval(savedId),stamp -> readNearby(scope,stamp));
        QUERY_SOURCE.set(view.source());
        return sliceList(view.stores(),maxSize);
    }

    @Override
    public List<StoreInfo> confirmedShop(LocationEntity loc, String shopId, Integer platform) {
        var scope = new XcOfferBook.Scope(loc.getCityCode(),loc.getLongitude(),loc.getLatitude(),loc.getId());
        return offers.shop(scope,shopId,platform,listInterval(loc.getId()));
    }

    private long listInterval(Long locationId) {
        if (refreshSettings == null || locationId == null) return LIST_CACHE_TTL_MS;
        return refreshSettings.mode(locationId).plan(java.time.LocalTime.now()).listMs();
    }

    @Override
    public XcSnapshot snapshot(Integer city, String lon, String lat, Long locationId) {
        return offers.peek(new XcOfferBook.Scope(city,lon,lat,locationId), listInterval(locationId));
    }

    /**
     * 城市归属过滤：剔除店名带明确外地地名的门店。
     * <p>
     * 所有对外的列表/搜索出口都必须经过这里。上游在「超出配送圈」时<b>不一定</b>返回
     * distance=null —— 实测广州门店在泰州查询里也带着 1.9km/2.4km 这类「看似合理」的距离
     * （那是相对另一个城市原点算的），所以只靠距离无法拦截，必须靠地名。
     */
    private static List<StoreInfo> filterByCity(List<StoreInfo> stores, Integer cityCode) {
        if (stores == null || stores.isEmpty()) {
            return stores == null ? new ArrayList<>() : stores;
        }
        List<StoreInfo> kept = new ArrayList<>(stores.size());
        int dropped = 0;
        for (StoreInfo s : stores) {
            if (io.github.xiaocan.util.StoreNameMatcher.isStoreInCity(
                    s == null ? null : s.getName(), cityCode)) {
                kept.add(s);
            } else {
                dropped++;
            }
        }
        if (dropped > 0) {
            log.info("小蚕列表城市归属过滤(cityCode={}): 剔除 {} 条异地门店，保留 {} 条",
                    cityCode, dropped, kept.size());
        }
        return kept;
    }

    private XcOfferBook.Batch readNearby(XcOfferBook.Scope scope,long started) {
        List<StoreInfo> rows = new ArrayList<>();
        boolean failed = XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST);
        if (!failed) {
            try {
                for (int offset = 0; offset < LIST_FETCH_BUDGET; offset += StoreConstant.DEFAULT_PAGE_SIZE) {
                    var page = Objects.requireNonNull(XiaochanHttp.getList(scope.city(),scope.lon(),scope.lat(),offset));
                    long received = System.currentTimeMillis();
                    for (var s : page) { s.setObservedAt(received); s.setReadStartedAt(started); }
                    rows.addAll(page);
                    if (rows.size() >= LIST_FETCH_BUDGET || !hasNext(page)) break;
                }
            } catch (Exception e) {
                failed = true;
                log.warn("小蚕满减本轮只获取 {} 条，原因 {}",rows.size(),e.getClass().getSimpleName());
            }
        }
        if (failed && rows.isEmpty()) {
            var previous = offers.peek(scope,listInterval(scope.location()));
            if (previous != null && !previous.stores().isEmpty()) return new XcOfferBook.Batch(List.of(),"stale");
            var local = fetchFallbackStores(scope.city(),scope.lon(),scope.lat(),scope.location());
            return new XcOfferBook.Batch(filterByCity(local,scope.city()),"snapshot");
        }
        var nearby = filterByCity(rows,scope.city());
        if (!nearby.isEmpty()) storeInventoryHistoryService.insertBatch(nearby,scope.city(),scope.location());
        return new XcOfferBook.Batch(nearby,failed ? "partial" : "live");
    }

    private static List<StoreInfo> sliceList(List<StoreInfo> stores, int maxSize) {
        if (stores.size() <= maxSize) {
            return copyStores(stores);
        }
        return copyStores(stores.subList(0, maxSize));
    }

    static List<StoreInfo> copyStores(List<StoreInfo> stores) {
        List<StoreInfo> copies = new ArrayList<>(stores.size());
        for (StoreInfo store : stores) {
            if (store == null) continue;
            StoreInfo copy = new StoreInfo();
            org.springframework.beans.BeanUtils.copyProperties(store, copy);
            copy.setFavoriteId(null);
            copy.setExists(null);
            copies.add(copy);
        }
        return copies;
    }

    @Override
    public List<StoreInfo> getListByOffset(Integer cityCode, String longitude, String latitude, int offset) {
        return doGetList(cityCode, longitude, latitude, offset);
    }


    @Override
    public XcMeituanshangjinPageVO getXcMeituanshangjinPageVO(XcMeituanshangjinDTO dto) {
        QUERY_SOURCE.set("live");
        if (StringUtils.isBlank(dto.getLongitude())) {
            dto.setLongitude("119.940028");
        }
        if (StringUtils.isBlank(dto.getLatitude())) {
            dto.setLatitude("32.478346");
        }
        if (dto.getLocationId() == null) {
            dto.setLocationId(resolveLocationIdByCoords(dto.getLongitude(), dto.getLatitude()));
        }
        if (dto.getCityCode() == null) {
            if (dto.getLocationId() != null) {
                LocationEntity loc = locationMapper.selectById(dto.getLocationId());
                if (loc != null) {
                    dto.setCityCode(loc.getCityCode());
                }
            }
            if (dto.getCityCode() == null) {
                dto.setCityCode(resolveCityCode(null, dto.getLongitude(), dto.getLatitude()));
            }
        }
        XcMeituanshangjinPageVO vo = null;
        boolean isSearch = StringUtils.isNotBlank(dto.getName());
        String rpcMethod = isSearch ? XiaochanHttp.METHOD_MTSJ_SEARCH : XiaochanHttp.METHOD_MTSJ_LIST;
        if (!XiaochanHttp.isBlocked(rpcMethod)) {
            try {
                long started = offers.nextReadStamp();
                if (isSearch) {
                    vo = XiaochanHttp.searchMeituanList(dto.getLongitude(), dto.getLatitude(), dto.getName(), dto.getPvId(), dto.getCityCode());
                } else {
                    vo = XiaochanHttp.getMeituanList(dto.getLongitude(), dto.getLatitude(), dto.getPvId(), dto.getCityCode());
                }
                if (vo != null && vo.getStoreInfos() != null && !vo.getStoreInfos().isEmpty()) {
                    long stamp = System.currentTimeMillis();
                    for (var store : vo.getStoreInfos()) {
                        store.setReadStartedAt(started);
                        store.setObservedAt(stamp);
                    }
                    storeInventoryHistoryService.insertBatch(vo.getStoreInfos(), dto.getCityCode(), dto.getLocationId());
                }
            } catch (Exception e) {
                log.warn("小蚕美团赏金上游请求受限，转入本地回退链: {}", e.getMessage());
            }
        } else {
            log.info("小蚕美团赏金接口[{}]WAF退避中，直接走本地回退链", rpcMethod);
        }

        if (vo == null || vo.getStoreInfos() == null) {
            QUERY_SOURCE.set("snapshot");
            vo = new XcMeituanshangjinPageVO();
            vo.setPagePvId(null);
            vo.setMeituanPvId(null);
            // 若是加载下一页（pvId 非空），回退模式下直接返回空列表结束翻页，防止死循环
            if (StringUtils.isNotBlank(dto.getPvId())) {
                vo.setStoreInfos(Collections.emptyList());
            } else {
                vo.setStoreInfos(fetchFallbackMtsjStores(dto));
            }
            if (vo.getStoreInfos() == null || vo.getStoreInfos().isEmpty()) QUERY_SOURCE.set("none");
        }

        // 填充收藏ID
        if (dto.getLocationId() != null && vo.getStoreInfos() != null && !vo.getStoreInfos().isEmpty()) {
            try {
                Integer userId = userService.getByCurrentRequest().getId();
                favoriteStoreService.fillFavoriteIds(vo.getStoreInfos(), userId, dto.getLocationId());
            } catch (Exception ignored) {}
        }
        return vo;
    }

    /** 只用同地址、同城市的小蚕赏金原始记录。其他渠道各自查询，不能冒充小蚕。 */
    private List<StoreInfo> fetchFallbackMtsjStores(XcMeituanshangjinDTO dto) {
        if (dto.getLocationId()==null || dto.getCityCode()==null) return List.of();
        var loc = locationMapper.selectById(dto.getLocationId());
        if (loc==null || !Objects.equals(loc.getCityCode(),dto.getCityCode())) return List.of();
        var districts = StoreNameMatcher.resolveLocalDistricts(loc.getAddress(),loc.getName(),loc.getCityCode());
        try {
            var rows = new ArrayList<>(ledger.snapshots(loc.getId(),loc.getCityCode(),StoreTypeEnum.XC_MTSJ,
                    System.currentTimeMillis()-java.time.Duration.ofDays(2).toMillis()));
            if (rows.isEmpty()) rows.addAll(legacyBountyHistory(loc));
            rows.removeIf(s -> s.getRebateRatio()==null || !StackOfferMatcher.matchesArea(s,loc.getCityCode(),districts)
                    || StringUtils.isNotBlank(dto.getName()) && !StackOfferMatcher.containsKeyword(s,dto.getName()));
            if (!rows.isEmpty()) enrichStoresFromLocalHistory(rows,loc.getId());
            rows.removeIf(s -> s.getDistance()==null || s.getDistance()<0 || s.getDistance()>4500);
            return rows;
        } catch (Exception error) {
            log.warn("读取本机赏金记录失败 ({})",error.getClass().getSimpleName());
            return List.of();
        }
    }

    /** 新版第一次启动还没有最新表数据。旧库存只能作历史参考，距离仍需当天同地址的记录证实。 */
    private List<StoreInfo> legacyBountyHistory(LocationEntity loc) {
        var rows = storeInventoryHistoryMapper.selectList(
                new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<StoreInventoryHistoryEntity>()
                        .eq(StoreInventoryHistoryEntity::getStoreType,StoreTypeEnum.XC_MTSJ)
                        .eq(StoreInventoryHistoryEntity::getLocationId,loc.getId())
                        .eq(StoreInventoryHistoryEntity::getCityCode,loc.getCityCode())
                        .ge(StoreInventoryHistoryEntity::getCreateTime,LocalDateTime.now().minusDays(2))
                        .orderByDesc(StoreInventoryHistoryEntity::getCreateTime)
                        .orderByDesc(StoreInventoryHistoryEntity::getId).last("limit 1500"));
        var byTier = new LinkedHashMap<List<String>,StoreInfo>();
        for (var row : rows) {
            if (StringUtils.isAnyBlank(row.getName(),row.getUniqueId()) || row.getCreateTime()==null
                    || row.getStoreType()!=StoreTypeEnum.XC_MTSJ || !loc.getId().equals(row.getLocationId())
                    || !loc.getCityCode().equals(row.getCityCode())) continue;
            var amounts = io.github.xiaocan.util.XiaoChanSnapshotParser.parseRatioSkuName(row.getSkuName());
            if (amounts == null || amounts[0].signum()<=0) continue;
            var key = List.of(row.getUniqueId(),Objects.toString(row.getSkuId(),""),row.getSkuName());
            byTier.computeIfAbsent(key,ignored -> StoreInfo.builder().type(1).storeTypeEnum(StoreTypeEnum.XC_MTSJ)
                    .name(row.getName()).uniqId(row.getUniqueId()).promotionId(row.getSkuId())
                    .rebateRatio(amounts[0]).rebateMax(amounts[1]).leftNumber(row.getInventory())
                    .observedAt(row.getCreateTime().atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
                    .historical(true).build());
        }
        return List.copyOf(byTier.values());
    }

    private boolean hasNext(List<StoreInfo> list){
        if (list.size() < StoreConstant.DEFAULT_PAGE_SIZE) {
            return false;
        }
        long overDistanceCount = list.stream()
                .filter(t -> t.getDistance() != null && t.getDistance() > StoreConstant.MAX_DISTANCE)
                .count();
        int size = list.size();
        //有一半的店距离超过MAX_DISTANCE，则不再查找下一页
        return overDistanceCount <= (size / 2);

    }



    private List<StoreInfo> doGetList(Integer cityCode, String longitude, String latitude, int offset){
        try {
            List<StoreInfo> list = XiaochanHttp.getList(cityCode, longitude, latitude, offset);
            return list;
        } catch (Exception e) {
            log.error("请求小产列表时发生错误 ",e);
        }
        return Collections.emptyList();
    }


    /**
     * 根据排序类型对门店列表进行排序（始终优先展示当前有库存且在活动时段内的门店）
     * @param list 门店列表
     * @param orderType 排序类型，1：默认，2：返现金额排序，3：返现比例排序
     */
    private List<StoreInfo> sortStoreList(List<StoreInfo> list, Integer orderType) {
        if (list == null || list.isEmpty()) {
            return list == null ? new ArrayList<>() : new ArrayList<>(list);
        }
        List<StoreInfo> mutableList = (list instanceof ArrayList) ? list : new ArrayList<>(list);
        Comparator<StoreInfo> availableFirst = Comparator.comparing(
                s -> !s.isHistorical() && s.getLeftNumber() != null && s.getLeftNumber() > 0 && isInActiveTime(s) ? 0 : 1);
        if (orderType == null || orderType == 1) {
            // 默认排序：有库存优先 -> 距离升序 -> 返现金额降序
            mutableList.sort(availableFirst
                    .thenComparing(StoreInfo::getDistance, Comparator.nullsLast(Comparator.naturalOrder()))
                    .thenComparing(StoreInfo::getRebatePrice, Comparator.nullsLast(Comparator.reverseOrder())));
        } else if (orderType == 2) {
            // 按返现金额倒序排序（有库存优先）
            mutableList.sort(availableFirst
                    .thenComparing(StoreInfo::getRebatePrice, Comparator.nullsLast(Comparator.reverseOrder())));
        } else if (orderType == 3) {
            // 按返现比例倒序排序（有库存优先）
            mutableList.sort(availableFirst
                    .thenComparing(this::calculateRebateRatio, Comparator.nullsLast(Comparator.reverseOrder())));
        }
        return mutableList;
    }

    private List<StoreInfo> filter(List<StoreInfo> list, QueryListVO queryListVO) {
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }

        // 物理配送与定位门禁：外卖列表必须能送达当前定位。距离超过 4500 米或完全缺失距离且为异地分店的记录坚决剔除
        list = list.stream().filter(storeInfo -> {
            Integer dist = storeInfo.getDistance();
            if (dist != null && dist > 4500) {
                return false; // 超出 4.5km 外卖常规配送半径
            }
            if (dist == null) {
                // 完全缺失距离时，若店名包含明确分店后缀，说明是异地窜店，坚决过滤
                String name = storeInfo.getName();
                if (StringUtils.isNotBlank(name)) {
                    String branch = io.github.xiaocan.util.StoreNameMatcher.extractMainAndBranch(name).branchText;
                    if (StringUtils.isNotBlank(branch)) {
                        return false;
                    }
                }
            }
            return true;
        }).collect(Collectors.toList());

        if (StringUtils.isNotBlank(queryListVO.getName())) {
            list = list.stream().filter(storeInfo -> StackOfferMatcher.containsKeyword(storeInfo,queryListVO.getName())).collect(Collectors.toList());
        }
        
        String availFilter = queryListVO.getAvailabilityFilter();
        if ("AVAILABLE".equalsIgnoreCase(availFilter) || Boolean.TRUE.equals(queryListVO.getOnlyAvailable())) {
            list = list.stream().filter(storeInfo -> {
                // 检查剩余数量
                boolean hasStock = storeInfo.getLeftNumber() != null && storeInfo.getLeftNumber() > 0;
                // 检查活动时间
                boolean inActiveTime = isInActiveTime(storeInfo);
                
                return !storeInfo.isHistorical() && hasStock && inActiveTime;
            }).collect(Collectors.toList());
        } else if ("UNAVAILABLE".equalsIgnoreCase(availFilter)) {
            list = list.stream().filter(storeInfo -> {
                boolean hasStock = storeInfo.getLeftNumber() != null && storeInfo.getLeftNumber() > 0;
                boolean inActiveTime = isInActiveTime(storeInfo);
                
                return storeInfo.isHistorical() || !(hasStock && inActiveTime);
            }).collect(Collectors.toList());
        }
        
        return list;
    }

    private boolean isInActiveTime(StoreInfo storeInfo) {
        return StackRebateCalculator.isCurrentTimeInRange(storeInfo.getStartTime(),storeInfo.getEndTime(),LocalTime.now());
    }

    /**
     * 计算返现比例
     * @param storeInfo 门店信息
     * @return 返现比例 (rebatePrice/price)
     */
    private BigDecimal calculateRebateRatio(StoreInfo storeInfo) {
        if (storeInfo.getPrice() != null && storeInfo.getRebatePrice() != null && storeInfo.getPrice().compareTo(BigDecimal.ZERO) > 0) {
            return storeInfo.getRebatePrice().divide(storeInfo.getPrice(), 4, RoundingMode.DOWN);
        }
        if (storeInfo.getRebateRatio() != null && storeInfo.getRebateRatio().compareTo(BigDecimal.ZERO) > 0) {
            return storeInfo.getRebateRatio().divide(new BigDecimal("100"), 4, RoundingMode.DOWN);
        }
        return null;
    }
}
