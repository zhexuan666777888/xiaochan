package io.github.xiaocan.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.LocalDateTime;

/**
 * 补货/放单事件 VO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RestockEventVO {

    /**
     * 放单完整时间点
     */
    private LocalDateTime eventTime;

    /**
     * 当日时间段（HH:mm，如 "10:00"）
     */
    private String timeOfDay;

    /**
     * 活动/Sku 名称
     */
    private String skuName;

    /**
     * 补货增加的名额数量
     */
    private Integer restockAmount;

    /**
     * 抢光耗时（分钟），null 表示尚未抢光或平缓消耗
     */
    private Double stockoutDurationMinutes;

    /**
     * 是否在观测期内已抢光（库存降为0）
     */
    private Boolean isStockout;
}
