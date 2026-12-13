package io.github.xiaocan.http;

import cn.hutool.http.HttpUtil;
import com.alibaba.fastjson2.JSONObject;
import io.github.xiaocan.config.BusinessException;
import lombok.extern.slf4j.Slf4j;

import java.util.HashMap;
import java.util.Map;

@Slf4j
public class MessageHttp {

    public static void sendMessage(String spt, String content, String summary) {
        sendMessage(spt, content, summary, null);
    }

    public static void sendMessage(String spt, String content, String summary, String url) {
        Map<String, Object> bodyMap = new HashMap<>();
        bodyMap.put("content", content);
        bodyMap.put("summary", summary);
        bodyMap.put("contentType", 2);
        bodyMap.put("spt", spt);
        if (url != null && !url.trim().isEmpty()) {
            bodyMap.put("url", url.trim());
        }
        try {
            // 必须显式设超时：hutool 默认无超时，WxPusher 一旦挂起连接会把
            // MessageService 仅有的 2 个 flush 线程占死，之后所有通知静默滞留。
            String resBody = HttpUtil.post("https://wxpusher.zjiecode.com/api/send/message/simple-push",
                    JSONObject.toJSONString(bodyMap), 10_000);
            JSONObject jsonObject = JSONObject.parseObject(resBody);
            if (jsonObject == null) {
                log.error("发送消息失败，WxPusher 返回空响应");
                throw new BusinessException("微信推送接口返回异常");
            }
            Integer code = jsonObject.getInteger("code");
            if (code == null || code != 1000) {
                String errorMsg = jsonObject.getString("msg");
                log.error("发送消息失败: {}", resBody);
                throw new BusinessException("微信推送失败: " + (errorMsg != null ? errorMsg : "WxPusher 错误码 " + code));
            }
        } catch (BusinessException e) {
            throw e;
        } catch (Exception e){
            log.error("发送消息异常: {}", e.getMessage(), e);
            throw new BusinessException("微信推送连接失败: " + e.getMessage());
        }
    }
}
