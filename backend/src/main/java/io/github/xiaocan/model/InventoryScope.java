package io.github.xiaocan.model;

import com.baomidou.mybatisplus.extension.conditions.query.LambdaQueryChainWrapper;
import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;

/** 历史曲线与放单预测必须在同一已授权地址、城市和来源内计算。 */
public record InventoryScope(long locationId, int cityCode, StoreTypeEnum source) {
    public LambdaQueryChainWrapper<StoreInventoryHistoryEntity> filter(LambdaQueryChainWrapper<StoreInventoryHistoryEntity> rows) {
        return rows.eq(StoreInventoryHistoryEntity::getLocationId,locationId)
                .eq(StoreInventoryHistoryEntity::getCityCode,cityCode)
                .eq(source!=null,StoreInventoryHistoryEntity::getStoreType,source);
    }

    public record Tier(StoreTypeEnum source, String sku, String label) {
        public static Tier of(StoreInventoryHistoryEntity row) {
            return new Tier(row.getStoreType(),row.getSkuId(),row.getSkuName());
        }
    }
}
