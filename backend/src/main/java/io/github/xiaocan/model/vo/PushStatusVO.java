package io.github.xiaocan.model.vo;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 微信推送绑定与最近一次发送状态。
 * <p>
 * 用于解决"监控管理有数据、通知历史也有数据，但微信收不到"这类无从排查的问题：
 * 界面可以直接展示"是否已绑定 SPT_ 令牌"以及"最近一次推送失败的原因"。
 */
@Data
public class PushStatusVO {

    /**
     * 当前用户是否已绑定可用于极简推送的 SPT_ 令牌
     */
    private Boolean bound;

    /**
     * 掩码后的令牌（仅用于确认"绑的是哪一个"，不回显完整令牌）
     */
    private String maskedSpt;

    /**
     * 提示文案：未绑定时给出明确的操作指引
     */
    private String hint;

    /**
     * 最近一次推送是否成功。null 表示没有记录或老记录无法追溯
     */
    private Boolean lastSuccess;

    /**
     * 最近一次推送失败原因（成功或无记录时为 null）
     */
    private String lastErrorMsg;

    /**
     * 最近一次推送时间
     */
    private LocalDateTime lastTime;
}
