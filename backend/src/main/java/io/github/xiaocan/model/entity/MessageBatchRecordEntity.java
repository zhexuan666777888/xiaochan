package io.github.xiaocan.model.entity;

import com.baomidou.mybatisplus.annotation.IdType;
import com.baomidou.mybatisplus.annotation.TableId;
import com.baomidou.mybatisplus.annotation.TableName;
import lombok.Data;

import java.time.LocalDateTime;

/**
 * 消息批次记录
 * 记录每次发送消息时关联的推送批次ID
 */
@Data
@TableName("message_batch_record")
public class MessageBatchRecordEntity {

    @TableId(type = IdType.AUTO)
    private Long id;

    /**
     * 用户ID
     */
    private Integer userId;

    /**
     * 批次ID（多个以逗号分割，已去重）
     */
    private String batchIds;

    /**
     * 本次推送使用的 SPT 令牌（便于排查"发给了谁"）
     */
    private String spt;

    /**
     * 微信推送是否成功。
     * null 表示无法追溯（历史老记录），不要当成成功。
     */
    private Boolean success;

    /**
     * 推送失败原因（成功时为 null）
     */
    private String errorMsg;

    /**
     * 创建时间
     */
    private LocalDateTime createTime;
}
