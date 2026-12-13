package io.github.xiaocan.model;

import io.github.xiaocan.model.enums.NotifyFrequencyEnums;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.List;

/**
 * 叠加套利免单/低价监控扩展配置
 */
@EqualsAndHashCode(callSuper = true)
@Data
public class StackRebateExtNotifyConfig extends AbstractExtNotifyConfig {

    public static final BigDecimal DEFAULT_MAX_NET_COST = BigDecimal.TEN;

    /**
     * 是否仅监控 0 元免单（净成本 <= 0）
     */
    private Boolean onlyFreeMeal = false;

    /**
     * 低价提醒的净付上限（含边界）。仅在 onlyFreeMeal 为 false 时生效。
     */
    private BigDecimal maxNetCost = DEFAULT_MAX_NET_COST;

    /**
     * 指定监控的店铺名称列表（为空表示全量监控周边符合条件的店铺）
     */
    private List<String> targetStoreNames;

    /**
     * 是否限制配送距离
     */
    private Boolean limitDistance = true;

    /**
     * 最大配送距离（米），默认 3500 米
     */
    private Integer maxDistance = 3500;

    /**
     * 提醒频率（ONCE 提醒一次后停用 / DAILY 每天提醒一次 / NONE 不提醒）
     */
    private NotifyFrequencyEnums remindFrequency = NotifyFrequencyEnums.DAILY;
}
