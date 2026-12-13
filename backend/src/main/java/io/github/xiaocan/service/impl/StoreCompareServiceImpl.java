package io.github.xiaocan.service.impl;

import io.github.xiaocan.adapter.impl.MtsjRatioAdapter;
import io.github.xiaocan.adapter.impl.WmmtRatioAdapter;
import io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.vo.PoolStatusVO;
import io.github.xiaocan.model.vo.XcSnapshot;
import io.github.xiaocan.model.vo.StackRebateVO;
import io.github.xiaocan.service.impl.StackPoolCache.Data;
import io.github.xiaocan.model.StoreActivityKey;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.dto.XcMeituanshangjinDTO;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StoreCompareVO;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import io.github.xiaocan.adapter.RatioRebatePlatformAdapter;
import io.github.xiaocan.service.StoreCompareService;
import io.github.xiaocan.service.WmmtService;
import io.github.xiaocan.service.XiaoChanService;
import io.github.xiaocan.util.StoreNameMatcher;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;

@Slf4j
@Service
public class StoreCompareServiceImpl implements StoreCompareService {

    @Resource
    private XiaoChanService xiaoChanService;
    @Resource
    private RefreshSettings refreshSettings;
    @Resource
    private WmmtService wmmtService;
    @Resource
    private io.github.xiaocan.service.UserService userService;
    @Resource
    private io.github.xiaocan.service.LocationService locationService;
    @Resource
    private io.github.xiaocan.mapper.StorePushedHistoryMapper storePushedHistoryMapper;

    @Override
    public List<StoreCompareVO> compareStores(StoreCompareQueryDTO queryDTO) {
        String lon = StringUtils.isNotBlank(queryDTO.getLongitude()) ? queryDTO.getLongitude() : "119.940028";
        String lat = StringUtils.isNotBlank(queryDTO.getLatitude()) ? queryDTO.getLatitude() : "32.478346";
        Integer cityCode = XiaoChanServiceImpl.resolveCityCode(queryDTO.getCityCode(), lon, lat);
        String cityName = StringUtils.isNotBlank(queryDTO.getCityName()) ? queryDTO.getCityName() : "泰州市";
        String keyword = queryDTO.getKeyword();

        // 1. 获取小蚕数据（满减 + 美团赏金按比例返）
        List<StoreInfo> xiaochanStores = fetchXiaochanData(cityCode, lon, lat, keyword, queryDTO.getLocationId());

        // 2. 获取美团/歪麦数据
        List<StoreInfo> meituanStores = fetchMeituanData(cityName, lon, lat, keyword);

        // 3. 按店铺名称聚合小蚕与美团的各个活动项
        Map<String, List<StoreInfo>> xiaochanGroup = xiaochanStores.stream()
                .collect(Collectors.groupingBy(s -> normalizeStoreName(s.getName()), LinkedHashMap::new, Collectors.toList()));

        Map<String, List<StoreInfo>> meituanGroup = meituanStores.stream()
                .collect(Collectors.groupingBy(s -> normalizeStoreName(s.getName()), LinkedHashMap::new, Collectors.toList()));

        List<StoreCompareVO> resultList = new ArrayList<>();
        Set<String> matchedMeituanKeys = new HashSet<>();

        // 4. 跨平台店铺对齐与比价
        for (Map.Entry<String, List<StoreInfo>> xcEntry : xiaochanGroup.entrySet()) {
            String xcKey = xcEntry.getKey();
            List<StoreInfo> xcActivities = xcEntry.getValue();
            String xcRawName = xcActivities.get(0).getName();

            // 在美团列表中寻找最佳匹配店铺
            String bestMtKey = null;
            double highestSim = 0.0;

            for (String mtKey : meituanGroup.keySet()) {
                if (matchedMeituanKeys.contains(mtKey)) {
                    continue;
                }
                StoreInfo mtStore = meituanGroup.get(mtKey).get(0);
                String mtRawName = mtStore.getName();

                // 物理距离硬门禁：两店相对用户距离偏差若超过 1000 米，判定为不同分店
                Integer xcDist = xcActivities.get(0).getDistance();
                Integer mtDist = mtStore.getDistance();
                if (xcDist != null && mtDist != null && Math.abs(xcDist - mtDist) > 1000) {
                    continue;
                }

                double sim = StoreNameMatcher.calculateSimilarity(xcRawName, mtRawName);
                if (sim > highestSim && sim >= 0.65) {
                    highestSim = sim;
                    bestMtKey = mtKey;
                }
            }

            if (bestMtKey != null) {
                // 成功对齐
                matchedMeituanKeys.add(bestMtKey);
                List<StoreInfo> mtActivities = meituanGroup.get(bestMtKey);

                StoreCompareVO compareVO = buildCompareVO(xcRawName, xcActivities, mtActivities, (int) (highestSim * 100), true);
                resultList.add(compareVO);
            } else if (!Boolean.TRUE.equals(queryDTO.getOnlyOverlap())) {
                // 仅小蚕有活动
                StoreCompareVO compareVO = buildCompareVO(xcRawName, xcActivities, Collections.emptyList(), 100, false);
                resultList.add(compareVO);
            }
        }

        // 5. 如果不要求仅展示重叠，补充仅美团有的店铺
        if (!Boolean.TRUE.equals(queryDTO.getOnlyOverlap())) {
            for (Map.Entry<String, List<StoreInfo>> mtEntry : meituanGroup.entrySet()) {
                if (!matchedMeituanKeys.contains(mtEntry.getKey())) {
                    List<StoreInfo> mtActivities = mtEntry.getValue();
                    String mtRawName = mtActivities.get(0).getName();
                    StoreCompareVO compareVO = buildCompareVO(mtRawName, Collections.emptyList(), mtActivities, 100, false);
                    resultList.add(compareVO);
                }
            }
        }

        // 6. 过滤仅有名额的活动
        if (Boolean.TRUE.equals(queryDTO.getOnlyAvailable())) {
            resultList = resultList.stream().filter(StoreCompareVO::getHasAvailable).toList();
        }

        // 7. 排序：双平台重合且两边都有名额的排在最前，其次置信度降序
        resultList.sort((a, b) -> {
            if (a.getIsOverlap() != b.getIsOverlap()) {
                return b.getIsOverlap() ? 1 : -1;
            }
            if (a.getHasAvailable() != b.getHasAvailable()) {
                return b.getHasAvailable() ? 1 : -1;
            }
            return Integer.compare(b.getMatchConfidence(), a.getMatchConfidence());
        });

        return resultList;
    }

    /**
     * 判断候选组合是否优于当前最优组合。
     * <p>
     * 择优顺序：
     * 1. 当前可抢（双方有名额且在抢单时段内）优先 —— 拿不到的组合再便宜也没用
     * 2. 净成本升序 —— 越便宜越优先
     * 3. 净成本相同时，比例返返现金额更高者优先
     */
    private List<StoreInfo> fetchXiaochanData(Integer cityCode, String lon, String lat, String keyword, Long locationId) {
        List<StoreInfo> result = new ArrayList<>();
        try {
            if (StringUtils.isNotBlank(keyword)) {
                List<StoreInfo> searchList = xiaoChanService.searchList(keyword, cityCode, lon, lat, locationId);
                if (searchList != null) {
                    result.addAll(searchList);
                }
            } else {
                List<StoreInfo> manjianList = xiaoChanService.getList(cityCode, lon, lat, 60, locationId);
                if (manjianList != null) {
                    result.addAll(manjianList);
                }
                // 拉取小蚕美团赏金（按比例返）
                XcMeituanshangjinDTO mtsjDTO = new XcMeituanshangjinDTO();
                mtsjDTO.setLongitude(lon);
                mtsjDTO.setLatitude(lat);
                mtsjDTO.setLocationId(locationId);
                XcMeituanshangjinPageVO mtsjVO = xiaoChanService.getXcMeituanshangjinPageVO(mtsjDTO);
                if (mtsjVO != null && mtsjVO.getStoreInfos() != null) {
                    result.addAll(mtsjVO.getStoreInfos());
                }
            }
        } catch (Exception e) {
            log.error("拉取小蚕数据异常", e);
        }
        return result;
    }

    private List<StoreInfo> fetchMeituanData(String cityName, String lon, String lat, String keyword) {
        List<StoreInfo> result = new ArrayList<>();
        try {
            WmmtShopListDTO dto = new WmmtShopListDTO();
            dto.setLongitude(lon);
            dto.setLatitude(lat);
            dto.setName(keyword);
            WmPageVO pageVO = wmmtService.getShopList(dto);
            if (pageVO != null && pageVO.getStoreInfos() != null) {
                result.addAll(pageVO.getStoreInfos());
            }
        } catch (Exception e) {
            log.error("拉取美团/歪麦数据异常", e);
        }
        return result;
    }

    private StoreCompareVO buildCompareVO(String storeName, List<StoreInfo> xcList, List<StoreInfo> mtList,
                                          int confidence, boolean isOverlap) {
        StoreInfo sample = !xcList.isEmpty() ? xcList.get(0) : mtList.get(0);
        String icon = sample.getIcon();
        String distanceStr = sample.getDistanceStr();

        boolean xcHasLeft = xcList.stream().anyMatch(s -> s.getLeftNumber() != null && s.getLeftNumber() > 0);
        boolean mtHasLeft = mtList.stream().anyMatch(s -> s.getLeftNumber() != null && s.getLeftNumber() > 0);
        boolean hasAvailable = xcHasLeft || mtHasLeft;

        // 决策最优平台与推荐理由
        String bestPlatform = "EQUAL";
        StringBuilder reason = new StringBuilder();

        if (isOverlap) {
            BigDecimal xcMaxRatio = getMaxRebateRatio(xcList);
            BigDecimal mtMaxRatio = getMaxRebateRatio(mtList);

            if (xcHasLeft && !mtHasLeft) {
                bestPlatform = "XIAOCHAN";
                reason.append("小蚕当前有名额（美团已抢光）");
            } else if (!xcHasLeft && mtHasLeft) {
                bestPlatform = "MEITUAN";
                reason.append("美团当前有名额（小蚕已抢光）");
            } else if (xcMaxRatio.compareTo(mtMaxRatio) > 0) {
                bestPlatform = "XIAOCHAN";
                reason.append(String.format("小蚕返现力度更高（等效最高约%s%% vs 美团约%s%%）",
                        xcMaxRatio.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString(),
                        mtMaxRatio.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString()));
            } else if (mtMaxRatio.compareTo(xcMaxRatio) > 0) {
                bestPlatform = "MEITUAN";
                reason.append(String.format("美团返现力度更高（等效最高约%s%% vs 小蚕约%s%%）",
                        mtMaxRatio.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString(),
                        xcMaxRatio.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString()));
            } else {
                bestPlatform = "EQUAL";
                reason.append("两平台返现力度相当");
            }

            // 补充评价要求对比
            boolean xcNoReview = xcList.stream().anyMatch(s -> "无需评价".equals(s.getRebateConditionStr()));
            boolean mtNoReview = mtList.stream().anyMatch(s -> "无需品鉴意见".equals(s.getRebateConditionStr()) || "无需评价".equals(s.getRebateConditionStr()));
            if (xcNoReview && !mtNoReview) {
                reason.append("；小蚕支持无需评价");
            } else if (!xcNoReview && mtNoReview) {
                reason.append("；美团支持无需评价");
            }
        } else if (!xcList.isEmpty()) {
            bestPlatform = "XIAOCHAN";
            reason.append("仅小蚕有此活动");
        } else {
            bestPlatform = "MEITUAN";
            reason.append("仅美团有此活动");
        }

        return StoreCompareVO.builder()
                .matchedStoreName(storeName)
                .icon(icon)
                .distanceStr(distanceStr)
                .matchConfidence(confidence)
                .xiaochanActivities(xcList)
                .meituanActivities(mtList)
                .isOverlap(isOverlap)
                .bestPlatform(bestPlatform)
                .recommendReason(reason.toString())
                .hasAvailable(hasAvailable)
                .build();
    }

    /**
     * 计算活动列表中最高等效返现比例（0.0 ~ 1.0）
     */
    private BigDecimal getMaxRebateRatio(List<StoreInfo> stores) {
        BigDecimal maxRatio = BigDecimal.ZERO;
        for (StoreInfo s : stores) {
            BigDecimal ratio = BigDecimal.ZERO;
            if (s.getRebateRatio() != null && s.getRebateRatio().compareTo(BigDecimal.ZERO) > 0) {
                // 按比例返现：若为百分比（如 24 代表 24%），统一转为小数 0.24 进行比较
                BigDecimal r = s.getRebateRatio();
                ratio = r.compareTo(BigDecimal.ONE) >= 0 ? r.divide(BigDecimal.valueOf(100), 4, RoundingMode.HALF_UP) : r;
            } else if (s.getPrice() != null && s.getPrice().compareTo(BigDecimal.ZERO) > 0
                    && s.getRebatePrice() != null) {
                // 实付满返：rebatePrice / price
                ratio = s.getRebatePrice().divide(s.getPrice(), 4, RoundingMode.HALF_UP);
            }
            if (ratio.compareTo(maxRatio) > 0) {
                maxRatio = ratio;
            }
        }
        return maxRatio;
    }

    @Resource
    private List<io.github.xiaocan.adapter.RatioRebatePlatformAdapter> ratioAdapters;

    @Resource
    private io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter xiaoxiaoRatioAdapter;

    private record PoolCredentials(Integer userId, String waimaiToken, String xiaoxiaoToken) {}

    /** 全量池可复用关键词筛选，但不能跨账号、渠道凭据或位置复用。键只保存令牌指纹。 */
    private record PoolCacheKey(Integer userId, Long locationId, Integer cityCode,
                                String longitude, String latitude,
                                String waimaiFingerprint, String xiaoxiaoFingerprint) {}

    private PoolCacheKey poolCacheKey(Long locationId, Integer cityCode, String lon, String lat,
                                     PoolCredentials credentials) {
        return new PoolCacheKey(credentials.userId(), locationId, cityCode, lon, lat,
                cn.hutool.crypto.digest.DigestUtil.sha256Hex(StringUtils.defaultString(credentials.waimaiToken())),
                cn.hutool.crypto.digest.DigestUtil.sha256Hex(StringUtils.defaultString(credentials.xiaoxiaoToken())));
    }

    private PoolCredentials resolvePoolCredentials(io.github.xiaocan.model.entity.LocationEntity queryLoc) {
        io.github.xiaocan.model.entity.UserEntity currentUser = null;
        try {
            currentUser = userService.getByCurrentRequest();
        } catch (Exception ignored) {}
        Integer userId = queryLoc != null && queryLoc.getUserId() != null
                ? queryLoc.getUserId() : currentUser == null ? null : currentUser.getId();
        // 定时任务没有请求上下文，getByCurrentRequest() 可能给出默认机主。
        // 有明确地址时只接受该地址所属账号，不能把其他账号的活动写进这个池。
        boolean saved = queryLoc != null && queryLoc.getUserId() != null;
        if (saved && (currentUser == null || !Objects.equals(currentUser.getId(),userId)
                || StringUtils.isBlank(currentUser.getWaimaiToken()) || StringUtils.isBlank(currentUser.getXiaoxiaoToken()))) {
            var owner = userService.getById(userId);
            if (owner != null || currentUser == null || !Objects.equals(currentUser.getId(),userId)) currentUser = owner;
        }
        String waimaiToken = currentUser == null ? null : currentUser.getWaimaiToken();
        String xiaoxiaoToken = currentUser == null ? null : currentUser.getXiaoxiaoToken();
        if (!saved || Objects.equals(1,userId)) {
            xiaoxiaoToken = xiaoxiaoRatioAdapter.resolveToken(queryLoc, xiaoxiaoToken);
        }
        return new PoolCredentials(userId, waimaiToken, xiaoxiaoToken);
    }

    private static final String XC = "小蚕满减";
    private static final String XC_SEARCH = "小蚕搜店";
    private static final String WM = "歪麦";
    private static final String XX = "晓晓返利";
    private final StackPoolCache<PoolCacheKey> stackPools = new StackPoolCache<>();
    // 留住首次查询显示的当日参考方案，15 秒同步时不重复扫描推送历史。
    private final Map<PoolCacheKey, Data> dailyHistory = Collections.synchronizedMap(
            new LinkedHashMap<>(32, .75f, true) {
                @Override protected boolean removeEldestEntry(Map.Entry<PoolCacheKey, Data> eldest) {
                    return size() > 100;
                }
            });
    private record StatusKey(PoolCacheKey scope, String keywordHash) {
        static StatusKey of(PoolCacheKey scope, String keyword) {
            return new StatusKey(scope, cn.hutool.crypto.digest.DigestUtil.sha256Hex(StringUtils.trimToEmpty(keyword)));
        }
    }

    private final Map<StatusKey, PoolStatusVO> statuses = Collections.synchronizedMap(
            new LinkedHashMap<>(256, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<StatusKey, PoolStatusVO> eldest) {
                    return size() > 200;
                }
            });

    @jakarta.annotation.PreDestroy
    public void shutdownExecutors() {
        stackPools.close();
    }

    @Override
    public List<StackRebateVO> findStackRebateOpportunities(StoreCompareQueryDTO query) {
        long started = System.nanoTime();
        var location = query.getLocationId() == null ? null : locationService.getById(query.getLocationId());
        PoolCredentials credentials = resolvePoolCredentials(location);
        PoolCacheKey scope = resolveScope(query.getLocationId(), query.getCityCode(), query.getLongitude(),
                query.getLatitude(), location, credentials);
        var districts = StoreNameMatcher.resolveLocalDistricts(location == null ? null : location.getAddress(),
                location == null ? null : location.getName(), scope.cityCode());

        // 全量渠道按账号和位置复用，关键词、库存与免单条件均在配对时生效。
        boolean preview = query.isPreviewOnly();
        boolean local = query.isLocalOnly();
        long channelTtl = channelInterval(scope.locationId());
        XcSnapshot previous = xiaoChanService.snapshot(scope.cityCode(),scope.longitude(),scope.latitude(),scope.locationId());
        Map<String, Function<Consumer<Data>, Data>> loaders = new LinkedHashMap<>();
        loaders.put(XC, ignored -> fetchFull(scope));
        loaders.put(WM, progress -> fetchWaimai(scope, credentials.waimaiToken(), progress));
        loaders.put(XX, progress -> fetchXiaoxiao(scope, credentials.xiaoxiaoToken(), progress));
        if (ratioAdapters != null) {
            for (RatioRebatePlatformAdapter adapter : ratioAdapters) {
                if (adapter instanceof WmmtRatioAdapter || adapter instanceof XiaoxiaoRatioAdapter) continue;
                String platform = adapter.getPlatformName();
                loaders.put(platform, progress -> {
                    if (adapter instanceof MtsjRatioAdapter mt) {
                        var fetched = mt.fetchForStack(scope.longitude(), scope.latitude(), scope.locationId(),
                                scope.cityCode(), page -> progress.accept(ratioData(platform, page, "partial")));
                        return ratioData(platform, fetched.stores(), fetched.issue());
                    }
                    return ratioData(platform, adapter.fetchRatioStores(scope.longitude(), scope.latitude(), null), null);
                });
            }
        }
        Map<String, StackPoolCache.Fetch> requests = new LinkedHashMap<>();
        if (!local) loaders.forEach((channel, load) -> {
            // 本地满减列表已过期时，外层的二次缓存不能阻止刷新。所有调用仍共用同一 flight。
            long ttl = XC.equals(channel) && previous != null && previous.due() ? 0 : channelTtl;
            var fetch = preview ? stackPools.peek(scope, channel) : stackPools.fetch(scope, channel, ttl, load);
            if (fetch != null) requests.put(channel, fetch);
        });
        List<StoreInfo> pastFull = new ArrayList<>(), pastRatio = new ArrayList<>();
        if (!preview && scope.locationId() != null && !Boolean.TRUE.equals(query.getOnlyFreeMeal())
                && !Boolean.TRUE.equals(query.getOnlyAvailable()) && !"AVAILABLE".equalsIgnoreCase(query.getAvailabilityFilter())) {
            Data past = dailyHistory.get(scope);
            long midnight = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
            if (!local) {
                past = new Data(fetchTodayHistoricalXiaochanStores(scope.locationId()),
                        fetchTodayHistoricalRatioStores(scope.locationId()),"snapshot");
                dailyHistory.put(scope,past);
            }
            if (past != null && past.timestamp() >= midnight) {
                pastFull.addAll(past.full());
                pastRatio.addAll(past.ratio());
            }
        }
        if (!preview && !local) {
            // 歪麦等渠道需要顺序翻页。首轮 10 秒，已返回部分页的渠道共用最多 8 秒补齐。
            StackPoolCache.await(requests.values(), 10_000, 8_000);
        }
        Map<String, Data> channels = new LinkedHashMap<>();
        requests.forEach((name, request) -> channels.put(name, request.read()));
        if (local) for (String channel : loaders.keySet()) channels.put(channel,stackPools.local(scope,channel,channelTtl));
        // 取得正在匹配时的最新状态，单店搜索可能在等待其他渠道期间完成。
        XcSnapshot current = xiaoChanService.snapshot(scope.cityCode(),scope.longitude(),scope.latitude(),scope.locationId());
        if (current != null && (current.confirmedAt() > 0 || !current.stores().isEmpty())) {
            var latest = current.stores().stream().filter(s -> isFull(s,StoreTypeEnum.XC_MANJIAN)).toList();
            String issue = sourceIssue(current.source());
            channels.put(XC,new Data(latest,List.of(),issue,current.confirmedAt()));
        }
        List<StoreInfo> liveFull = new ArrayList<>();
        List<StoreInfo> liveRatio = new ArrayList<>();
        for (Data data : channels.values()) {
            for (StoreInfo s : data.full()) {
                (data.historical() || s.isHistorical() ? pastFull : liveFull).add(s);
            }
            for (StoreInfo s : data.ratio()) {
                (data.historical() || s.isHistorical() ? pastRatio : liveRatio).add(s);
            }
        }

        StackOfferMatcher.Result result;
        StoreNameMatcher.pushLocalDistricts(districts.tokens());
        try {
            var matcher = new StackOfferMatcher(scope.cityCode(), districts, query, java.time.LocalTime.now());
            result = matcher.match(liveFull, liveRatio, pastFull, pastRatio);
            String keyword = matcher.missingFullKeyword(result);
            if (local && keyword != null) {
                var data = stackPools.local(scope,XC_SEARCH+StatusKey.of(scope,keyword).keywordHash(),channelTtl);
                if (!data.full().isEmpty() && data.issue()==null) {
                    liveFull.addAll(data.full());
                    result = matcher.match(liveFull,liveRatio,pastFull,pastRatio);
                }
            }
            if (!local && !preview && keyword != null && channels.get(XC).issue() == null
                    && !XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST)
                    && !XiaochanHttp.isBlocked(XiaochanHttp.METHOD_SEARCH)) {
                // 补查只服务于本次店名，不把推荐店或搜索结果混入整个地址的满减池。
                var supplemental = stackPools.fetch(scope, XC_SEARCH + StatusKey.of(scope, keyword).keywordHash(),
                        ignored -> searchFull(scope, keyword));
                StackPoolCache.await(List.of(supplemental), 2500);
                var data = supplemental.read();
                channels.put(XC_SEARCH, data);
                if (!data.full().isEmpty()) {
                    liveFull.addAll(data.full());
                    result = matcher.match(liveFull, liveRatio, pastFull, pastRatio);
                }
            }
        } finally {
            StoreNameMatcher.popLocalDistricts();
        }
        if (preview) return result.offers();
        var status = statusFor(channels, result);
        if (current != null) {
            status.setXcAttemptedAt(current.attemptedAt());
            status.setXcNextCheckAt(current.nextCheckAt());
            status.setXcRefreshing(current.refreshing());
        }
        statuses.put(StatusKey.of(scope, query.getKeyword()), status);
        if (!local) log.info("叠加查询 满减={} 比例返={} 同店补距={} 有效满减={} 有效比例返={} 结果={} 可抢={} 渠道异常={} 耗时={}ms",
                liveFull.size(), liveRatio.size(), result.recoveredDistances(), result.localFull(), result.localRatio(),
                result.offers().size(), result.offers().stream().filter(v -> v.getBothAvailable() && v.getBothInTime()).count(),
                status.getChannelIssues(), TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        return result.offers();
    }

    private PoolCacheKey resolveScope(Long locationId, Integer cityCode, String longitude, String latitude,
                                      LocationEntity location, PoolCredentials credentials) {
        String lon = StringUtils.defaultIfBlank(longitude, location == null ? null : location.getLongitude());
        String lat = StringUtils.defaultIfBlank(latitude, location == null ? null : location.getLatitude());
        lon = StringUtils.defaultIfBlank(lon, "119.940028");
        lat = StringUtils.defaultIfBlank(lat, "32.478346");
        if (cityCode == null && location != null) cityCode = location.getCityCode();
        return poolCacheKey(locationId, XiaoChanServiceImpl.resolveCityCode(cityCode, lon, lat), lon, lat, credentials);
    }

    private long channelInterval(Long id) {
        if (id == null || refreshSettings == null) return 120_000;
        return refreshSettings.mode(id).plan(java.time.LocalTime.now()).channelMs();
    }

    private static String sourceIssue(String source) {
        if ("none".equals(source)) return "unavailable";
        return "snapshot".equals(source) || "stale".equals(source) || "fallback".equals(source)
                || "partial".equals(source) ? source : null;
    }

    private Data fetchFull(PoolCacheKey scope) {
        // getList 已经负责列表回退。这里不再对小池额外发起七轮泛关键词请求。
        List<StoreInfo> stores;
        String source;
        try {
            stores = xiaoChanService.getList(scope.cityCode(), scope.longitude(), scope.latitude(), 1500, scope.locationId());
        } finally {
            source = xiaoChanService.consumeQuerySource();
        }
        if (stores == null || "none".equals(source)) return Data.missing("unavailable");
        List<StoreInfo> full = stores.stream().filter(s -> isFull(s, StoreTypeEnum.XC_MANJIAN)).toList();
        String issue = sourceIssue(source);
        return new Data(full, List.of(), issue);
    }

    private Data searchFull(PoolCacheKey scope, String keyword) {
        if (XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST) || XiaochanHttp.isBlocked(XiaochanHttp.METHOD_SEARCH)) {
            return Data.missing("unavailable");
        }
        List<StoreInfo> stores;
        try {
            stores = xiaoChanService.searchList(keyword, scope.cityCode(), scope.longitude(), scope.latitude(), scope.locationId());
        } finally {
            xiaoChanService.consumeQuerySource();
        }
        if (stores == null) return Data.missing("unavailable");
        var full = stores.stream().filter(s -> isFull(s, StoreTypeEnum.XC_MANJIAN) && !s.isHistorical()
                && StackOfferMatcher.containsKeyword(s, keyword)).toList();
        return new Data(full, List.of(), null);
    }

    private static boolean isFull(StoreInfo s, StoreTypeEnum type) {
        return s != null && s.getStoreTypeEnum() == type && Integer.valueOf(1).equals(s.getType())
                && s.getPrice() != null && s.getRebatePrice() != null;
    }

    private static boolean isRatio(StoreInfo s) {
        return s != null && Integer.valueOf(1).equals(s.getType())
                && s.getRebateRatio() != null && s.getRebateRatio().signum() > 0;
    }

    private static Data ratioData(String name, List<StoreInfo> stores, String issue) {
        if (stores == null) return Data.missing("unavailable");
        var ratios = stores.stream().filter(StoreCompareServiceImpl::isRatio)
                .map(s -> namedRatio(s, name)).toList();
        return new Data(List.of(), ratios, issue);
    }

    private static StoreInfo namedRatio(StoreInfo s, String name) {
        if (name.equals(s.getStoreCategory())) return s;
        StoreInfo copy = new StoreInfo();
        org.springframework.beans.BeanUtils.copyProperties(s, copy);
        copy.setStoreCategory(name);
        return copy;
    }

    private Data fetchXiaoxiao(PoolCacheKey scope, String token, Consumer<Data> progress) {
        if (StringUtils.isBlank(token)) return Data.missing("unbound");
        var result = xiaoxiaoRatioAdapter.fetchCombinedStores(scope.longitude(), scope.latitude(), token,
                scope.cityCode(), page -> progress.accept(xiaoxiaoData(page)));
        return xiaoxiaoData(result);
    }

    private static Data xiaoxiaoData(XiaoxiaoRatioAdapter.XiaoxiaoCombinedResult page) {
        if (page == null) return Data.missing("unavailable");
        var full = page.manjianStores().stream().filter(s -> isFull(s, StoreTypeEnum.XX_MANJIAN)).toList();
        var ratios = page.ratioStores().stream().filter(StoreCompareServiceImpl::isRatio)
                .map(s -> namedRatio(s, XX)).toList();
        return new Data(full, ratios, page.issue());
    }

    private Data fetchWaimai(PoolCacheKey scope, String token, Consumer<Data> progress) {
        if (StringUtils.isBlank(token) && scope.userId() != null && !Objects.equals(scope.userId(),1)) {
            return Data.missing("unbound");
        }
        WmmtShopListDTO dto = new WmmtShopListDTO();
        dto.setLongitude(scope.longitude());
        dto.setLatitude(scope.latitude());
        dto.setLocationId(scope.locationId());
        dto.setCityCode(scope.cityCode());
        boolean signedIn = StringUtils.isNotBlank(token);
        List<StoreInfo> full = new ArrayList<>(), ratios = new ArrayList<>();
        Set<StoreActivityKey> seen = new HashSet<>();
        int emptyRounds = 0;
        for (int page = 1; page <= (signedIn ? 3 : 1); page++) {
            WmPageVO response;
            try {
                response = wmmtService.getShopList(token, dto);
            } catch (Exception e) {
                String message = StringUtils.defaultString(e.getMessage());
                String problem = message.contains("请登录") || message.contains("4000010")
                        ? "login" : message.contains("timed out") ? "timeout" : "unavailable";
                log.warn("叠加查询歪麦第 {} 页未完成，已获取 {} 条，原因 {}", page, full.size() + ratios.size(), problem);
                return new Data(full, ratios, seen.isEmpty() ? problem : "partial");
            }
            if (response == null || response.getStoreInfos() == null) {
                return new Data(full, ratios, seen.isEmpty() ? "unavailable" : "partial");
            }
            if (response.getStoreInfos().isEmpty()) break;
            int before = seen.size(), distances = 0, far = 0, last = 0;
            for (StoreInfo s : response.getStoreInfos()) {
                if (s == null) continue;
                Integer distance = s.getDistance();
                if (distance != null) {
                    last = distance;
                    distances++;
                    if (distance > 5000) far++;
                }
                if (!seen.add(StoreActivityKey.from(s))) continue;
                if (isFull(s, StoreTypeEnum.WM_MANJIAN)) full.add(s);
                if (s.getStoreTypeEnum() == StoreTypeEnum.WM_MTSJ && isRatio(s)) ratios.add(namedRatio(s, WM));
            }
            progress.accept(new Data(full, ratios, "partial"));
            emptyRounds = seen.size() == before ? emptyRounds + 1 : 0;
            if (response.getScrollPageData() == null || emptyRounds >= 2) break;
            if (distances > 0 && last > 5000 && (far * 3 >= distances || last > 8000)) break;
            dto.setScrollPageData(response.getScrollPageData());
            if (page == 2) {
                try {
                    Thread.sleep(80);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return new Data(full, ratios, "partial");
                }
            }
        }
        return new Data(full, ratios, null);
    }

    private static PoolStatusVO statusFor(Map<String, Data> channels, StackOfferMatcher.Result match) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, String> issues = new LinkedHashMap<>();
        Map<String,Long> confirmed = new LinkedHashMap<>();
        long oldest = System.currentTimeMillis();
        for (var entry : channels.entrySet()) {
            var channel = entry.getKey();
            Data data = entry.getValue();
            if (data.issue() != null) issues.put(channel, data.issue());
            if (!XC.equals(channel) && !data.ratio().isEmpty()) counts.put(channel, data.ratio().size());
            if (data.timestamp() > 0 && (data.issue() == null || !data.full().isEmpty() || !data.ratio().isEmpty())) {
                if (!"snapshot".equals(data.issue())) {
                    oldest = Math.min(oldest,data.timestamp());
                    confirmed.put(channel,data.timestamp());
                }
            }
        }
        return PoolStatusVO.builder()
                .xcManjianCount(channels.get(XC).full().size())
                .wmManjianCount(channels.get(WM).full().size())
                .xxManjianCount(channels.get(XX).full().size())
                .ratioCount(counts.values().stream().mapToInt(Integer::intValue).sum())
                .ratioContribution(counts).channelIssues(issues)
                .localFullCount(match.localFull()).localRatioCount(match.localRatio())
                .recoveredDistanceCount(match.recoveredDistances())
                .matchedFullShopCount(match.matchedFullShops()).matchedRatioShopCount(match.matchedRatioShops())
                .pairedShopCount(match.pairedShops())
                .cachedAt(confirmed.isEmpty() ? null : oldest)
                .confirmedAt(confirmed).calculatedAt(System.currentTimeMillis())
                .xcListUnavailable(XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST))
                .build();
    }

    @Override
    public PoolStatusVO getPoolStatus(String longitude, String latitude, String keyword) {
        return getPoolStatus(longitude, latitude, keyword, null, null);
    }

    @Override
    public PoolStatusVO getPoolStatus(String longitude, String latitude, String keyword, Long locationId, Integer cityCode) {
        var location = locationId == null ? null : locationService.getById(locationId);
        var scope = resolveScope(locationId, cityCode, longitude, latitude, location, resolvePoolCredentials(location));
        var status = statuses.get(StatusKey.of(scope, keyword));
        boolean blocked = XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST);
        if (status == null) return blocked ? PoolStatusVO.builder().xcListUnavailable(true).build() : null;
        return status.toBuilder().xcListUnavailable(blocked).build();
    }


    private List<StoreInfo> fetchTodayHistoricalXiaochanStores(Long locationId) {
        if (locationId == null) return Collections.emptyList();
        List<StoreInfo> list = new ArrayList<>();
        java.time.LocalDateTime todayStart = java.time.LocalDate.now().atStartOfDay();

        // 仅从 store_pushed_history 获取今天为当前地址推送过的满返店铺。
        // 必须排除 STACK_REBATE（叠加派生物）：它的 price/rebatePrice 是"实付门槛 / 叠加总返利"，
        // 被当成原始满减活动读回来会与实际比例返池自己叠加，凭空产出"0 元免单"。
        try {
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<io.github.xiaocan.model.entity.StorePushedHistoryEntity> pushWrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
            pushWrapper.ge(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getCreateTime, todayStart)
                    .eq(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getType, 1);
            if (locationId != null) {
                pushWrapper.eq(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getLocationId, locationId);
            }
            pushWrapper.ne(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getNotifyType,
                            io.github.xiaocan.model.enums.MonitorTypeEnums.STACK_REBATE)
                    .isNotNull(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getPrice)
                    .isNotNull(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getRebatePrice);
            List<io.github.xiaocan.model.entity.StorePushedHistoryEntity> pushedList = storePushedHistoryMapper.selectList(pushWrapper);
            if (pushedList != null) {
                for (io.github.xiaocan.model.entity.StorePushedHistoryEntity p : pushedList) {
                    // 只接受真正的"满减"类型，避免把赏金等其它类型误当满减源
                    if (p.getStoreTypeEnum() != StoreTypeEnum.XC_MANJIAN
                            && p.getStoreTypeEnum() != StoreTypeEnum.WM_MANJIAN) {
                        continue;
                    }
                    StoreInfo s = new StoreInfo();
                    s.setName(p.getName());
                    s.setUniqId(p.getUniqId());
                    s.setPromotionId(p.getPromotionId());
                    s.setType(1);
                    s.setStoreTypeEnum(p.getStoreTypeEnum());
                    markHistory(s,p.getCreateTime());
                    s.setStartTime(p.getStartTime());
                    s.setEndTime(p.getEndTime());
                    s.setLeftNumber(p.getLeftNumber() != null ? p.getLeftNumber() : 0);
                    s.setDistanceStr(p.getDistanceStr());
                    s.setPrice(p.getPrice());
                    s.setRebatePrice(p.getRebatePrice());
                    s.setRebateConditionStr(p.getRebateConditionStr());
                    s.setIcon(p.getIcon());
                    if (s.getDistance() == null || s.getDistance() > 4500) {
                        continue;
                    }
                    list.add(s);
                }
            }
        } catch (Exception e) {
            log.warn("从 store_pushed_history 读取今天小蚕店铺异常", e);
        }

        return list;
    }

    private List<StoreInfo> fetchTodayHistoricalRatioStores(Long locationId) {
        if (locationId == null) return Collections.emptyList();
        List<StoreInfo> list = new ArrayList<>();
        java.time.LocalDateTime todayStart = java.time.LocalDate.now().atStartOfDay();

        // 仅从 store_pushed_history 获取今天为当前地址推送过的比例返店铺（同样排除叠加派生物）
        try {
            com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<io.github.xiaocan.model.entity.StorePushedHistoryEntity> pushWrapper = new com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper<>();
            pushWrapper.ge(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getCreateTime, todayStart)
                    .and(w -> w.isNull(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getType).or().eq(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getType, 1));
            if (locationId != null) {
                pushWrapper.eq(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getLocationId, locationId);
            }
            pushWrapper.ne(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getNotifyType,
                            io.github.xiaocan.model.enums.MonitorTypeEnums.STACK_REBATE)
                    .isNotNull(io.github.xiaocan.model.entity.StorePushedHistoryEntity::getRebateRatio);
            List<io.github.xiaocan.model.entity.StorePushedHistoryEntity> pushedList = storePushedHistoryMapper.selectList(pushWrapper);
            if (pushedList != null) {
                for (io.github.xiaocan.model.entity.StorePushedHistoryEntity p : pushedList) {
                    StoreInfo s = new StoreInfo();
                    s.setName(p.getName());
                    s.setUniqId(p.getUniqId());
                    s.setPromotionId(p.getPromotionId());
                    s.setType(1);
                    StoreTypeEnum rawType = p.getStoreTypeEnum() != null ? p.getStoreTypeEnum() : StoreTypeEnum.XC_MTSJ;
                    s.setStoreTypeEnum(rawType);
                    markHistory(s,p.getCreateTime());
                    s.setStartTime(p.getStartTime());
                    s.setEndTime(p.getEndTime());
                    s.setLeftNumber(p.getLeftNumber() != null ? p.getLeftNumber() : 0);
                    s.setDistanceStr(p.getDistanceStr());
                    s.setRebateRatio(p.getRebateRatio());
                    s.setRebateMax(p.getRebateMax());
                    s.setIcon(p.getIcon());
                    // 平台名按真实来源标注（区分美团赏金、歪麦比例返、晓晓返利）
                    s.setStoreCategory(rawType == StoreTypeEnum.WM_MTSJ ? "歪麦比例返" : rawType == StoreTypeEnum.XX_MTSJ ? "晓晓返利" : "美团赏金");
                    if (s.getDistance() == null || s.getDistance() > 4500) {
                        continue;
                    }
                    list.add(s);
                }
            }
        } catch (Exception e) {
            log.warn("从 store_pushed_history 读取今天比例返店铺异常", e);
        }

        return list;
    }

    private static void markHistory(StoreInfo store,java.time.LocalDateTime at) {
        store.setHistorical(true);
        if (at != null) store.setObservedAt(at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli());
    }

    private String normalizeStoreName(String name) {
        return StoreNameMatcher.cleanName(name);
    }
}

