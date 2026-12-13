package io.github.xiaocan.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.Map;

/**
 * 实时池状态（渠道健康条）：叠加页顶部展示"本次数据由哪些渠道贡献了多少条"。
 * 字段为 null 表示对应池尚未拉取过（缓存未热），前端隐藏而非显示 0。
 */
@Data
@Builder(toBuilder = true)
@NoArgsConstructor
@AllArgsConstructor
public class PoolStatusVO {

    /** 小蚕满减基准池条数 */
    private Integer xcManjianCount;

    /** 歪麦满减池条数 */
    private Integer wmManjianCount;

    private Integer xxManjianCount;

    /** 比例返池总条数 */
    private Integer ratioCount;

    /** 比例返各平台贡献条数（平台名 -> 条数） */
    private Map<String, Integer> ratioContribution;

    /** 本轮未完成或受限的渠道，正常空列表不算异常。 */
    private Map<String, String> channelIssues;

    /** 已通过位置、平台和活动字段校验的活动数量。 */
    private Integer localFullCount;
    private Integer localRatioCount;
    private Integer recoveredDistanceCount;

    /** 本次关键词命中的实时门店数，以及库存和免单筛选前能配成同店的数量。 */
    private Integer matchedFullShopCount;
    private Integer matchedRatioShopCount;
    private Integer pairedShopCount;

    /** 缓存写入时间（epoch ms），用于展示新鲜度 */
    private Long cachedAt;

    /** 各平台本轮已确认的原始时间。重新计算不能重置渠道时间。 */
    private Map<String, Long> confirmedAt;
    private Long calculatedAt;
    private Long xcAttemptedAt;
    private Long xcNextCheckAt;
    private Boolean xcRefreshing;

    /** 小蚕满减列表当前是否不可用。 */
    private boolean xcListUnavailable;
}
