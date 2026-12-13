package io.github.xiaochan;

import io.github.xiaocan.http.WmmtHttp;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.vo.WmPageVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import lombok.extern.slf4j.Slf4j;
import org.junit.jupiter.api.Test;

import java.util.List;

@org.junit.jupiter.api.Tag("live")
@Slf4j
public class LiveFetchTest {

    @Test
    public void testFetchXiaochanList() {
        log.info("========== 开始测试调取【小蚕霸王餐】真实数据 ==========");
        try {
            List<StoreInfo> list = XiaochanHttp.getList(321200, "119.940028", "32.478346", 0);
            log.info("小蚕霸王餐返回门店数量: {}", list != null ? list.size() : 0);
            if (list != null && !list.isEmpty()) {
                for (int i = 0; i < Math.min(list.size(), 5); i++) {
                    StoreInfo s = list.get(i);
                    log.info("【小蚕真实门店 {}】店名: {}, 类型: {}, 实付门槛: ¥{}, 返现: ¥{}, 剩余库存: {}, 开始时间: {}",
                            i + 1, s.getName(), s.getStoreTypeEnum(), s.getPrice(), s.getRebatePrice(), s.getLeftNumber(), s.getStartTime());
                }
            } else {
                log.warn("小蚕霸王餐返回空列表");
            }
        } catch (Exception e) {
            log.error("小蚕霸王餐调取异常: {}", e.getMessage(), e);
        }
    }

    @Test
    public void testGetListVariations() {
        log.info("========== 测试 GetStorePromotionList 变体 ==========");
        // 尝试 1: store_type = 99, promotion_sort = 1 (同 searchList)
        try {
            java.util.Map<String, Object> body = new java.util.HashMap<>();
            body.put("latitude", new java.math.BigDecimal("32.478346"));
            body.put("longitude", new java.math.BigDecimal("119.940028"));
            body.put("promotion_sort", 1);
            body.put("store_type", 99);
            body.put("offset", 0);
            body.put("number", 30);
            body.put("silk_id", 0);
            body.put("promotion_category", 0);
            body.put("store_platform", 0);
            body.put("app_id", 20);
            java.lang.reflect.Method m = io.github.xiaocan.http.XiaochanHttp.class.getDeclaredMethod("postWithRes", String.class, String.class, Integer.class, String.class, String.class);
            m.setAccessible(true);
            String res = (String) m.invoke(null, "https://gw.xiaocantech.com/rpc", com.alibaba.fastjson2.JSONObject.toJSONString(body), 321200, "SilkwormRec", "RecService.GetStorePromotionList");
            log.info("变体1 成功! res length: {}", res != null ? res.length() : 0);
        } catch (Exception e) {
            log.error("变体1 失败: {}", e.getCause() != null ? e.getCause().getMessage() : e.getMessage());
        }
    }

    @Test
    public void testSearchEmptyKeyword() {
        log.info("========== 测试 searchMeituanList ==========");
        try {
            java.lang.reflect.Method m = XiaochanHttp.class.getDeclaredMethod("postWithRes", String.class, String.class, Integer.class, String.class, String.class);
            m.setAccessible(true);
            java.util.Map<String, Object> body = new java.util.HashMap<>();
            body.put("silk_id", 0);
            body.put("latitude", new java.math.BigDecimal("32.478346"));
            body.put("longitude", new java.math.BigDecimal("119.940028"));
            body.put("promotion_sort", 1);
            body.put("store_platform", 0);
            body.put("store_type", 99);
            body.put("offset", 0);
            body.put("number", 30);
            body.put("keyword", "汉堡");
            body.put("promotion_category", 0);
            body.put("app_id", 20);
            String r = (String) m.invoke(null, "https://gw.xiaocantech.com/rpc", com.alibaba.fastjson2.JSONObject.toJSONString(body), null, "SilkwormRec", "RecService.SearchStorePromotionList");
            System.out.println("WITH cityCode=null: " + r);
        } catch (Exception e) {
            System.out.println("SearchStorePromotionList error: " + e.getMessage());
        }
    }

    @Test
    public void testFetchXiaochanMeituanShangjin() {
        log.info("========== 开始测试调取【小蚕美团赏金】真实数据 ==========");
        try {
            XcMeituanshangjinPageVO vo = XiaochanHttp.getMeituanList("116.397428", "39.90923", "");
            List<StoreInfo> list = vo != null ? vo.getStoreInfos() : null;
            log.info("小蚕美团赏金返回门店数量: {}", list != null ? list.size() : 0);
            if (list != null && !list.isEmpty()) {
                for (int i = 0; i < Math.min(list.size(), 5); i++) {
                    StoreInfo s = list.get(i);
                    log.info("【小蚕赏金真实门店 {}】店名: {}, 返现比例: {}%, 最高返: ¥{}, 剩余库存: {}",
                            i + 1, s.getName(), s.getRebateRatio() != null ? s.getRebateRatio().multiply(new java.math.BigDecimal(100)) : 0,
                            s.getRebateMax(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("小蚕美团赏金调取异常: {}", e.getMessage(), e);
        }
    }

    @Test
    public void testFetchWmmtList() {
        log.info("========== 开始测试调取【歪麦霸王餐】真实数据 ==========");
        try {
            WmmtShopListDTO dto = new WmmtShopListDTO();
            dto.setLongitude("104.08329");
            dto.setLatitude("30.65618");
            WmPageVO pageVO = WmmtHttp.getShopList("", "成都市", dto);
            List<StoreInfo> list = pageVO != null ? pageVO.getStoreInfos() : null;
            log.info("歪麦霸王餐返回门店数量: {}", list != null ? list.size() : 0);
            if (list != null && !list.isEmpty()) {
                for (int i = 0; i < Math.min(list.size(), 5); i++) {
                    StoreInfo s = list.get(i);
                    log.info("【歪麦真实门店 {}】店名: {}, 平台: {}, 门槛: ¥{}, 返现: ¥{}, 比例: {}%, 剩余: {}",
                            i + 1, s.getName(), s.getStoreTypeEnum(), s.getPrice(), s.getRebatePrice(), s.getRebateRatio(), s.getLeftNumber());
                }
            }
        } catch (Exception e) {
            log.error("歪麦霸王餐调取异常: {}", e.getMessage(), e);
        }
    }

    @Test
    public void testXiaochanDeepPagination() {
        String lon = "119.940028";
        String lat = "32.478346";
        Integer cityCode = 321200;

        List<StoreInfo> allXc = new java.util.ArrayList<>();
        for (int offset = 0; offset < 300; offset += 30) {
            try {
                List<StoreInfo> page = XiaochanHttp.getList(cityCode, lon, lat, offset);
                if (page == null || page.isEmpty()) {
                    log.info("Offset {} returned empty, stopping", offset);
                    break;
                }
                allXc.addAll(page);
                log.info("Offset {} returned {} stores, total so far: {}", offset, page.size(), allXc.size());
            } catch (Exception e) {
                log.error("Offset {} error: {}", offset, e.getMessage());
                break;
            }
        }
        log.info("Xiaochan total fetched: {}", allXc.size());
    }
}
