package io.github.xiaocan.tasks;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.TaskExecHistoryEntity;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.StorePushedHistoryEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.service.*;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * @author wangxiaodong
 * @date 2026/4/17
 */
@Slf4j
@Component
public class BaseTask {

    @Resource
    private MonitoryConfigService monitoryConfigService;
    @Resource
    private TaskExecHistoryService taskExecHistoryService;
    @Resource
    private LocationService locationService;
    @Resource
    private StorePushedHistoryService storePushedHistoryService;
    @Resource
    protected MessageService messageService;
    @Resource
    private io.github.xiaocan.service.IgnoreStoreService ignoreStoreService;


    void runSingle(MonitorConfigEntity notifyConfig) {
        runSingle(notifyConfig, false);
    }

    void runSingle(MonitorConfigEntity notifyConfig, boolean ignoreTimeWindow) {
        TaskExecHistoryEntity execHistory = new TaskExecHistoryEntity();
        execHistory.setUserId(notifyConfig.getUserId());
        execHistory.setNotifyType(notifyConfig.getType());
        execHistory.setNotifyConfigId(notifyConfig.getId());
        execHistory.setStartTime(LocalDateTime.now());
        execHistory.setSuccess(true);
        // 行政区上下文是否已入栈：只有入栈过才在 finally 出栈，避免误弹别人的上下文
        boolean districtsPushed = false;
        log.info("开始执行type is {}, config id is {}", notifyConfig.getType().getDescription(), notifyConfig.getId());

        // 由 cron 动态调度器触发时（ignoreTimeWindow=true），完全按 cron 执行，跳过时间窗与间隔判断
        if (!ignoreTimeWindow) {
            // 已配置自定义 cron 的配置由 MonitorCronScheduler 接管，心跳里跳过，避免重复执行
            if (StringUtils.hasText(notifyConfig.getCron())) {
                return;
            }
            // 未配置 cron 时必须填全时间窗字段
            if (notifyConfig.getStartHour() == null || notifyConfig.getEndHour() == null || !StringUtils.hasText(notifyConfig.getWeeks())) {
                log.info("configId: {} 未配置 cron 且时间字段不完整，跳过执行", notifyConfig.getId());
                return;
            }
            int currentHour = LocalDateTime.now().getHour();
            if (currentHour < notifyConfig.getStartHour() || currentHour >= notifyConfig.getEndHour()) {
                log.info("当前时间{}不在运行时间范围{}-{}内，跳过执行 config id is {}", currentHour, notifyConfig.getStartHour(), notifyConfig.getEndHour(), notifyConfig.getId());
                return;
            }
            // 判断星期
            int currentDayOfWeek = LocalDateTime.now().getDayOfWeek().getValue();
            Set<Integer> weekSet = Arrays.stream(notifyConfig.getWeeks().split(","))
                    .map(String::trim)
                    .filter(s -> !s.isEmpty())
                    .map(Integer::parseInt)
                    .collect(Collectors.toSet());
            if (!weekSet.contains(currentDayOfWeek)) {
                log.info("当前星期{}不在运行星期{}内，跳过执行 config id is {}", currentDayOfWeek, notifyConfig.getWeeks(), notifyConfig.getId());
                return;
            }
            // 判断执行间隔：距上次成功执行不足 intervalMinutes 分钟则跳过
            if (!isIntervalDue(notifyConfig)) {
                return;
            }
        }

        try {
            //获取地址
            Optional<LocationEntity> optionalLocation = locationService.getOptById(notifyConfig.getLocationId());
            if (optionalLocation.isEmpty()) {
                log.error("位置信息不存在 {} {}", notifyConfig.getId(), notifyConfig.getLocationId());
                monitoryConfigService.updateConfig(notifyConfig.getId(), MonitorConfigStatusEnums.DISABLE, "位置信息不存在");
                execHistory.setSuccess(false);
                execHistory.setRemark("执行失败：位置信息不存在");
                return;
            }
            LocationEntity location = optionalLocation.get();
            if (notifyConfig.getUserId() == null || !notifyConfig.getUserId().equals(location.getUserId())) {
                log.error("监控与位置属主不一致，停用配置 {} 位置 {}", notifyConfig.getId(), location.getId());
                monitoryConfigService.updateConfig(notifyConfig.getId(), MonitorConfigStatusEnums.DISABLE, "无权使用该位置");
                execHistory.setSuccess(false);
                execHistory.setRemark("执行失败：无权使用该位置");
                return;
            }
            // 绑定该监控配置所指定的本地行政区上下文，确保异地分店不误判、同城分店能对齐。
            // 用 push/pop 配对：本方法下游（如 StackRebateTask）会再嵌套绑定一次，
            // 旧实现单值 ThreadLocal + 无条件 clear 会让外层上下文被内层清掉，
            // 后续 filterStoreInfos 全部跑在硬编码的默认行政区里。
            io.github.xiaocan.util.StoreNameMatcher.LocalDistricts locCtx =
                    io.github.xiaocan.util.StoreNameMatcher.resolveLocalDistricts(
                            location.getAddress(), location.getName(), location.getCityCode());
            io.github.xiaocan.util.StoreNameMatcher.pushLocalDistricts(locCtx.tokens());
            districtsPushed = true;
            if (!locCtx.districtLevel()) {
                log.warn("configId: {} 定位[{}]未能解析出区县级行政区（address 可能乱码），本次只做同城过滤",
                        notifyConfig.getId(), location.getName());
            }

            List<StoreInfo> storeInfos = fetchStoreInfos(notifyConfig, execHistory, location);
            List<StoreInfo> availableStores = filterStoreInfos(notifyConfig,
                    storeInfos.stream().filter(s -> !s.isHistorical()).toList());
            // 用户忽略名单：屏蔽的门店对所有类型的监控推送一律静默（列表侧过滤在各控制器）
            int beforeIgnore = availableStores.size();
            availableStores = ignoreStoreService.filterIgnored(notifyConfig.getUserId(), availableStores);
            if (availableStores.size() != beforeIgnore) {
                log.info("configId: {} 忽略名单过滤掉 {} 家门店", notifyConfig.getId(), beforeIgnore - availableStores.size());
            }
            if(availableStores.isEmpty()){
                log.info("configId: {} 没有满足条件的门店活动", notifyConfig.getId());
                if (Boolean.TRUE.equals(execHistory.getSuccess()) && !StringUtils.hasText(execHistory.getRemark())) {
                    execHistory.setRemark("没有满足条件的门店活动");
                }
                execHistory.setNotifyStoreCount(0);
                return;
            }
            execHistory.setNotifyStoreCount(availableStores.size());
            log.info("configId: {} 找到{}个满足条件的门店活动", notifyConfig.getId(), availableStores.size());
            handleAvailableStores(notifyConfig, availableStores, location);
        }catch (Exception e){
            log.error("执行异常 type {} config id is {}", notifyConfig.getType(), notifyConfig.getId(), e);
            execHistory.setSuccess(false);
            String msg = "执行异常：" + e.getMessage();
            if (msg.length() > 450) {
                msg = msg.substring(0, 450) + "...";
            }
            execHistory.setRemark(msg);
        }finally {
            if (districtsPushed) {
                io.github.xiaocan.util.StoreNameMatcher.popLocalDistricts();
            }
            execHistory.setEndTime(LocalDateTime.now());
            taskExecHistoryService.save(execHistory);
        }

    }

    /**
     * 判断是否到了下一次执行时间。
     * <p>
     * intervalMinutes 为空或小于等于 0 时视为「不限间隔」，由外部心跳频率决定（保持老行为）。
     * 否则以 task_exec_history 中最近一次<b>成功</b>执行记录（排除本次，因为本次记录尚未落库）为基准，
     * 距现在不足 intervalMinutes 分钟则跳过。
     * <p>
     * 只算成功记录是刻意的：失败（异常）往往是上游抖动，等满一整个间隔才重试会让监控
     * 在恢复后白白多沉默一个周期；此前实现查的是「最近一次任意执行」，与本意不符。
     * 「没有满足条件的门店活动」这类正常跑完的记录 success=true，照常计入间隔。
     *
     * @return true 表示可以执行
     */
    private boolean isIntervalDue(MonitorConfigEntity notifyConfig) {
        Integer intervalMinutes = notifyConfig.getIntervalMinutes();
        if (intervalMinutes == null || intervalMinutes <= 0) {
            return true;
        }
        Optional<TaskExecHistoryEntity> lastExecOpt = taskExecHistoryService.lambdaQuery()
                .eq(TaskExecHistoryEntity::getNotifyConfigId, notifyConfig.getId())
                .eq(TaskExecHistoryEntity::getSuccess, true)
                .orderByDesc(TaskExecHistoryEntity::getStartTime)
                .last("limit 1")
                .oneOpt();
        if (lastExecOpt.isEmpty()) {
            return true;
        }
        LocalDateTime lastStart = lastExecOpt.get().getStartTime();
        if (lastStart == null) {
            return true;
        }
        long elapsedMinutes = java.time.Duration.between(lastStart, LocalDateTime.now()).toMinutes();
        if (elapsedMinutes < intervalMinutes) {
            log.info("configId: {} 距上次成功执行仅 {} 分钟，未达到间隔 {} 分钟，跳过本次执行",
                    notifyConfig.getId(), elapsedMinutes, intervalMinutes);
            return false;
        }
        return true;
    }

    protected List<StoreInfo> fetchStoreInfos(MonitorConfigEntity notifyConfig,
                                              TaskExecHistoryEntity execHistory,
                                              LocationEntity locationEntity){
        throw new UnsupportedOperationException("不支持的调用");
    }

    protected List<StoreInfo> filterStoreInfos(MonitorConfigEntity notifyConfig,
                                               List<StoreInfo> storeInfos){
        throw new UnsupportedOperationException("不支持的调用");
    }

    /**
     * 执行成功后的操作
     * @param notifyConfig
     */
    protected void afterSuccess(MonitorConfigEntity notifyConfig, List<StoreInfo> availableStores){
        //默认为空
    }

    protected String savePushedHistory(MonitorConfigEntity notifyConfig, List<StoreInfo> storeInfos){
        List<StorePushedHistoryEntity> entities = storeInfos.stream().map(storeInfo -> {
            StorePushedHistoryEntity entity = new StorePushedHistoryEntity();
            BeanUtils.copyProperties(storeInfo, entity);
            entity.setId(null);
            entity.setUserId(notifyConfig.getUserId());
            entity.setNotifyConfigId(notifyConfig.getId());
            entity.setLocationId(notifyConfig.getLocationId());
            entity.setNotifyType(notifyConfig.getType());
            if (entity.getStartTime() != null && entity.getStartTime().length() > 60) {
                entity.setStartTime(entity.getStartTime().substring(0, 60));
            }
            if (entity.getEndTime() != null && entity.getEndTime().length() > 60) {
                entity.setEndTime(entity.getEndTime().substring(0, 60));
            }
            return entity;
        }).toList();
        return storePushedHistoryService.saveBatchAndReturnBatchId(entities);
    }

    /**
     * 找到满足条件的门店后，保存历史、后续处理及发送通知
     */
    protected void handleAvailableStores(MonitorConfigEntity notifyConfig, List<StoreInfo> availableStores,
                                         LocationEntity location) {
        String batchId = savePushedHistory(notifyConfig, availableStores);
        afterSuccess(notifyConfig, availableStores);
        messageService.queueMessage(notifyConfig, availableStores, location, batchId);
    }
}
