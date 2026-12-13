package io.github.xiaocan.http;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpUtil;
import com.alibaba.fastjson2.JSONObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class XiaochanRequestContractTest {
    @AfterEach
    void clearBackoff() {
        ((Map<?, ?>) ReflectionTestUtils.getField(XiaochanHttp.class, "WAF_STATES")).clear();
    }

    // Contract observed in the installed official mini program 812 (3.21.6.81),
    // then verified against a successful read-only upstream response on 2026-10-30.
    @Test
    void listRequestCarriesTheCurrentAnonymousMiniProgramIdentity() {
        HttpRequest request = mock(HttpRequest.class, RETURNS_SELF);
        HttpResponse response = mock(HttpResponse.class);
        AtomicReference<Map<String, String>> headers = new AtomicReference<>();
        when(request.headerMap(anyMap(), anyBoolean())).thenAnswer(invocation -> {
            headers.set(Map.copyOf(invocation.getArgument(0)));
            return request;
        });
        when(request.timeout(anyInt())).thenReturn(request);
        when(request.body(anyString())).thenReturn(request);
        when(request.execute()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.isOk()).thenReturn(true);
        when(response.body()).thenReturn("{\"status\":{\"code\":0},\"promotion_list\":[]}");
        try (var http = mockStatic(HttpUtil.class)) {
            http.when(() -> HttpUtil.createPost(anyString())).thenReturn(request);
            assertTrue(XiaochanHttp.getList(321200, "119.940028", "32.478346", 0).isEmpty());
            Map<String, String> sent = headers.get();
            assertEquals("wx52ae177248081591", sent.get("appid"));
            assertEquals("20", sent.get("X-App-Sr"));
            assertEquals("0", sent.get("x-Teemo"));
            assertEquals("0", sent.get("x-Vayne"));
            assertEquals("3.21.6.81", sent.get("version"));
            assertEquals(sent.get("version"), sent.get("X-Version"));
            assertEquals("https://servicewechat.com/wx52ae177248081591/812/page-frame.html", sent.get("Referer"));
        }
    }

    @Test
    void anonymousBountyQueryDoesNotUseAHardcodedUsersSilkId() {
        HttpRequest request = mock(HttpRequest.class, RETURNS_SELF);
        HttpResponse response = mock(HttpResponse.class);
        AtomicReference<String> body = new AtomicReference<>();
        when(request.headerMap(anyMap(), anyBoolean())).thenReturn(request);
        when(request.timeout(anyInt())).thenReturn(request);
        when(request.body(anyString())).thenAnswer(invocation -> {
            body.set(invocation.getArgument(0)); return request;
        });
        when(request.execute()).thenReturn(response);
        when(response.getStatus()).thenReturn(200);
        when(response.isOk()).thenReturn(true);
        when(response.body()).thenReturn("{\"status\":{\"code\":0},\"list\":[]}");
        try (var http = mockStatic(HttpUtil.class)) {
            http.when(() -> HttpUtil.createPost(anyString())).thenReturn(request);
            XiaochanHttp.getMeituanList("119.940028", "32.478346", null, 321200);
            assertEquals(0, JSONObject.parseObject(body.get()).getIntValue("silk_id"));
        }
    }
}
