package io.github.xiaocan.model.vo;

import io.github.xiaocan.model.StoreInfo;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class StoreCompareVO {

    /**
     * 聚合对齐后的商户名称
     */
    private String matchedStoreName;

    /**
     * 门店图标
     */
    private String icon;

    /**
     * 距离
     */
    private String distanceStr;

    /**
     * 匹配置信度（0~100%）
     */
    private Integer matchConfidence;

    /**
     * 小蚕平台的活动列表（可能包含满减和赏金）
     */
    private List<StoreInfo> xiaochanActivities;

    /**
     * 美团/歪麦平台的活动列表
     */
    private List<StoreInfo> meituanActivities;

    /**
     * 是否在两个平台均有活动
     */
    private Boolean isOverlap;

    /**
     * 推荐优选平台：XIAOCHAN / MEITUAN / EQUAL
     */
    private String bestPlatform;

    /**
     * 推荐理由说明（例如：“小蚕返现比例更高(25% vs 20%)”、“美团无需评价门槛更低”）
     */
    private String recommendReason;

    /**
     * 是否有可抢名额
     */
    private Boolean hasAvailable;
}
