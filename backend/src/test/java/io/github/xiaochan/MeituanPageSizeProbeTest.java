package io.github.xiaochan;

import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

/**
 * 探测小蚕美团赏金列表接口是否支持"每页条数"参数。
 * <p>
 * 常态要翻 9~11 页（每页仅 10 个 POI）才能取全比例返池，占整个叠加分析一半以上耗时。
 * 如果上游认某个分页大小参数，就能把往返次数砍到 1/3 以下 —— 比缓存更根本。
 */
@Disabled("直连上游、消耗配额，仅在需要确认上游是否支持分页大小时手动运行")
class MeituanPageSizeProbeTest {

    private static final String LON = "120.310853";
    private static final String LAT = "31.66395";

    @Test
    void probe() throws Exception {
        PrintStream out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_pagesize.txt"), true, StandardCharsets.UTF_8);
        Class<?> http = Class.forName("io.github.xiaocan.http.XiaochanHttp");
        Method post = http.getDeclaredMethod("postWithRes", String.class, String.class, Integer.class, String.class, String.class);
        post.setAccessible(true);

        // 基线 + 各种可能的分页大小参数名
        String[] extra = {
                "",
                ",\"limit\":50",
                ",\"number\":50",
                ",\"page_size\":50",
                ",\"pageSize\":50",
                ",\"size\":50",
                ",\"count\":50",
                ",\"page_num\":50",
        };
        for (String e : extra) {
            String body = "{\"lat\":31.66395,\"lon\":120.310853,\"silk_id\":897154359,\"pv_id\":null,"
                    + "\"scene\":1,\"app_id\":20" + e + "}";
            try {
                String raw = (String) post.invoke(null, "https://gw.xiaocantech.com/rpc", body, null,
                        "SilkwormFusion", "FusionService.GetMeiTuanPromotions");
                JSONObject jo = JSONObject.parseObject(raw);
                JSONArray list = jo.getJSONArray("list");
                int poi = list == null ? -1 : list.size();
                int plans = 0;
                if (list != null) {
                    for (int i = 0; i < list.size(); i++) {
                        JSONArray p = list.getJSONObject(i).getJSONArray("plan_activity_info_list");
                        plans += p == null ? 0 : p.size();
                    }
                }
                out.println("附加参数[" + (e.isEmpty() ? "(无，基线)" : e) + "] → POI数=" + poi + ", 活动数=" + plans
                        + ", 顶层key=" + jo.keySet());
            } catch (Exception ex) {
                Throwable t = ex;
                while (t.getCause() != null) t = t.getCause();
                out.println("附加参数[" + (e.isEmpty() ? "(无，基线)" : e) + "] → 异常: " + t.getMessage());
            }
            Thread.sleep(700);
        }
        out.println("### 若某个参数的 POI 数明显大于基线，说明上游认这个分页大小参数");
        out.close();
    }
}
