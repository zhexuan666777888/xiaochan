package io.github.xiaocan.service;

import com.baomidou.mybatisplus.extension.service.IService;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.InventoryScope;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.vo.StoreInventoryHistoryVO;

import java.util.List;

public interface StoreInventoryHistoryService extends IService<StoreInventoryHistoryEntity> {


    /**
     * 批量写入库存历史，<b>必须</b>带上城市与定位归属。
     * <p>
     * 这两个参数是位置隔离的唯一依据，不能为空：
     * {@code store_inventory_history} 是全平台共用的一张表，
     * 没有归属信息就无法区分「泰州的店」和「广州的店」，
     * 快照池会把别的城市的门店当成自己的（2026-10-27 线上事故根因）。
     *
     * @param list       门店列表
     * @param cityCode   当前抓取所用的城市行政区划编码
     * @param locationId 当前抓取所用的定位 ID
     */
    void insertBatch(List<StoreInfo> list, Integer cityCode, Long locationId);

    /**
     * 查询当前用户当天指定门店的库存记录
     * @param uniqueId 门店唯一标识
     * @return 当天所有库存记录
     */
    List<StoreInventoryHistoryVO> listTodayByUniqueId(String uniqueId, InventoryScope scope);

    InventoryScope ownedScope(String uniqueId, Long locationId, StoreTypeEnum storeType);
}
