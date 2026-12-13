package io.github.xiaocan.service;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.IgnoredStoreEntity;

import java.util.List;
import java.util.Set;

/**
 * 用户忽略名单服务：屏蔽的门店在该用户的列表、搜索、叠加页与监控推送中不再出现。
 */
public interface IgnoreStoreService {

    /**
     * 查询用户屏蔽的全部门店（管理界面用，按屏蔽时间倒序）
     */
    List<IgnoredStoreEntity> listByUser(Integer userId);

    /**
     * 查询用户屏蔽的门店 uniqId 集合（过滤用，一次载入内存后做批量过滤）
     */
    Set<String> ignoredUniqIds(Integer userId);

    /**
     * 从门店列表中剔除用户屏蔽的门店。userId 为空或名单为空时原样返回。
     */
    List<StoreInfo> filterIgnored(Integer userId, List<StoreInfo> stores);

    /**
     * 对任意 VO 类型做忽略过滤：任一提取器给出的门店命中屏蔽名单，该 VO 整条被剔除。
     * <p>
     * 叠加页/比价页的条目由两家门店配对而成，任一侧被屏蔽都视为整条屏蔽。
     *
     * @param extractors 依次从 VO 中提取相关门店（可为 null 列表，视为不相关）
     */
    <T> List<T> filterIgnored(Integer userId, List<T> items, java.util.function.Function<T, List<StoreInfo>>... extractors);

    /**
     * 加入忽略名单（幂等：重复屏蔽同一门店不报错、不产生重复行）
     *
     * @return 是否新增（false = 已在名单中）
     */
    boolean add(Integer userId, String uniqId, String name);

    /**
     * 解除屏蔽
     *
     * @return 是否删除了记录（false = 记录不存在或非本人所有）
     */
    boolean remove(Integer userId, Long id);
}
