package io.github.xiaocan.model;

import io.github.xiaocan.model.enums.StoreTypeEnum;
import java.math.BigDecimal;

/** 翻页与叠加统一使用活动档位去重。同一店铺的不同档位可能共用活动编号。 */
public record StoreActivityKey(StoreTypeEnum source, Integer platform, String storeId, String promotionId,
                               String name, BigDecimal price, BigDecimal rebate, BigDecimal rate,
                               BigDecimal cap, String start, String end, String condition) {
    public static StoreActivityKey from(StoreInfo s) {
        return new StoreActivityKey(s.getStoreTypeEnum(), s.getType(), s.getUniqId(), s.getPromotionId(),
                s.getName(), s.getPrice(), s.getRebatePrice(), s.getRebateRatio(), s.getRebateMax(),
                s.getStartTime(), s.getEndTime(), s.getRebateConditionStr());
    }
}
