package io.github.xiaochan;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 只读探针：对比"城市码正确/错误"与"搜索/列表"两种拉取方式的上游返回差异。
 * 不写库、不改业务逻辑，仅打印证据。
 */
@Disabled("直连上游、消耗配额，仅在需要重新确认上游接口语义时手动运行")
class UpstreamProbeTest {

    /** 嘉利华府庄园：真实位于无锡惠山区(320206)，库里却被存成泰州(321200) */
    private static final String LON = "120.310853";
    private static final String LAT = "31.66395";
    private static final int CITY_WRONG = 321200;   // 泰州（库里存的错值）
    private static final int CITY_RIGHT = 320206;   // 无锡惠山区（坐标真实所属）

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    private static void names(String tag, List<StoreInfo> list) {
        log("---- " + tag + " 共 " + list.size() + " 条活动");
        list.stream()
                .map(s -> s.getName() + " [type=" + s.getType() + ", st=" + s.getStoreTypeEnum()
                        + ", price=" + s.getPrice() + ", rebate=" + s.getRebatePrice()
                        + ", ratio=" + s.getRebateRatio() + ", left=" + s.getLeftNumber() + "]")
                .distinct()
                .limit(200)
                .forEach(x -> log("      " + x));
    }

    @Test
    void probe() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_probe.txt"), true, StandardCharsets.UTF_8);
        Class<?> http = Class.forName("io.github.xiaocan.http.XiaochanHttp");
        Method getList = http.getMethod("getList", Integer.class, String.class, String.class, int.class);
        Method searchList = http.getMethod("searchList", String.class, Integer.class, String.class, String.class, int.class, Integer.class);
        Method getMeituan = http.getMethod("getMeituanList", String.class, String.class, String.class);
        Method searchMeituan = http.getMethod("searchMeituanList", String.class, String.class, String.class, String.class);
        Method postWithRes = http.getDeclaredMethod("postWithRes", String.class, String.class, Integer.class, String.class, String.class);
        Method getBody = http.getDeclaredMethod("getBody", Integer.class, String.class, String.class, int.class, int.class, int.class);
        postWithRes.setAccessible(true);
        getBody.setAccessible(true);

        // ============ A. 列表接口：city_code 正确 vs 错误 ============
        for (int city : new int[]{CITY_WRONG, CITY_RIGHT}) {
            try {
                @SuppressWarnings("unchecked")
                List<StoreInfo> list = (List<StoreInfo>) getList.invoke(null, city, LON, LAT, 0);
                log("==== A. getList city_code=" + city + " (offset=0)");
                log("     请求体: " + getBody.invoke(null, city, LON, LAT, 0, 0, 0));
                names("getList city=" + city, list);
            } catch (Exception e) {
                log("==== A. getList city_code=" + city + " 失败: " + rootMsg(e));
            }
            sleep(800);
        }

        // ============ B. 搜索接口：同城市码 ============
        for (int city : new int[]{CITY_WRONG, CITY_RIGHT}) {
            for (String kw : new String[]{"万香渝", "炒菜"}) {
                try {
                    @SuppressWarnings("unchecked")
                    List<StoreInfo> list = (List<StoreInfo>) searchList.invoke(null, kw, city, LON, LAT, 0, 15);
                    log("==== B. searchList kw=" + kw + " x-City=" + city);
                    names("searchList(" + kw + ") city=" + city, list);
                } catch (Exception e) {
                    log("==== B. searchList kw=" + kw + " city=" + city + " 失败: " + rootMsg(e));
                }
                sleep(800);
            }
        }

        // ============ C. 美团赏金翻页游标字段名探测（关键） ============
        try {
            String body = "{\"lat\":31.66395,\"lon\":120.310853,\"silk_id\":897154359,\"pv_id\":null,"
                    + "\"scene\":1,\"app_id\":20}";
            String raw = (String) postWithRes.invoke(null, "https://gw.xiaocantech.com/rpc", body, null,
                    "SilkwormFusion", "FusionService.GetMeiTuanPromotions");
            JSONObject jo = JSONObject.parseObject(raw);
            log("==== C. GetMeiTuanPromotions(列表接口/常态) 顶层key集合 = " + jo.keySet());
            log("     pv_id        = " + jo.getString("pv_id"));
            log("     page_pv_id   = " + jo.getString("page_pv_id"));
            log("     mt_pv_id     = " + jo.getString("mt_pv_id"));
            JSONArray list = jo.getJSONArray("list");
            log("     list.size    = " + (list == null ? "null" : list.size()));
        } catch (Exception e) {
            log("==== C 失败: " + rootMsg(e));
        }
        sleep(800);

        try {
            String body = "{\"lat\":31.66395,\"lng\":120.310853,\"silk_id\":897154359,\"pv_id\":null,"
                    + "\"sort_type\":3,\"search_word\":\"万香渝\",\"app_id\":20}";
            String raw = (String) postWithRes.invoke(null, "https://gw.xiaocantech.com/rpc", body, null,
                    "SilkwormRcs", "SilkwormRcsService.MeituanShangjinGetPoiList");
            JSONObject jo = JSONObject.parseObject(raw);
            log("==== C2. MeituanShangjinGetPoiList(搜索接口) 顶层key集合 = " + jo.keySet());
            log("     pv_id        = " + jo.getString("pv_id"));
            log("     page_pv_id   = " + jo.getString("page_pv_id"));
            JSONArray poi = jo.getJSONArray("poi_list");
            log("     poi_list.size= " + (poi == null ? "null" : poi.size()));
        } catch (Exception e) {
            log("==== C2 失败: " + rootMsg(e));
        }
        sleep(800);

        // ============ D. 常态 vs 搜索：美团赏金 storeInfos 数量 ============
        for (int i = 0; i < 4; i++) {
            try {
                XcMeituanshangjinPageVO vo = (XcMeituanshangjinPageVO) getMeituan.invoke(null, LON, LAT, i == 0 ? null : "p" + i);
                log("==== D. getMeituanList 第" + (i + 1) + "页 storeInfos="
                        + (vo.getStoreInfos() == null ? "null" : vo.getStoreInfos().size())
                        + ", pagePvId=" + vo.getPagePvId());
            } catch (Exception e) {
                log("==== D 第" + (i + 1) + "页失败: " + rootMsg(e));
            }
            sleep(600);
        }

        // ============ E. 歪麦：城市被硬编码长沙，看返回 ============
        try {
            Class<?> wmmt = Class.forName("io.github.xiaocan.http.WmmtHttp");
            Class<?> dtoCls = Class.forName("io.github.xiaocan.model.dto.WmmtShopListDTO");
            Object dto = dtoCls.getDeclaredConstructor().newInstance();
            dtoCls.getMethod("setLongitude", String.class).invoke(dto, LON);
            dtoCls.getMethod("setLatitude", String.class).invoke(dto, LAT);
            Method m = wmmt.getMethod("getShopList", String.class, String.class, dtoCls);
            Object pageVO = m.invoke(null, null, "长沙市", dto);
            Method getStores = pageVO.getClass().getMethod("getStoreInfos");
            Method getScroll = pageVO.getClass().getMethod("getScrollPageData");
            @SuppressWarnings("unchecked")
            List<StoreInfo> stores = (List<StoreInfo>) getStores.invoke(pageVO);
            log("==== E. 歪麦(强制城市=长沙市, 坐标=无锡惠山) storeInfos="
                    + (stores == null ? "null" : stores.size()) + ", scrollPageData=" + getScroll.invoke(pageVO));
            if (stores != null) {
                Map<String, Integer> byType = new HashMap<>();
                for (StoreInfo s : stores) {
                    byType.merge(String.valueOf(s.getStoreTypeEnum()), 1, Integer::sum);
                }
                log("     类型分布=" + byType);
                stores.stream().map(StoreInfo::getName).distinct().limit(30).forEach(x -> log("      " + x));
            }
        } catch (Exception e) {
            log("==== E 歪麦失败: " + rootMsg(e));
        }

        log("### 探针结束");
        out.close();
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
    }

    private static String rootMsg(Throwable e) {
        Throwable t = e;
        while (t.getCause() != null) t = t.getCause();
        return t.getClass().getSimpleName() + ": " + t.getMessage();
    }
}
