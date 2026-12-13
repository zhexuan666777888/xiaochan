package io.github.xiaocan.model.dto;

import lombok.Data;

/**
 * 晓晓优选门店活动列表查询参数
 */
@Data
public class XiaoxiaoShopListDTO {

    /**
     * 门店名称或搜索关键词
     */
    private String name;

    /**
     * 纬度
     */
    private String latitude;

    /**
     * 经度
     */
    private String longitude;

    /**
     * 当前位置ID
     */
    private Long locationId;

    /**
     * 页码（从 1 开始）
     */
    private Integer page = 1;

    /**
     * 每页数量（默认 10）
     */
    private Integer pageSize = 10;

    /**
     * 翻页游标 (上一页返回的 pagePvId)
     */
    private String pagePvId;

    /**
     * 请求会话ID (上一页返回的 requestId)
     */
    private String requestId;

    /**
     * 行政区划代码 (如 320206)
     */
    private String adCode;

}
