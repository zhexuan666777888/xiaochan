package io.github.xiaocan.model.vo;

import io.github.xiaocan.model.StoreInfo;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.math.BigDecimal;

/**
 * 小蚕满返 + 外部比例返 叠加套利/免费吃模型
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StackRebateVO {

    /**
     * 门店名称
     */
    private String storeName;

    /**
     * 门店图标
     */
    private String icon;

    /**
     * 距离
     */
    private String distanceStr;

    /**
     * 小蚕原活动信息（满返）
     */
    private StoreInfo xiaochanStore;

    /**
     * 外部比例返活动信息（歪麦/美团赏金/晓晓）
     */
    private StoreInfo ratioStore;

    /**
     * 比例返所在平台名称（例如 "美团赏金"、"歪麦"、"晓晓"）
     */
    private String ratioPlatformName;

    /**
     * 小蚕要求的实付门槛金额（例如 30 元）
     */
    private BigDecimal fullPayPrice;

    /**
     * 小蚕实付满返金额（例如 18 元）
     */
    private BigDecimal xcRebatePrice;

    /**
     * 外部平台返现比例（例如 50%）
     */
    private BigDecimal rebateRatio;

    /**
     * 外部平台最高返现限额（例如 15 元）
     */
    private BigDecimal rebateMax;

    /**
     * 外部平台预计返现金额：min(fullPayPrice * rebateRatio, rebateMax)
     */
    private BigDecimal ratioActualRebate;

    /**
     * 双平台叠加总返利：xcRebatePrice + ratioActualRebate
     */
    private BigDecimal totalRebate;

    /**
     * 最终净实付成本：fullPayPrice - totalRebate
     * 若 <= 0，则为 0 元吃甚至反赚！
     */
    private BigDecimal netCost;

    /**
     * 是否达成 0 元吃 / 免费吃（netCost <= 0）
     */
    private Boolean isFreeMeal;

    /**
     * 倒赚金额（当 netCost < 0 时，赚取的差价）
     */
    private BigDecimal profit;

    /**
     * 标签描述（例如 "🔥 0元免单并反赚3元" 或 "超低价实付4元"）
     */
    private String badgeText;

    /**
     * 是否双方均有名额
     */
    private Boolean bothAvailable;

    /** 任一侧仅有历史记录，不能视为当前库存。 */
    private boolean historical;

    /**
     * 小蚕活动抢单时段（例如 "10:30-21:00"）
     */
    private String xcTimeRange;

    /**
     * 比例返活动抢单时段（例如 "00:00-24:00"）
     */
    private String ratioTimeRange;

    /**
     * 双平台共同可下单重叠时段（例如 "10:30-21:00"）
     */
    private String commonTimeRange;

    /**
     * 当前时刻是否在小蚕抢单时段内
     */
    private Boolean xcInTime;

    /**
     * 当前时刻是否在比例返抢单时段内
     */
    private Boolean ratioInTime;

    /**
     * 双平台当前是否均处于可抢单时段内
     */
    private Boolean bothInTime;

    /**
     * 所有匹配到的比例返平台候选明细（按净成本升序排列）
     * 第一条即为当前选中的最优方案
     */
    private java.util.List<RatioCandidate> allRatioCandidates;

    /**
     * 单个比例返平台候选明细
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class RatioCandidate {
        /** 平台名称 ("美团赏金" / "歪麦比例返") */
        private String platformName;
        /** 返现比例（显示用，如 24 表示 24%） */
        private BigDecimal rebateRatio;
        /** 最高限额 */
        private BigDecimal rebateMax;
        /** 预计实际返现金额 */
        private BigDecimal actualRebate;
        /** 搭配此平台后的净成本 */
        private BigDecimal netCost;
        /** 是否为当前最优选择 */
        private Boolean isBest;
        /** 此档同时满足当前名额和时段条件。 */
        private boolean available;
    }
}
