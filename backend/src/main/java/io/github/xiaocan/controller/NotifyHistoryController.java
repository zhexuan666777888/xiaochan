package io.github.xiaocan.controller;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.dto.NotifyHistoryQueryDTO;
import io.github.xiaocan.model.vo.StorePushedHistoryVO;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.StorePushedHistoryService;
import jakarta.annotation.Resource;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/**
 * 通知历史记录接口
 */
@RestController
@RequestMapping(value = "/api/notify-history")
public class NotifyHistoryController {

    @Resource
    private StorePushedHistoryService notifyHistoryService;
    @Resource
    private MessageBatchRecordService messageBatchRecordService;
    @Resource
    private io.github.xiaocan.service.UserService userService;
    @Resource
    private io.github.xiaocan.service.SptService sptService;


    /**
     * 分页查询通知历史记录（当前用户）
     */
    @PostMapping("/page")
    public BaseResult<Page<StorePushedHistoryVO>> page(@RequestBody NotifyHistoryQueryDTO dto) {
        return BaseResult.ok(notifyHistoryService.pageByUser(dto));
    }

    /**
     * 根据消息批次记录ID查询关联的门店推送历史
     * @param msgId 消息记录ID
     * @return 门店推送历史列表
     */
    @GetMapping("/pushed-history")
    public BaseResult<List<StorePushedHistoryVO>> getPushedHistoryByRecordId(@RequestParam Long msgId) {
        return BaseResult.ok(messageBatchRecordService.getPushedHistoryByRecordId(msgId));
    }

    /**
     * 查询当前用户的微信推送绑定状态与最近一次推送结果。
     * <p>
     * 「监控有数据、通知历史也有数据，但微信收不到」的根因通常是没绑定 SPT_ 令牌
     * （spt 一直是占位值 local_spt），此前这个状态在界面上完全不可见。
     */
    @GetMapping("/push-status")
    public BaseResult<io.github.xiaocan.model.vo.PushStatusVO> pushStatus() {
        io.github.xiaocan.model.entity.UserEntity user = userService.getByCurrentRequest();
        String spt = user == null ? null : user.getSpt();

        io.github.xiaocan.model.vo.PushStatusVO vo = new io.github.xiaocan.model.vo.PushStatusVO();
        boolean bound = io.github.xiaocan.service.SptService.isBound(spt);
        vo.setBound(bound);
        vo.setMaskedSpt(maskSpt(spt));
        vo.setHint(bound ? "微信推送已绑定" : "未绑定微信推送：请在页面右上角用微信扫码获取以 SPT_ 开头的令牌并完成绑定，"
                + "否则监控照常运行但通知无法送达微信（UID_ 开头的用户ID不能用于极简推送）。");

        io.github.xiaocan.model.entity.MessageBatchRecordEntity last =
                messageBatchRecordService.getLastRecordForCurrentUser();
        if (last != null) {
            vo.setLastSuccess(last.getSuccess());
            vo.setLastErrorMsg(last.getErrorMsg());
            vo.setLastTime(last.getCreateTime());
        }
        return BaseResult.ok(vo);
    }

    /** 令牌打码，仅保留头尾便于核对身份 */
    private static String maskSpt(String spt) {
        if (spt == null || spt.isEmpty()) {
            return null;
        }
        if (spt.length() <= 10) {
            return spt.substring(0, Math.min(4, spt.length())) + "****";
        }
        return spt.substring(0, 6) + "****" + spt.substring(spt.length() - 4);
    }

    /**
     * 推送通道自检：立刻发一条测试消息到当前用户绑定的微信推送令牌。
     * <p>
     * 用来解决"到底是没机会还是通道坏了"这个无法自证的问题：
     * 监控只在命中活动时才推，命中不了就一直静默，用户没法确认通道是否正常。
     * 调用后会把结果一并回填到批次记录，因此「推送状态」里的最近一次结果也会随之更新。
     */
    @PostMapping("/test-push")
    public BaseResult<io.github.xiaocan.model.vo.PushTestResultVO> testPush() {
        io.github.xiaocan.model.entity.UserEntity user = userService.getByCurrentRequest();
        String spt = user == null ? null : user.getSpt();

        io.github.xiaocan.model.vo.PushTestResultVO result = new io.github.xiaocan.model.vo.PushTestResultVO();
        result.setMaskedSpt(maskSpt(spt));

        if (!io.github.xiaocan.service.SptService.isBound(spt)) {
            String reason = "尚未绑定可用的微信推送令牌（当前 spt=" + spt + "）。请用微信扫码获取以 SPT_ 开头的令牌后绑定；"
                    + "UID_ 开头的用户ID不能用于极简推送。";
            result.setSuccess(false);
            result.setMessage(reason);
            result.setCostMs(0L);
            Long id = messageBatchRecordService.recordBatch(user == null ? null : user.getId(), "", spt);
            messageBatchRecordService.markSendResult(id, false, reason);
            return BaseResult.ok(result);
        }

        Long recordId = messageBatchRecordService.recordBatch(user.getId(), "", spt);
        try {
            long cost = sptService.sendTestMessage(spt);
            messageBatchRecordService.markSendResult(recordId, true, null);
            result.setSuccess(true);
            result.setCostMs(cost);
            result.setMessage("自检通过，测试消息已发给 WxPusher。请查看微信是否收到（通常几秒内到达）。");
        } catch (Exception e) {
            String err = e.getMessage();
            messageBatchRecordService.markSendResult(recordId, false, err);
            result.setSuccess(false);
            result.setCostMs(null);
            result.setMessage("自检失败：" + err);
        }
        return BaseResult.ok(result);
    }

}
