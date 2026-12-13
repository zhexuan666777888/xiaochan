package io.github.xiaocan.adapter;

import io.github.xiaocan.model.StoreInfo;

import java.util.List;

/**
 * 外部按比例返利平台统一适配器接口
 * 支持美团赏金、歪麦、晓晓等任意比例返平台
 */
public interface RatioRebatePlatformAdapter {

    /**
     * 平台代码标识，例如 "XIAOCHAN_MTSJ", "WAIMAI_MTSJ", "XIAOXIAO"
     */
    String getPlatformCode();

    /**
     * 平台显示名称，例如 "美团赏金", "歪麦赏金", "晓晓返利"
     */
    String getPlatformName();

    /**
     * 拉取指定区域下的按比例返利门店活动列表
     *
     * @param longitude 经度
     * @param latitude  纬度
     * @param keyword   搜索关键词（可选）
     * @return 比例返利门店列表
     */
    List<StoreInfo> fetchRatioStores(String longitude, String latitude, String keyword);
}
