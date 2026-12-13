package io.github.xiaocan.util;

import java.math.BigDecimal;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 小蚕库存快照（store_inventory_history）字段解析工具。
 * <p>
 * 写库时满减活动的 {@code sku_name} 固定为「满X返Y」格式（见
 * StoreInventoryHistoryServiceImpl.buildSkuName），据此可无损还原
 * price（实付门槛）与 rebatePrice（返现金额）。收藏护航、本地快照池
 * 共用本解析，口径改动只改这一处。
 */
public final class XiaoChanSnapshotParser {

    private static final Pattern MANJIAN_SKU_PATTERN =
            Pattern.compile("^满(\\d+(?:\\.\\d+)?)返(\\d+(?:\\.\\d+)?)$");

    private static final Pattern RATIO_SKU_PATTERN =
            Pattern.compile("^返(\\d+(?:\\.\\d+)?)%(?:最高(\\d+(?:\\.\\d+)?)?)?$");

    private XiaoChanSnapshotParser() {
    }

    /**
     * 解析满减活动的 sku_name。
     *
     * @return [price, rebatePrice]；格式不符（老数据/脏数据）返回 null
     */
    public static BigDecimal[] parseManjianSkuName(String skuName) {
        if (skuName == null) {
            return null;
        }
        Matcher m = MANJIAN_SKU_PATTERN.matcher(skuName.trim());
        if (!m.matches()) {
            return null;
        }
        try {
            return new BigDecimal[]{new BigDecimal(m.group(1)), new BigDecimal(m.group(2))};
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析比例返利（美团赏金/歪麦赏金/晓晓比例）活动的 sku_name（形如「返5%最高3」或「返0.24%最高6」）。
     *
     * @return [rebateRatio, rebateMax]；格式不符返回 null
     */
    public static BigDecimal[] parseRatioSkuName(String skuName) {
        if (skuName == null) {
            return null;
        }
        Matcher m = RATIO_SKU_PATTERN.matcher(skuName.trim());
        if (!m.matches()) {
            return null;
        }
        try {
            BigDecimal ratio = new BigDecimal(m.group(1));
            BigDecimal max = (m.groupCount() >= 2 && m.group(2) != null && !m.group(2).isEmpty())
                    ? new BigDecimal(m.group(2))
                    : BigDecimal.TEN;
            return new BigDecimal[]{ratio, max};
        } catch (Exception e) {
            return null;
        }
    }
}
