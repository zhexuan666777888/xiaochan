package io.github.xiaocan.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 门店库存记录
 * @author wangxiaodong
 * @date 2026/7/23
 */
@Data
@TableName("store_inventory_history")
public class StoreInventoryHistoryEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 门店名称
     */
    private String name;

    /**
     * 门店唯一标识
     */
    private String uniqueId;

    /**
     * 库存数量
     */
    private Integer inventory;

    /**
     * 门店类型
     */
    private StoreTypeEnum storeType;

    /**
     * 活动id（对应 StoreInfo.promotionId）
     */
    private String skuId;

    /**
     * 活动名称（如：满X返Y、返x%最高Y）
     */
    private String skuName;

    /**
     * 抓取该记录时的城市行政区划编码（如 321200=泰州、440106=广州）。
     * <p>
     * <b>为什么必须加这个字段：</b>这张表原本没有任何位置信息，全平台所有城市的门店
     * 混在一张表里。快照池只能靠「该 uniqId 在某个 location 的推送历史里出现过」反推归属，
     * 而多地址用户的同一 uniqId 会出现在多个 location，导致广州门店串进泰州页面
     * （2026-10-27 线上事故：泰州叠加页出现「合德记（车陂南店）」「蹄花世家（棠东店）」）。
     * <p>
     * 有了这个字段，快照池可以直接 {@code where city_code = ?} 精确隔离，
     * 不再需要任何启发式反推。
     */
    private Integer cityCode;

    /**
     * 抓取该记录时的定位 ID。
     * <p>
     * 比 cityCode 更细一级：同一城市内不同地址的商圈不同，
     * 快照池按 locationId 隔离才能保证「这个地址看到的店，就是当初为这个地址抓的店」。
     */
    private Long locationId;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;

}
