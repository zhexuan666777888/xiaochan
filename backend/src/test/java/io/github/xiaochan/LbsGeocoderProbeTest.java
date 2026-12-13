package io.github.xiaochan;

import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;

/**
 * 只读探针：验证上游 SilkwormLbs 网关是否有逆地理编码（Geocoder）方法。
 * 2026-10-02 已探明：SilkwormLbsService.Geocoder 存在，lat/lng 需数字类型，
 * result 为二次序列化 JSON 字符串，adcode 跟坐标走（无锡+泰州头返回 320206）。
 * 结论已落地到 XiaochanHttp.reverseGeocode / parseGeocoderBody + GeocoderParseTest。
 * 不写库、不改业务逻辑，仅打印证据。
 */
@Disabled("直连上游、消耗配额，仅在需要重新确认上游接口语义时手动运行")
class LbsGeocoderProbeTest {

    /** 泰州默认坐标（与 XiaochanHttp 兜底一致） */
    private static final String TAIZHOU_LAT = "32.478346";
    private static final String TAIZHOU_LNG = "119.940028";
    /** 无锡惠山真实坐标（UpstreamProbeTest 同款，跨市验证 adCode 正确性） */
    private static final String WUXI_LAT = "31.66395";
    private static final String WUXI_LNG = "120.310853";

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    private String callPost(Method postWithRes, String body, Integer cityCode,
                            String serverName, String methodName) {
        try {
            return (String) postWithRes.invoke(null, "https://gw.xiaocantech.com/rpc",
                    body, cityCode, serverName, methodName);
        } catch (Exception e) {
            return "!! invoke failed: " + e.getCause();
        }
    }

    @Test
    void probeGeocoder() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_lbs_geocoder_probe.txt"),
                true, StandardCharsets.UTF_8);
        Class<?> http = Class.forName("io.github.xiaocan.http.XiaochanHttp");
        Method postWithRes = http.getDeclaredMethod("postWithRes",
                String.class, String.class, Integer.class, String.class, String.class);
        postWithRes.setAccessible(true);

        String server = "SilkwormLbs";
        String[] methodNames = {
                "SilkwormLbsService.Geocoder",
                "SilkwormLbsService.ReverseGeocoder",
                "SilkwormLbsService.Geocode",
        };
        String[] bodies = {
                JSONObject.toJSONString(new JSONObject()
                        .fluentPut("lat", Double.parseDouble(TAIZHOU_LAT))
                        .fluentPut("lng", Double.parseDouble(TAIZHOU_LNG))
                        .fluentPut("silk_id", 0)
                        .fluentPut("app_id", 20)),
                JSONObject.toJSONString(new JSONObject()
                        .fluentPut("lat", Double.parseDouble(TAIZHOU_LAT))
                        .fluentPut("lng", Double.parseDouble(TAIZHOU_LNG))
                        .fluentPut("get_poi", 0)
                        .fluentPut("silk_id", 0)
                        .fluentPut("app_id", 20)),
                JSONObject.toJSONString(new JSONObject()
                        .fluentPut("location", new JSONObject()
                                .fluentPut("lat", Double.parseDouble(TAIZHOU_LAT))
                                .fluentPut("lng", Double.parseDouble(TAIZHOU_LNG)))
                        .fluentPut("silk_id", 0)
                        .fluentPut("app_id", 20)),
        };

        for (String methodName : methodNames) {
            for (int i = 0; i < bodies.length; i++) {
                String body = bodies[i];
                log("==== " + methodName + " / body#" + (i + 1) + " ====");
                log("req: " + body);
                String res = callPost(postWithRes, body, 321200, server, methodName);
                log("res: " + (res == null ? "null" : res.substring(0, Math.min(res.length(), 3000))));
                log("");
            }
        }

        // 交叉验证：无锡坐标 + 泰州的 x-City 头，若 adcode 仍随坐标变化（320206 惠山区），
        // 说明 adcode 由坐标计算、与请求头无关，实现时请求头随便填默认值即可
        String wuxiBody = JSONObject.toJSONString(new JSONObject()
                .fluentPut("lat", Double.parseDouble(WUXI_LAT))
                .fluentPut("lng", Double.parseDouble(WUXI_LNG))
                .fluentPut("silk_id", 0)
                .fluentPut("app_id", 20));
        log("==== SilkwormLbsService.Geocoder / 无锡坐标 + x-City=321200 ====");
        log("req: " + wuxiBody);
        String res = callPost(postWithRes, wuxiBody, 321200, server, "SilkwormLbsService.Geocoder");
        log("res: " + (res == null ? "null" : res.substring(0, Math.min(res.length(), 3000))));
        out.close();
    }
}
