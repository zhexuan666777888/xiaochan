package io.github.xiaocan.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 门店放单规律画像与预测 VO
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StoreScheduleProfileVO {

    /**
     * 门店唯一标识
     */
    private String uniqueId;

    /**
     * 门店名称
     */
    private String storeName;

    /**
     * 预测每日高发放单时间点（例如 ["10:00", "14:00", "17:30"]）
     */
    private List<String> predictedTimes;

    /**
     * 抢单难度：EXTREME (秒光 <2min), HARD (手慢无 2~5min), MEDIUM (5~15min), EASY (>15min), UNKNOWN
     */
    private String difficulty;

    /**
     * 难度描述（例如 "🔥 极难抢 (平均 1.5 分钟抢光)"）
     */
    private String difficultyDesc;

    /**
     * 平均抢光耗时（分钟）
     */
    private Double avgStockoutMinutes;

    /**
     * 历史观测到的补单次数
     */
    private Integer totalRestockCount;

    /**
     * 建议提前提醒时间（默认提前 5 分钟）
     */
    private Integer recommendAdvanceNoticeMinutes;

    /**
     * 24 小时放单分布（0~23 小时，每个小时内发生的补单次数）
     */
    private List<Integer> hourlyDistribution;

    /**
     * 最近若干次补货事件明细
     */
    private List<RestockEventVO> recentEvents;
}
