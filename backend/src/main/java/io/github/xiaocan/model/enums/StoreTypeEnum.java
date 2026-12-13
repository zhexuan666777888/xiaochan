package io.github.xiaocan.model.enums;

import lombok.AllArgsConstructor;
import lombok.Getter;

/**
 * @author wangxiaodong
 * @date 2026/7/15
 */
@AllArgsConstructor
@Getter
public enum StoreTypeEnum {

    /**
     * 小蚕满减
     */
    XC_MANJIAN("小蚕满减"),
    /**
     * 小蚕美团赏金
     */
    XC_MTSJ("小蚕美团赏金"),

    /**
     * 歪卖-满减
     */
    WM_MANJIAN("歪卖满减"),

    /**
     * 歪卖-美团赏金
     */
    WM_MTSJ("歪卖美团赏金"),

    /**
     * 晓晓返利（比例返）
     */
    XX_MTSJ("晓晓返利"),

    /**
     * 晓晓-满减（上游 cashback_type=0：满 condition_value 减 reward_value）
     */
    XX_MANJIAN("晓晓满减"),

    /**
     * 叠加套利结果（"小蚕满返 + 外部比例返"算出来的派生物，不是上游原始活动）。
     * <p>
     * 必须与上面的原始活动类型区分开：叠加结果里的 price/rebatePrice/rebateRatio 是
     * 「实付门槛 / 叠加总返利 / 比例返比例」的聚合值，一旦被历史池读回来当成原始活动，
     * 就会自己和自己叠加，算出凭空的"0 元免单"。
     */
    STACK_REBATE("叠加套利结果"),
    ;

    /** 是否为上游原始活动类型（叠加派生物不算） */
    public boolean isRawActivity() {
        return this != STACK_REBATE;
    }

    private final String description;
}
