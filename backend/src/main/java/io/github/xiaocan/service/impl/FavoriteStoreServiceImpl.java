package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.mapper.FavoriteStoreMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.*;
import io.github.xiaocan.model.entity.FavoriteStoreEntity;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StorePushedHistoryVO;
import io.github.xiaocan.service.*;
import jakarta.annotation.PreDestroy;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.CollectionUtils;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

@Service
@Slf4j
public class FavoriteStoreServiceImpl extends ServiceImpl<FavoriteStoreMapper, FavoriteStoreEntity> implements FavoriteStoreService {

    @Resource
    private UserService userService;
    @Resource
    private LocationService locationService;
    @Resource
    private XiaoChanService xiaoChanService;
    @Resource
    @Lazy
    private WmmtService wmmtService;
    @Resource
    private XiaoxiaoRatioAdapter xiaoxiaoRatioAdapter;

    /**
     * 收藏刷新最多并发 8 个上游查询，有限队列接住默认一页 10 条及短暂突发。
     * 排队与查询共用 15 秒期限，队列已满时按条降级为已保存的收藏信息。
     */
    private final ExecutorService favoriteFetchExecutor = new ThreadPoolExecutor(
            8, 8, 60L, TimeUnit.SECONDS, new ArrayBlockingQueue<>(64),
            r -> {
                Thread t = new Thread(r, "favorite-fetcher");
                t.setDaemon(true);
                return t;
            });

    @PreDestroy
    public void shutdownFetchPool() {
        favoriteFetchExecutor.shutdownNow();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long saveFavorite(SaveFavoriteDTO dto) {
        UserEntity currentUser = userService.getByCurrentRequest();
        requireOwnedLocation(dto.getLocationId(), currentUser.getId());
        StoreTypeEnum storeTypeEnum = dto.getStoreType();

        // 幂等：先删除同用户、同地址、同门店、同类型的收藏
        LambdaQueryWrapper<FavoriteStoreEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FavoriteStoreEntity::getUserId, currentUser.getId())
                .eq(FavoriteStoreEntity::getLocationId, dto.getLocationId())
                .eq(FavoriteStoreEntity::getUniqId, dto.getUniqueId())
                .eq(FavoriteStoreEntity::getStoreType, storeTypeEnum);
        this.remove(wrapper);

        FavoriteStoreEntity entity = new FavoriteStoreEntity();
        BeanUtils.copyProperties(dto, entity);
        entity.setUserId(currentUser.getId());
        entity.setStoreType(storeTypeEnum);
        entity.setUniqId(dto.getUniqueId());
        this.save(entity);
        return entity.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeFavorite(RemoveFavoriteDTO dto) {
        UserEntity currentUser = userService.getByCurrentRequest();
        StoreTypeEnum storeTypeEnum = parseStoreType(dto.getStoreType());

        LambdaQueryWrapper<FavoriteStoreEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FavoriteStoreEntity::getUserId, currentUser.getId())
                .eq(FavoriteStoreEntity::getLocationId, dto.getLocationId())
                .eq(FavoriteStoreEntity::getUniqId, dto.getUniqueId())
                .eq(FavoriteStoreEntity::getStoreType, storeTypeEnum);
        this.remove(wrapper);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void removeFavoriteById(Long favoriteId) {
        if (favoriteId == null) {
            throw new BusinessException("favoriteId不能为空");
        }
        UserEntity currentUser = userService.getByCurrentRequest();
        LambdaQueryWrapper<FavoriteStoreEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FavoriteStoreEntity::getId, favoriteId)
                .eq(FavoriteStoreEntity::getUserId, currentUser.getId());
        this.remove(wrapper);
    }

    @Override
    public Page<StoreInfo> queryFavoriteStores(FavoriteStoreQueryDTO dto) {
        UserEntity currentUser = userService.getByCurrentRequest();
        Long locationId = dto.getLocationId();
        LocationEntity location = requireOwnedLocation(locationId, currentUser.getId());

        int pageNum = dto.getPageNum() == null || dto.getPageNum() < 1 ? 1 : dto.getPageNum();
        int pageSize = dto.getPageSize() == null || dto.getPageSize() < 1 ? 10 : dto.getPageSize();
        Page<FavoriteStoreEntity> page = new Page<>(pageNum, pageSize);
        LambdaQueryWrapper<FavoriteStoreEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FavoriteStoreEntity::getUserId, currentUser.getId())
                .eq(FavoriteStoreEntity::getLocationId, locationId);
        if (StringUtils.hasText(dto.getStoreType())) {
            wrapper.eq(FavoriteStoreEntity::getStoreType, parseStoreType(dto.getStoreType()));
        }
        if (StringUtils.hasText(dto.getStoreName())) {
            wrapper.like(FavoriteStoreEntity::getName, dto.getStoreName());
        }
        wrapper.orderByDesc(FavoriteStoreEntity::getCreateTime);
        this.page(page, wrapper);
        if (page.getRecords().isEmpty()) {
            return new Page<>(pageNum, pageSize, 0);
        }

        // 收藏优先复用刚确认的同店数据。需要补查时使用有界工作池，超时只显示已保存信息。
        List<FavoriteStoreEntity> favorites = page.getRecords();
        // 请求上下文不会自动进入工作线程，先解析好当前用户的令牌再显式传递。
        String waimaiToken = currentUser.getWaimaiToken();
        if (!StringUtils.hasText(waimaiToken) && favorites.stream().anyMatch(favorite ->
                favorite.getStoreType() == StoreTypeEnum.WM_MANJIAN || favorite.getStoreType() == StoreTypeEnum.WM_MTSJ)) {
            UserEntity owner = userService.getById(1);
            if (owner != null) {
                waimaiToken = owner.getWaimaiToken();
            }
        }
        final String resolvedWaimaiToken = waimaiToken;
        String xiaoxiaoToken = favorites.stream().anyMatch(favorite ->
                favorite.getStoreType() == StoreTypeEnum.XX_MANJIAN || favorite.getStoreType() == StoreTypeEnum.XX_MTSJ)
                ? xiaoxiaoRatioAdapter.resolveToken(location, currentUser.getXiaoxiaoToken()) : null;
        List<CompletableFuture<List<StoreInfo>>> futures = new ArrayList<>();
        for (FavoriteStoreEntity favorite : favorites) {
            try {
                futures.add(CompletableFuture
                        .supplyAsync(() -> queryStoreByFavorite(favorite, location, resolvedWaimaiToken, xiaoxiaoToken),
                                favoriteFetchExecutor)
                        .completeOnTimeout(Collections.emptyList(), 15, TimeUnit.SECONDS)
                        .exceptionally(ex -> {
                            log.warn("刷新收藏门店并发查询异常, favoriteId={}", favorite.getId(), ex);
                            return Collections.emptyList();
                        }));
            } catch (RejectedExecutionException e) {
                log.warn("收藏刷新队列繁忙或已关闭，展示已保存信息, favoriteId={}", favorite.getId());
                futures.add(CompletableFuture.completedFuture(Collections.emptyList()));
            }
        }
        CompletableFuture.allOf(futures.toArray(new CompletableFuture[0])).join();

        List<StoreInfo> records = new ArrayList<>();
        for (int i = 0; i < favorites.size(); i++) {
            FavoriteStoreEntity favorite = favorites.get(i);
            List<StoreInfo> matched = futures.get(i).getNow(Collections.emptyList());
            if (!matched.isEmpty()) {
                matched.forEach(item -> {
                    item.setFavoriteId(favorite.getId());
                    item.setExists(true);
                });
                records.addAll(matched);
            } else {
                StoreInfo fallback = new StoreInfo();
                BeanUtils.copyProperties(favorite, fallback);
                fallback.setUniqId(favorite.getUniqId());
                fallback.setStoreTypeEnum(favorite.getStoreType());
                fallback.setFavoriteId(favorite.getId());
                fallback.setExists(false);
                records.add(fallback);
            }
        }
        Page<StoreInfo> resultPage = new Page<>(page.getCurrent(), page.getSize(), page.getTotal());
        resultPage.setRecords(records);
        return resultPage;
    }

    private LocationEntity requireOwnedLocation(Long locationId, Integer userId) {
        if (locationId == null) {
            throw new BusinessException("locationId不能为空");
        }
        LocationEntity location = locationService.getById(locationId);
        if (location == null) {
            throw new BusinessException("地址不存在");
        }
        if (userId == null || !Objects.equals(location.getUserId(), userId)) {
            throw new BusinessException("无权访问该地址");
        }
        return location;
    }

    private List<StoreInfo> queryStoreByFavorite(FavoriteStoreEntity favorite, LocationEntity location,
                                                String waimaiToken, String xiaoxiaoToken) {
        StoreTypeEnum storeType = favorite.getStoreType();
        String name = favorite.getName();
        String longitude = location.getLongitude();
        String latitude = location.getLatitude();
        try {
            if (!StringUtils.hasText(name)) {
                return Collections.emptyList();
            }
            List<StoreInfo> storeInfos = Collections.emptyList();
            if (StoreTypeEnum.XC_MANJIAN.equals(storeType)) {
                var recent = xiaoChanService.confirmedShop(location,favorite.getUniqId(),favorite.getType());
                long cutoff = System.currentTimeMillis() - XcOfferBook.SEARCH_TTL_MS;
                if (!recent.isEmpty() && recent.stream().allMatch(s -> !s.isHistorical()
                        && s.getObservedAt()!=null && s.getObservedAt()>cutoff)) {
                    storeInfos = recent;
                } else {
                    try {
                        storeInfos = xiaoChanService.searchList(name,location.getCityCode(),longitude,latitude,location.getId());
                    } finally {
                        xiaoChanService.consumeQuerySource();
                    }
                }
            } else if (StoreTypeEnum.XC_MTSJ.equals(storeType)) {
                XcMeituanshangjinDTO dto = new XcMeituanshangjinDTO();
                dto.setLongitude(longitude);
                dto.setLatitude(latitude);
                dto.setName(name);
                dto.setPvId("");
                dto.setLocationId(location.getId());
                dto.setCityCode(location.getCityCode());
                storeInfos = xiaoChanService.getXcMeituanshangjinPageVO(dto).getStoreInfos();
            } else if (StoreTypeEnum.WM_MANJIAN.equals(storeType) || StoreTypeEnum.WM_MTSJ.equals(storeType)) {
                WmmtShopListDTO dto = new WmmtShopListDTO();
                dto.setName(name);
                dto.setLongitude(longitude);
                dto.setLatitude(latitude);
                dto.setLocationId(location.getId());
                dto.setCityCode(location.getCityCode());
                storeInfos = wmmtService.getShopList(waimaiToken, dto).getStoreInfos();
            } else if (StoreTypeEnum.XX_MTSJ.equals(storeType) || StoreTypeEnum.XX_MANJIAN.equals(storeType)) {
                if (!StringUtils.hasText(xiaoxiaoToken)) {
                    return Collections.emptyList();
                }
                String adCode = location.getCityCode() != null ? location.getCityCode().toString()
                        : io.github.xiaocan.http.XiaoxiaoHttp.DEFAULT_AD_CODE;
                io.github.xiaocan.http.XiaoxiaoHttp.XiaoxiaoPageVO pageVO =
                        io.github.xiaocan.http.XiaoxiaoHttp.getTaskList(xiaoxiaoToken, latitude, longitude, 1, 20, name,
                                null, null, adCode);
                storeInfos = pageVO != null ? pageVO.getStoreInfos() : Collections.emptyList();
            }
            return storeInfos.stream()
                    .filter(item -> Objects.equals(item.getUniqId(), favorite.getUniqId()))
                    .filter(item -> Objects.equals(item.getStoreTypeEnum(), favorite.getStoreType()))
                    .filter(item -> favorite.getType()==null || !StoreTypeEnum.XC_MANJIAN.equals(storeType)
                            || Objects.equals(item.getType(),favorite.getType()))
                    .toList();
        } catch (Exception e) {
            log.warn("刷新收藏门店信息失败, favoriteId={}, name={}, storeType={}", favorite.getId(), name, storeType, e);
        }
        return Collections.emptyList();
    }

    private StoreTypeEnum parseStoreType(String storeType) {
        if (!StringUtils.hasText(storeType)) {
            throw new BusinessException("storeType不能为空");
        }
        try {
            return StoreTypeEnum.valueOf(storeType);
        } catch (IllegalArgumentException e) {
            throw new BusinessException("storeType不合法");
        }
    }

    @Override
    public Map<String, FavoriteStoreEntity> batchQueryFavoriteIds(Integer userId, Long locationId, Collection<String> uniqIds) {
        return queryFavorites(userId, locationId, uniqIds).stream()
                .collect(Collectors.toMap(FavoriteStoreEntity::getUniqId, e -> e, (a, b) -> a));
    }

    private List<FavoriteStoreEntity> queryFavorites(Integer userId, Long locationId, Collection<String> uniqIds) {
        if (userId == null || locationId == null || CollectionUtils.isEmpty(uniqIds)) {
            return Collections.emptyList();
        }
        LambdaQueryWrapper<FavoriteStoreEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(FavoriteStoreEntity::getUserId, userId)
                .eq(FavoriteStoreEntity::getLocationId, locationId)
                .in(FavoriteStoreEntity::getUniqId, uniqIds);
        return this.list(wrapper);
    }

    private record FavoriteKey(String uniqId, StoreTypeEnum storeType) {}

    private Map<FavoriteKey, FavoriteStoreEntity> queryFavoritesByType(Integer userId, Long locationId,
                                                                     Collection<String> uniqIds) {
        return queryFavorites(userId, locationId, uniqIds).stream()
                .collect(Collectors.toMap(favorite -> new FavoriteKey(favorite.getUniqId(), favorite.getStoreType()),
                        favorite -> favorite, (a, b) -> a));
    }

    @Override
    public void fillFavoriteIds(List<StoreInfo> storeInfos, Integer userId, Long locationId) {
        if (CollectionUtils.isEmpty(storeInfos)) {
            return;
        }
        // 收藏状态属于本次用户与地址，复用查询结果时先清除上一次填充的标记。
        storeInfos.forEach(store -> store.setFavoriteId(null));
        if (userId == null || locationId == null) {
            return;
        }
        List<String> uniqIds = storeInfos.stream()
                .map(StoreInfo::getUniqId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();
        if (uniqIds.isEmpty()) return;
        Map<FavoriteKey, FavoriteStoreEntity> favMap = queryFavoritesByType(userId, locationId, uniqIds);
        for (StoreInfo store : storeInfos) {
            FavoriteStoreEntity fav = favMap.get(new FavoriteKey(store.getUniqId(), store.getStoreTypeEnum()));
            if (fav != null) {
                store.setFavoriteId(fav.getId());
            }
        }
    }

    @Override
    public void fillFavoriteIdsForPushedHistory(List<StorePushedHistoryVO> voList, Integer userId) {
        if (CollectionUtils.isEmpty(voList)) {
            return;
        }
        voList.forEach(vo -> vo.setFavoriteId(null));
        if (userId == null) {
            return;
        }
        // 按locationId分组，每个分组单独查询
        Map<Long, List<StorePushedHistoryVO>> byLocation = voList.stream()
                .filter(vo -> vo.getLocationId() != null)
                .collect(Collectors.groupingBy(StorePushedHistoryVO::getLocationId));
        for (Map.Entry<Long, List<StorePushedHistoryVO>> entry : byLocation.entrySet()) {
            Long locationId = entry.getKey();
            List<StorePushedHistoryVO> group = entry.getValue();
            List<String> uniqIds = group.stream()
                    .map(StorePushedHistoryVO::getUniqId)
                    .filter(Objects::nonNull)
                    .distinct()
                    .toList();
            if (uniqIds.isEmpty()) continue;
            Map<FavoriteKey, FavoriteStoreEntity> favMap = queryFavoritesByType(userId, locationId, uniqIds);
            for (StorePushedHistoryVO vo : group) {
                FavoriteStoreEntity fav = favMap.get(new FavoriteKey(vo.getUniqId(), vo.getStoreTypeEnum()));
                if (fav != null) {
                    vo.setFavoriteId(fav.getId());
                }
            }
        }
    }
}
