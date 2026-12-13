package io.github.xiaocan.model.vo;

import lombok.Data;

/**
 * 推送通道自检结果。
 * <p>
 * 让用户能主动确认"微信到底收不收得到"，而不是只能等监控碰巧命中活动。
 */
@Data
public class PushTestResultVO {

    /**
     * 自检是否通过（消息是否成功提交给 WxPusher）
     */
    private Boolean success;

    /**
     * 给用户看的一句话结论（成功或失败原因）
     */
    private String message;

    /**
     * 掩码后的令牌，用于确认"发给了哪一个令牌"
     */
    private String maskedSpt;

    /**
     * 本次推送耗时（毫秒）
     */
    private Long costMs;
}
