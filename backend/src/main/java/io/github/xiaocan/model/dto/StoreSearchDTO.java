package io.github.xiaocan.model.dto;

import io.github.xiaocan.model.enums.StoreTypeEnum;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 通用门店搜索请求参数
 * <p>
 * 聚合小蚕满减、小蚕美团赏金、歪麦三个平台的搜索结果
 */
@Data
public class StoreSearchDTO {

    /**
     * 门店名称，模糊搜索
     */
    private String name;

    /**
     * 城市区编码
     */
    @NotNull(message = "cityCode不能为空")
    private Integer cityCode;

    /**
     * 纬度
     */
    @NotNull(message = "latitude不能为空")
    private String latitude;

    /**
     * 经度
     */
    @NotNull(message = "longitude不能为空")
    private String longitude;

    /**
     * 位置ID（可选，用于上下文行政区与分店匹配）
     */
    private Long locationId;

    /**
     * 来源门店类型（即用户点进来时所在的那条活动类型）。
     * <p>
     * <b>只用于</b>与 {@link #uniqId} 一起过滤掉来源门店自身，<b>不用于</b>决定搜索哪些渠道。
     * 旧注释写"XC_MANJIAN 时不调用小蚕满减搜索"，实现也照着这么写，结果是：
     * 点小蚕满减卡片做跨平台比价时，唯一被跳过的那一路恰恰就是小蚕满减，
     * 而它正是比价的主对象。任何入口都必须搜全部渠道。
     */
    private StoreTypeEnum storeTypeEnum;

    /**
     * 来源门店唯一ID，与 storeTypeEnum 一起过滤掉来源门店自身
     */
    private String uniqId;

}
