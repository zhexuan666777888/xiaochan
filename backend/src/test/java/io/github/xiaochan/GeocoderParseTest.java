package io.github.xiaochan;

import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.vo.AddressVO;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Geocoder 响应解析单测。样例结构来自 2026-10-02 LbsGeocoderProbeTest 实测
 * （泰州默认坐标与无锡惠山坐标各一份，result 为二次序列化 JSON 字符串）。
 */
class GeocoderParseTest {

    /** 泰州默认坐标 32.478346,119.940028 的实测响应（结构忠实于探针落盘） */
    private static final String TAIZHOU_BODY = """
            {"status":{"code":0},"result":"{\\"location\\":{\\"lat\\":32.478346,\\"lng\\":119.940028},\\"address_component\\":{\\"nation\\":\\"中国\\",\\"province\\":\\"江苏省\\",\\"city\\":\\"泰州市\\",\\"district\\":\\"海陵区\\",\\"street\\":\\"仙林路\\",\\"street_number\\":\\"\\"},\\"ad_info\\":{\\"nation_code\\":\\"156\\",\\"adcode\\":\\"321202\\",\\"phone_area_code\\":\\"0523\\",\\"city_code\\":\\"156321200\\",\\"nation\\":\\"中国\\",\\"province\\":\\"江苏省\\",\\"city\\":\\"泰州市\\",\\"district\\":\\"海陵区\\"},\\"formatted_addresses\\":{\\"recommend\\":\\"南京师范大学(泰州学院)\\",\\"rough\\":\\"南京师范大学(泰州学院)\\",\\"standard_address\\":\\"江苏省泰州市海陵区济川东路96号\\"},\\"address\\":\\"江苏省泰州市海陵区仙林路\\"}"}""";

    @Test
    void parseTaizhouSample() {
        AddressVO vo = XiaochanHttp.parseGeocoderBody(TAIZHOU_BODY);
        assertNotNull(vo);
        assertEquals("南京师范大学(泰州学院)", vo.getTitle());
        assertEquals("江苏省泰州市海陵区济川东路96号", vo.getAddress());
        assertEquals("32.478346", vo.getLatitude());
        assertEquals("119.940028", vo.getLongitude());
        assertEquals(321202, vo.getCityCode());
        assertEquals("江苏省", vo.getProvince());
        assertEquals("泰州市", vo.getCity());
        assertEquals("海陵区", vo.getDistrict());
    }

    @Test
    void adcodeFollowsCoordinates() {
        // 无锡惠山坐标：adcode 必须是 320206（惠山区）而不是随 x-City 头的泰州
        String body = TAIZHOU_BODY
                .replace("32.478346", "31.66395")
                .replace("119.940028", "120.310853")
                .replace("321202", "320206")
                .replace("泰州市", "无锡市")
                .replace("海陵区", "惠山区")
                .replace("0523", "0510")
                .replace("156321200", "156320200")
                .replace("南京师范大学(泰州学院)", "惠山新城")
                .replace("仙林路", "惠暨大道")
                .replace("济川东路96号", "惠暨大道90号");
        AddressVO vo = XiaochanHttp.parseGeocoderBody(body);
        assertNotNull(vo);
        assertEquals(320206, vo.getCityCode());
        assertEquals("无锡市", vo.getCity());
        assertEquals("惠山区", vo.getDistrict());
    }

    @Test
    void nullOrGarbageReturnsNull() {
        assertNull(XiaochanHttp.parseGeocoderBody(null));
        assertNull(XiaochanHttp.parseGeocoderBody(""));
        assertNull(XiaochanHttp.parseGeocoderBody("not json"));
        assertNull(XiaochanHttp.parseGeocoderBody("{\"status\":{\"code\":2,\"msg\":\"参数错误\"}}"));
        // result 缺 location
        assertNull(XiaochanHttp.parseGeocoderBody("{\"status\":{\"code\":0},\"result\":\"{}\"}"));
    }

    @Test
    void missingFormattedAddressesFallsBack() {
        // 无 formatted_addresses / ad_info：title、address 退顶层 address，cityCode 为 null
        //（前端对 null cityCode 有 defaultCityCode 兜底）
        String body = "{\"status\":{\"code\":0},\"result\":\"{\\\"location\\\":{\\\"lat\\\":32.47,\\\"lng\\\":119.94},"
                + "\\\"address_component\\\":{\\\"province\\\":\\\"江苏省\\\",\\\"city\\\":\\\"泰州市\\\",\\\"district\\\":\\\"海陵区\\\"},"
                + "\\\"address\\\":\\\"江苏省泰州市海陵区仙林路\\\"}\"}";
        AddressVO vo = XiaochanHttp.parseGeocoderBody(body);
        assertNotNull(vo);
        assertEquals("江苏省泰州市海陵区仙林路", vo.getTitle());
        assertEquals("江苏省泰州市海陵区仙林路", vo.getAddress());
        assertNull(vo.getCityCode());
    }
}
