package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.mapper.MessageBatchRecordMapper;
import io.github.xiaocan.model.entity.MessageBatchRecordEntity;
import io.github.xiaocan.model.entity.StorePushedHistoryEntity;
import io.github.xiaocan.model.vo.StorePushedHistoryVO;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.StorePushedHistoryService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.FavoriteStoreService;
import io.github.xiaocan.utils.PageConvertUtil;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@Slf4j
@Service
public class MessageBatchRecordServiceImpl extends ServiceImpl<MessageBatchRecordMapper, MessageBatchRecordEntity> implements MessageBatchRecordService {

    @Resource
    private UserService userService;
    @Resource
    private StorePushedHistoryService storePushedHistoryService;
    @Resource
    private FavoriteStoreService favoriteStoreService;

    @Override
    public Long recordBatch(Integer userId, String batchIds, String spt) {
        MessageBatchRecordEntity entity = new MessageBatchRecordEntity();
        entity.setUserId(userId);
        entity.setBatchIds(batchIds);
        entity.setSpt(spt);
        // 结果待定：发送完成后由 markSendResult 回填，避免"没发出去也算成功"
        entity.setSuccess(null);
        entity.setCreateTime(LocalDateTime.now());
        save(entity);
        return entity.getId();
    }

    @Override
    public void updateBatchIds(Long id, String batchIds) {
        if (id == null) {
            return;
        }
        try {
            MessageBatchRecordEntity entity = new MessageBatchRecordEntity();
            entity.setId(id);
            entity.setBatchIds(batchIds == null ? "" : batchIds);
            updateById(entity);
        } catch (Exception e) {
            log.error("更新批次ID失败 id:{}, batchIds:{}", id, batchIds, e);
        }
    }

    @Override
    public void markSendResult(Long id, boolean success, String errorMsg) {
        if (id == null) {
            return;
        }
        try {
            MessageBatchRecordEntity entity = new MessageBatchRecordEntity();
            entity.setId(id);
            entity.setSuccess(success);
            // 失败原因按列宽截断，避免超长入库异常盖掉真正的失败信息
            entity.setErrorMsg(errorMsg == null ? null : errorMsg.substring(0, Math.min(errorMsg.length(), 500)));
            updateById(entity);
        } catch (Exception e) {
            log.error("回填推送结果失败 id:{}, success:{}, errorMsg:{}", id, success, errorMsg, e);
        }
    }

    @Override
    public MessageBatchRecordEntity getLastRecordForCurrentUser() {
        Integer userId = userService.getByCurrentRequest().getId();
        if (userId == null) {
            return null;
        }
        return lambdaQuery()
                .eq(MessageBatchRecordEntity::getUserId, userId)
                .orderByDesc(MessageBatchRecordEntity::getId)
                .last("limit 1")
                .oneOpt()
                .orElse(null);
    }

    @Override
    public List<MessageBatchRecordEntity> findPendingRecords(java.time.LocalDateTime since) {
        return lambdaQuery()
                .isNull(MessageBatchRecordEntity::getSuccess)
                .ge(since != null, MessageBatchRecordEntity::getCreateTime, since)
                .orderByAsc(MessageBatchRecordEntity::getId)
                .list();
    }

    @Override
    public List<StorePushedHistoryVO> getPushedHistoryByRecordId(Long id) {
        // 1. 查询消息批次记录
        MessageBatchRecordEntity record = getById(id);
        if (record == null) {
            throw new BusinessException("消息批次记录不存在");
        }

        // 2. 校验是否是当前用户
        Integer currentUserId = userService.getByCurrentRequest().getId();
        if (!record.getUserId().equals(currentUserId)) {
            throw new BusinessException("无权访问该记录");
        }

        // 3. 解析batchIds
        String batchIds = record.getBatchIds();
        if (batchIds == null || batchIds.isBlank()) {
            return Collections.emptyList();
        }
        List<String> batchIdList = Arrays.asList(batchIds.split(","));

        // 4. 根据batchIds查询门店推送历史
        List<StorePushedHistoryEntity> entities = storePushedHistoryService.lambdaQuery()
                .in(StorePushedHistoryEntity::getBatchId, batchIdList)
                .orderByDesc(StorePushedHistoryEntity::getId)
                .list();

        // 5. 转换为VO
        List<StorePushedHistoryVO> voList = PageConvertUtil.convertList(entities, StorePushedHistoryVO.class);
        // 6. 填充收藏ID
        favoriteStoreService.fillFavoriteIdsForPushedHistory(voList, currentUserId);
        return voList;
    }
}
