package io.github.xiaocan.service;

import com.baomidou.mybatisplus.extension.service.IService;
import io.github.xiaocan.model.entity.MessageBatchRecordEntity;
import io.github.xiaocan.model.vo.StorePushedHistoryVO;

import java.time.LocalDateTime;
import java.util.List;

public interface MessageBatchRecordService extends IService<MessageBatchRecordEntity> {

    /**
     * 记录消息批次（<b>入队时</b>即调用，用于生成可回看的历史记录与直达链接）
     *
     * @param userId   用户ID
     * @param batchIds 批次ID（多个以逗号分割，已去重）
     * @param spt      本次推送使用的 SPT 令牌
     * @return 插入记录的ID
     */
    Long recordBatch(Integer userId, String batchIds, String spt);

    /**
     * 更新批次关联的门店推送批次ID（同一合并窗口内会不断有新的批次并入）
     *
     * @param id       批次记录ID
     * @param batchIds 最新的批次ID串
     */
    void updateBatchIds(Long id, String batchIds);

    /**
     * 回填本次微信推送的结果。
     * <p>
     * 旧实现里"通知历史有数据"并不代表推送成功——推送失败只打了日志，
     * 记录本身依然存在，于是用户看到的就是"有通知记录但微信没收到"。
     *
     * @param id       批次记录ID
     * @param success  是否推送成功
     * @param errorMsg 失败原因（成功传 null）
     */
    void markSendResult(Long id, boolean success, String errorMsg);

    /**
     * 查询当前用户最近一次推送的成功/失败情况，供界面提示使用。
     *
     * @return 最近一次记录；没有记录时返回 null
     */
    MessageBatchRecordEntity getLastRecordForCurrentUser();

    /**
     * 查询"待发送"（success 为 null）的批次记录。
     * <p>
     * 用于服务重启后补发：消息缓冲区在内存里，进程退出时未到 60s 合并窗口的通知
     * 会连同记录一起消失（旧实现连记录都不建），表现为"通知莫名其妙少了"。
     *
     * @param since 只查这个时间之后创建的记录，避免把很久以前的陈旧通知重新发一遍
     */
    List<MessageBatchRecordEntity> findPendingRecords(LocalDateTime since);

    /**
     * 根据消息批次记录ID查询关联的门店推送历史
     * @param id 消息批次记录ID
     * @return 门店推送历史列表
     */
    List<StorePushedHistoryVO> getPushedHistoryByRecordId(Long id);
}
