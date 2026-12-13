package io.github.xiaochan;

import java.io.FileOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

/**
 * 只读探针：验证上游 SilkwormLbs 网关是否有 IP 定位方法（腾讯 LBS ws/location/v1/ip 的封装）。
 * 若存在，HTTP 站点浏览器定位被拒时可走服务端 IP 定位兜底（返回 adcode，与 Geocoder 同口径）。
 * 不写库、不改业务逻辑，仅打印证据。
 */
@Disabled("直连上游、消耗配额，仅在需要重新确认上游接口语义时手动运行")
class LbsIpLocateProbeTest {

    /** 阿里 DNS 223.5.5.5（杭州）与 114DNS 114.114.114.114（南京），adcode 应随 IP 变化 */
    private static final String IP_ALI = "223.5.5.5";
    private static final String IP_114 = "114.114.114.114";

    private static PrintStream out;

    private static void log(String s) {
        out.println(s);
        out.flush();
    }

    @Test
    void probeIpLocate() throws Exception {
        out = new PrintStream(new FileOutputStream("E:/小蚕惠生活/logs/_lbs_ip_probe.txt"),
                true, StandardCharsets.UTF_8);
        Class<?> http = Class.forName("io.github.xiaocan.http.XiaochanHttp");
        Method postWithRes = http.getDeclaredMethod("postWithRes",
                String.class, String.class, Integer.class, String.class, String.class);
        postWithRes.setAccessible(true);

        String server = "SilkwormLbs";
        String[] methodNames = {
                "SilkwormLbsService.Ip",
                "SilkwormLbsService.IpLocation",
                "SilkwormLbsService.Location",
        };
        String[] bodies = {
                "{\"ip\":\"" + IP_ALI + "\",\"silk_id\":0,\"app_id\":20}",
                "{\"ip\":\"" + IP_114 + "\",\"silk_id\":0,\"app_id\":20}",
        };

        for (String methodName : methodNames) {
            for (String body : bodies) {
                log("==== " + methodName + " / " + body + " ====");
                try {
                    Object res = postWithRes.invoke(null, "https://gw.xiaocantech.com/rpc",
                            body, 321200, server, methodName);
                    log("res: " + (res == null ? "null"
                            : res.toString().substring(0, Math.min(res.toString().length(), 1500))));
                } catch (Exception e) {
                    log("!! " + e.getCause());
                }
                log("");
            }
        }
        out.close();
    }
}
