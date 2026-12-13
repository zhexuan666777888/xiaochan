package io.github.xiaocan.util;

import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 城市归属校验的契约测试。
 * <p>
 * 守的是 2026-10-27 的线上事故：泰州（321200）页面出现了
 * 「合德记顺德双皮奶（车陂南店）」「合德记（员村棠石路店）」「蹄花世家（棠东店）」
 * 「平安堂凉茶（黄村店）」等广州门店，且带着以广州为原点计算的 1.9km/2.4km 距离。
 */
public class StoreNameMatcherCityTest {

    private static final int TAIZHOU = 321200;
    private static final int GUANGZHOU = 440106;
    private static final int HUIZHOU = 441302;

    @Test
    void adjoiningProvinceCityAndDistrictAreIndividualPlaceNames() {
        for (String address : new String[]{"江苏省泰州市海陵区城中街道", "泰州市海陵区", "泰州 市 海陵区"}) {
            var local = StoreNameMatcher.resolveLocalDistricts(address, null, "泰州市");
            Assertions.assertTrue(local.districtLevel());
            Assertions.assertTrue(local.tokens().contains("海陵"), local.tokens().toString());
            Assertions.assertTrue(local.tokens().contains("泰州"));
            Assertions.assertFalse(local.tokens().contains("江苏"));
        }
        var cityOnly = StoreNameMatcher.resolveLocalDistricts("江苏省泰州市", null, "泰州市");
        Assertions.assertFalse(cityOnly.districtLevel());
        var other = StoreNameMatcher.resolveLocalDistricts("江苏省无锡市惠山区", null, "无锡市");
        Assertions.assertTrue(other.tokens().contains("惠山"));
        Assertions.assertFalse(other.tokens().contains("海陵"));
    }

    @Test
    @DisplayName("广州门店不得出现在泰州定位下")
    public void testGuangzhouStoresExcludedFromTaizhou() {
        String[] guangzhou = {
                "合德记顺德双皮奶·甜品糖水铺（车陂南店）",
                "合德记顺德双皮奶·甜品糖水铺（员村棠石路店）",
                "平安堂凉茶（黄村店）",
                "江湖渝味烤鱼馆（牛蛙·龙虾·水煮鱼）员村店",
                "蹄花世家·麻辣猪蹄·排骨锅(棠东店)",
                "交悦小黄屋成人情趣（飞机杯·避孕套·琶洲店）",
        };
        for (String name : guangzhou) {
            Assertions.assertFalse(StoreNameMatcher.isStoreInCity(name, TAIZHOU),
                    "泰州定位下不应出现广州门店: " + name);
        }
    }

    @Test
    @DisplayName("深圳/桂林/长沙等异地门店同样要拦")
    public void testOtherCitiesExcluded() {
        String[] foreign = {
                "京和北·北京烤鸭（沙井店）",
                "京广福北京烤鸭（桂林总店）",
                "九芝堂·草本非茶（人参水·长沙伍家岭店）",
                "京无双北京烤鸭(鹰潭店)",
                "鸡柳大人(沙坪坝万达广场店)",
        };
        for (String name : foreign) {
            Assertions.assertFalse(StoreNameMatcher.isStoreInCity(name, TAIZHOU),
                    "泰州定位下不应出现异地门店: " + name);
        }
    }

    @Test
    @DisplayName("泰州本地门店必须放行（不能误杀）")
    public void testTaizhouStoresKept() {
        String[] local = {
                "DQ·蛋糕·冰淇淋(泰州大卫茂店)",
                "燕喜娜·姨妈热饮·鲜炖燕窝（泰州万达店）",
                "茶百道（泰州海陵老街店）",
                "龙餐厅·徐福烩饭（海陵北路店）",
                "遥想当年公瑾爆蛋饭",
                "四寶快餐",
                "老王烧烤",
                "李苏福现炒小碗菜",
                "瘪嘴吧•老鸭粉丝汤•百斤老鸭一锅汤",
        };
        for (String name : local) {
            Assertions.assertTrue(StoreNameMatcher.isStoreInCity(name, TAIZHOU),
                    "泰州本地门店不应被误杀: " + name);
        }
    }

    @Test
    @DisplayName("广州定位下，广州门店必须放行")
    public void testGuangzhouContextKeepsGuangzhouStores() {
        Assertions.assertTrue(StoreNameMatcher.isStoreInCity(
                "合德记顺德双皮奶·甜品糖水铺（车陂南店）", GUANGZHOU));
        Assertions.assertTrue(StoreNameMatcher.isStoreInCity(
                "平安堂凉茶（黄村店）", GUANGZHOU));
        Assertions.assertTrue(StoreNameMatcher.isStoreInCity(
                "蹄花世家·麻辣猪蹄·排骨锅(棠东店)", GUANGZHOU));
    }

    @Test
    @DisplayName("惠州定位下，惠州门店放行、广州门店仍拦")
    public void testHuizhouContext() {
        Assertions.assertTrue(StoreNameMatcher.isStoreInCity("万州烤鱼在惠州（牛蛙·烧烤·惠城店）", HUIZHOU));
        Assertions.assertFalse(StoreNameMatcher.isStoreInCity("合德记（车陂南店）", HUIZHOU));
    }

    @Test
    @DisplayName("缺城市编码时保守放行")
    public void testNullCityCodeKeepsAll() {
        Assertions.assertTrue(StoreNameMatcher.isStoreInCity("合德记（车陂南店）", null));
        Assertions.assertTrue(StoreNameMatcher.isStoreInCity(null, TAIZHOU));
    }
}
