package io.github.xiaochan;

import com.alibaba.fastjson2.JSONObject;
import io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter;
import io.github.xiaocan.http.XiaoxiaoHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import org.junit.jupiter.api.Test;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

public class XiaoxiaoAdapterTest {

    @Test
    public void testAesDecryption() throws Exception {
        // 构建一段测试明文
        String originalJson = "{\"code\":200,\"msg\":\"success\",\"list\":[{\"name\":\"测试店铺\",\"id\":\"12345\"}]}";
        
        // 模拟 2048 字符的 b 密钥流，前 32 为 key，32~48 为 iv
        String keyStr32 = "12345678901234567890123456789012";
        String ivStr16  = "abcdefghijklmnop";
        String b = keyStr32 + ivStr16 + "extra_salt_random_stream_filler".repeat(50);

        // 使用标准 AES-256-CBC 加密
        SecretKeySpec keySpec = new SecretKeySpec(keyStr32.getBytes(StandardCharsets.UTF_8), "AES");
        IvParameterSpec ivSpec = new IvParameterSpec(ivStr16.getBytes(StandardCharsets.UTF_8));
        Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, ivSpec);
        byte[] encBytes = cipher.doFinal(originalJson.getBytes(StandardCharsets.UTF_8));
        String a = Base64.getEncoder().encodeToString(encBytes);

        // 使用 XiaoxiaoHttp.decrypt 解密
        String decrypted = XiaoxiaoHttp.decrypt(a, b);
        assertEquals(originalJson, decrypted, "解密内容必须与原 JSON 一致");
    }

    @Test
    @org.junit.jupiter.api.Tag("live")
    public void testLiveGetPosition() {
        JSONObject pos = XiaoxiaoHttp.getPosition("31.57", "120.30");
        assertNotNull(pos, "定位接口应当返回有效数据");
        System.out.println("晓晓定位返回: " + pos);
        assertEquals(8, pos.getInteger("agentId"), "无锡 agentId 应当为 8");
    }

    @Test
    @org.junit.jupiter.api.Tag("live")
    public void testLiveTaskListAndDecryption() {
        // 实测在线调取列表并解密
        XiaoxiaoHttp.XiaoxiaoPageVO pageVO = XiaoxiaoHttp.getTaskList(
                null, "31.57", "120.30", 1, 10, null, null, null, "320206");
        
        assertNotNull(pageVO, "解密后的分页对象不应为空");
        assertNotNull(pageVO.getStoreInfos(), "店铺列表不应为空");
        System.out.println("解密获取门店条数: " + pageVO.getStoreInfos().size());
        assertTrue(pageVO.getStoreInfos().size() > 0, "在线列表应该返回门店");

        for (StoreInfo store : pageVO.getStoreInfos()) {
            assertNotNull(store.getName(), "店名不应为空");
            assertNotNull(store.getStoreTypeEnum(), "门店类型不应为空");
            // 上游活动分两类：cashback_type=1 比例返（XX_MTSJ），cashback_type=0 满减（XX_MANJIAN）
            assertTrue(store.getStoreTypeEnum() == StoreTypeEnum.XX_MTSJ
                            || store.getStoreTypeEnum() == StoreTypeEnum.XX_MANJIAN,
                    "类型必须为 XX_MTSJ 或 XX_MANJIAN，实际: " + store.getStoreTypeEnum());
            if (store.getRebateRatio() != null) {
                assertTrue(store.getRebateRatio().compareTo(BigDecimal.ZERO) > 0, "比例必须大于 0");
                System.out.printf("比例返门店: %s | 比例: %s%% | 最高: %s元 | 距离: %s | 要求: %s%n",
                        store.getName(),
                        store.getRebateRatio().multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString(),
                        store.getRebateMax(),
                        store.getDistanceStr(),
                        store.getRebateConditionStr());
            } else if (store.getStoreTypeEnum() == StoreTypeEnum.XX_MANJIAN) {
                assertNotNull(store.getPrice(), "满减活动门槛价不应为空");
                assertNotNull(store.getRebatePrice(), "满减活动返现不应为空");
                System.out.printf("满减门店: %s | 满: %s元减: %s元 | 距离: %s%n",
                        store.getName(), store.getPrice(), store.getRebatePrice(), store.getDistanceStr());
            }
        }
    }
}
