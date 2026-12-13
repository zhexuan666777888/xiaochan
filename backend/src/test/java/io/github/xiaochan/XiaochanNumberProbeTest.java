package io.github.xiaochan;

import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StoreInfo;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * 单变量探针：定位「回退关键词全部报参数错误」的真正原因。
 * <p>
 * 已确认线索：能成功的搜索路径传 number=15，报错的回退路径传 number=30。
 * 本探针只改 number 这一个变量做对照，并用反射探测列表接口的 403 是否也与 number 有关。
 * <p>
 * 手动运行：
 * mvn -o test -DskipTests=false -Dtest=XiaochanNumberProbeTest "-DfailIfNoTests=false"
 * "-Djunit.jupiter.conditions.deactivate=org.junit.jupiter.engine.extension.DisabledCondition"
 */
@Disabled("手动探针：会真实请求上游，默认不参与构建")
class XiaochanNumberProbeTest {

    private static final String LON = "119.94094831349206";
    private static final String LAT = "32.4766960436508";
    private static final Integer CITY = 321200;
    private static final String KW = "店";

    @Test
    void numberBoundary() throws Exception {
        PrintStream out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_number.txt"),
                true, StandardCharsets.UTF_8);

        out.println("=== A. 搜索接口 SearchStorePromotionList：只改 number ===");
        for (int n : new int[]{15, 20, 25}) {
            try {
                List<StoreInfo> r = XiaochanHttp.searchList(KW, CITY, LON, LAT, 0, n);
                out.println("  number=" + n + " -> 成功 条数=" + (r == null ? -1 : r.size()));
            } catch (Exception e) {
                out.println("  number=" + n + " -> 失败: " + e.getMessage());
            }
            Thread.sleep(700);
        }

        out.println();
        out.println("=== C. number=20 时：10 个关键词并发 vs 串行 ===");
        String[] kws = {"店", "饭", "餐", "面", "茶", "炸", "烤", "小吃", "麦", "堡"};
        java.util.concurrent.atomic.AtomicInteger cOk = new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger cItems = new java.util.concurrent.atomic.AtomicInteger();
        java.util.List<java.util.concurrent.CompletableFuture<Void>> fs = new java.util.ArrayList<>();
        long tc = System.currentTimeMillis();
        for (String kw : kws) {
            fs.add(java.util.concurrent.CompletableFuture.runAsync(() -> {
                try {
                    List<StoreInfo> r = XiaochanHttp.searchList(kw, CITY, LON, LAT, 0, 20);
                    int n = r == null ? 0 : r.size();
                    cOk.incrementAndGet();
                    cItems.addAndGet(n);
                } catch (Exception ignored) {
                }
            }));
        }
        java.util.concurrent.CompletableFuture.allOf(fs.toArray(new java.util.concurrent.CompletableFuture[0])).join();
        out.println("  并发(number=20): 成功 " + cOk.get() + "/10，累计条数=" + cItems.get()
                + "，用时=" + (System.currentTimeMillis() - tc) + "ms");

        int sOk = 0, sItems = 0;
        long ts = System.currentTimeMillis();
        for (String kw : kws) {
            try {
                List<StoreInfo> r = XiaochanHttp.searchList(kw, CITY, LON, LAT, 0, 20);
                sOk++;
                sItems += (r == null ? 0 : r.size());
            } catch (Exception ignored) {
            }
            Thread.sleep(200);
        }
        out.println("  串行(number=20, 间隔200ms): 成功 " + sOk + "/10，累计条数=" + sItems
                + "，用时=" + (System.currentTimeMillis() - ts) + "ms");
        out.println("  => 并发可用则保持并发，否则改为串行");

        out.println();
        out.println("=== B. 列表接口 GetStorePromotionList：原样 vs number 改成 15 ===");
        Field baseUrl = XiaochanHttp.class.getDeclaredField("BASE_URL");
        baseUrl.setAccessible(true);
        String url = (String) baseUrl.get(null);

        Method getBody = XiaochanHttp.class.getDeclaredMethod("getBody",
                Integer.class, String.class, String.class, int.class, int.class, int.class);
        getBody.setAccessible(true);
        String originBody = (String) getBody.invoke(null, CITY, LON, LAT, 0, 0, 0);

        Method postWithRes = XiaochanHttp.class.getDeclaredMethod("postWithRes",
                String.class, String.class, Integer.class, String.class, String.class);
        postWithRes.setAccessible(true);

        out.println("  原始请求体: " + originBody);
        for (int n : new int[]{30, 15, 10}) {
            String body = originBody.replace("\"number\":30", "\"number\":" + n);
            try {
                Object res = postWithRes.invoke(null, url, body, CITY,
                        "SilkwormRec", "RecService.GetStorePromotionList");
                String s = String.valueOf(res);
                out.println("  number=" + n + " -> 成功, 响应前 200 字: "
                        + s.substring(0, Math.min(200, s.length())));
            } catch (Exception e) {
                Throwable c = e.getCause() != null ? e.getCause() : e;
                out.println("  number=" + n + " -> 失败: " + c.getMessage());
            }
            Thread.sleep(900);
        }
        out.close();
    }
}
