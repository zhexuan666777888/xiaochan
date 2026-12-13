package io.github.xiaocan.model.dto;

import lombok.Data;

@Data
public class StoreCompareQueryDTO {

    /**
     * 地址ID
     */
    private Long locationId;

    public void setLocationId(Object id) {
        if (id == null) {
            this.locationId = null;
            return;
        }
        if (id instanceof Number) {
            this.locationId = ((Number) id).longValue();
            return;
        }
        String str = id.toString().trim();
        try {
            this.locationId = Long.parseLong(str);
        } catch (Exception e) {
            this.locationId = null;
        }
    }

    /**
     * 经度
     */
    private String longitude;

    /**
     * 纬度
     */
    private String latitude;

    /**
     * 城市编码
     */
    private Integer cityCode;

    /**
     * 城市名称（如 "长沙市"）
     */
    private String cityName;

    /**
     * 搜索关键词（按店名搜索对比）
     */
    private String keyword;

    /**
     * 是否仅展示双平台重合的店铺（默认 true）
     */
    private Boolean onlyOverlap = true;

    /**
     * 是否仅展示有名额的活动（兼容旧入参）
     */
    private Boolean onlyAvailable = false;

    /** 在同店择优之前筛选，避免有库存的付费档遮住已售罄的免单档。 */
    private Boolean onlyFreeMeal = false;

    /** 叠加列表可请求同店的所有档位。监控和旧客户端仍取每店一个优选方案。 */
    private boolean includeAllPlans;

    /** 页面等候完整结果时只读已返回的页，不启动上游查询、不参与提醒。 */
    private boolean previewOnly;

    /** 自动更新页面仅读取本机已有数据。不会发起列表、补查或翻页。 */
    private boolean localOnly;

    /**
     * 名额筛选状态：ALL (全部，包含可抢和不可抢), AVAILABLE (仅可抢), UNAVAILABLE (仅不可抢)
     */
    private String availabilityFilter = "ALL";
}
