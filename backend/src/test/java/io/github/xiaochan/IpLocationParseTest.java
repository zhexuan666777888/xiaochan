package io.github.xiaochan;

import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.vo.AddressVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * IpLocation 响应解析单测。样例结构来自 2026-10-02 LbsIpLocateProbeTest 实测：
 * 223.5.5.5（阿里DNS，杭州）完整样例 + 特殊网段 city 为空串的降级样例。
 */
class IpLocationParseTest {

    /** 223.5.5.5 的实测响应（注意 adcode 是数字，与 Geocoder 的字符串不同） */
    private static final String HANGZHOU_BODY = """
            {"status":{"code":0},"result":"{\\"ip\\":\\"223.5.5.5\\",\\"ad_info\\":{\\"nation\\":\\"中国\\",\\"province\\":\\"浙江省\\",\\"city\\":\\"杭州市\\",\\"district\\":\\"\\",\\"adcode\\":330100},\\"location\\":{\\"lat\\":30.27415,\\"lng\\":120.15515}}"}""";

    @Test
    void parseHangzhouSample() {
        AddressVO vo = XiaochanHttp.parseIpLocationBody(HANGZHOU_BODY);
        assertNotNull(vo);
        assertEquals("IP定位·杭州市", vo.getTitle());
        assertEquals("浙江省杭州市", vo.getAddress());
        assertEquals("30.27415", vo.getLatitude());
        assertEquals("120.15515", vo.getLongitude());
        assertEquals(330100, vo.getCityCode());
        assertEquals("浙江省", vo.getProvince());
        assertEquals("杭州市", vo.getCity());
    }

    @Test
    void emptyCityFallsBackToProvince() {
        // 114DNS 等特殊网段：city 为空串、district 为空串，应退省级命名
        String body = HANGZHOU_BODY
                .replace("223.5.5.5", "114.114.114.114")
                .replace("330100", "360000")
                .replace("浙江省", "江西省")
                .replace("杭州市", "")
                .replace("30.27415", "28.67417")
                .replace("120.15515", "115.91004");
        AddressVO vo = XiaochanHttp.parseIpLocationBody(body);
        assertNotNull(vo);
        assertEquals("IP定位·江西省", vo.getTitle());
        assertEquals(360000, vo.getCityCode());
    }

    @Test
    void stringAdcodeAlsoAccepted() {
        // 与 Geocoder 口径互换的兼容性：adcode 为字符串也要能解析
        String body = HANGZHOU_BODY.replace("\\\"adcode\\\":330100", "\\\"adcode\\\":\\\"330100\\\"");
        AddressVO vo = XiaochanHttp.parseIpLocationBody(body);
        assertNotNull(vo);
        assertEquals(330100, vo.getCityCode());
    }

    @Test
    void nullOrGarbageReturnsNull() {
        assertNull(XiaochanHttp.parseIpLocationBody(null));
        assertNull(XiaochanHttp.parseIpLocationBody(""));
        assertNull(XiaochanHttp.parseIpLocationBody("not json"));
        assertNull(XiaochanHttp.parseIpLocationBody("{\"status\":{\"code\":112,\"msg\":\"IP无效\"}}"));
        assertNull(XiaochanHttp.parseIpLocationBody("{\"status\":{\"code\":0},\"result\":\"{}\"}"));
    }
}
