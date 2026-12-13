package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaocan.mapper.IgnoredStoreMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.IgnoredStoreEntity;
import io.github.xiaocan.service.IgnoreStoreService;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

@Slf4j
@Service
public class IgnoreStoreServiceImpl extends ServiceImpl<IgnoredStoreMapper, IgnoredStoreEntity> implements IgnoreStoreService {

    @Override
    public List<IgnoredStoreEntity> listByUser(Integer userId) {
        if (userId == null) {
            return Collections.emptyList();
        }
        return lambdaQuery()
                .eq(IgnoredStoreEntity::getUserId, userId)
                .orderByDesc(IgnoredStoreEntity::getId)
                .list();
    }

    @Override
    public Set<String> ignoredUniqIds(Integer userId) {
        if (userId == null) {
            return Collections.emptySet();
        }
        List<IgnoredStoreEntity> list = lambdaQuery()
                .eq(IgnoredStoreEntity::getUserId, userId)
                .select(IgnoredStoreEntity::getUniqId)
                .list();
        Set<String> ids = new HashSet<>();
        if (list != null) {
            for (IgnoredStoreEntity e : list) {
                if (StringUtils.isNotBlank(e.getUniqId())) {
                    ids.add(e.getUniqId());
                }
            }
        }
        return ids;
    }

    @Override
    public List<StoreInfo> filterIgnored(Integer userId, List<StoreInfo> stores) {
        if (stores == null || stores.isEmpty() || userId == null) {
            return stores;
        }
        Set<String> ignored = ignoredUniqIds(userId);
        if (ignored.isEmpty()) {
            return stores;
        }
        return stores.stream()
                .filter(s -> s.getUniqId() == null || !ignored.contains(s.getUniqId()))
                .toList();
    }

    @SafeVarargs
    @Override
    public final <T> List<T> filterIgnored(Integer userId, List<T> items,
                                           java.util.function.Function<T, List<StoreInfo>>... extractors) {
        if (items == null || items.isEmpty() || userId == null || extractors == null || extractors.length == 0) {
            return items;
        }
        Set<String> ignored = ignoredUniqIds(userId);
        if (ignored.isEmpty()) {
            return items;
        }
        return items.stream()
                .filter(item -> {
                    for (java.util.function.Function<T, List<StoreInfo>> extractor : extractors) {
                        List<StoreInfo> stores = extractor == null ? null : extractor.apply(item);
                        if (stores == null) {
                            continue;
                        }
                        for (StoreInfo s : stores) {
                            if (s != null && s.getUniqId() != null && ignored.contains(s.getUniqId())) {
                                return false;
                            }
                        }
                    }
                    return true;
                })
                .toList();
    }

    @Override
    public boolean add(Integer userId, String uniqId, String name) {
        if (userId == null || StringUtils.isBlank(uniqId)) {
            return false;
        }
        LambdaQueryWrapper<IgnoredStoreEntity> wrapper = new LambdaQueryWrapper<>();
        wrapper.eq(IgnoredStoreEntity::getUserId, userId)
                .eq(IgnoredStoreEntity::getUniqId, uniqId);
        if (count(wrapper) > 0) {
            return false;
        }
        IgnoredStoreEntity entity = new IgnoredStoreEntity();
        entity.setUserId(userId);
        entity.setUniqId(uniqId);
        entity.setName(StringUtils.defaultString(name));
        try {
            save(entity);
            return true;
        } catch (Exception e) {
            // 并发下唯一索引兜底：重复插入视为"已在名单中"，不算错误
            log.info("忽略名单并发重复插入，视为已存在 userId: {}, uniqId: {}", userId, uniqId);
            return false;
        }
    }

    @Override
    public boolean remove(Integer userId, Long id) {
        if (userId == null || id == null) {
            return false;
        }
        return lambdaUpdate()
                .eq(IgnoredStoreEntity::getId, id)
                .eq(IgnoredStoreEntity::getUserId, userId)
                .remove();
    }
}
