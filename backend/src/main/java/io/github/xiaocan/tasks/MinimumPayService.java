package io.github.xiaocan.tasks;

import com.alibaba.fastjson2.JSON;
import io.github.xiaocan.model.MinimumPayExtNotifyConfig;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.TaskExecHistoryEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.service.MonitoryConfigService;
import io.github.xiaocan.service.StorePushedHistoryService;
import io.github.xiaocan.service.WmmtService;
import io.github.xiaocan.service.XiaoChanService;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;

@Service
@Slf4j
public class MinimumPayService extends BaseTask {

    @Resource
    private XiaoChanService xiaoChanService;
    @Resource
    private MonitoryConfigService monitoryConfigService;
    @Resource
    private StorePushedHistoryService storePushedHistoryService;
    @Resource
    private WmmtService wmmtService;
    @Resource
    private io.github.xiaocan.adapter.impl.XiaoxiaoRatioAdapter xiaoxiaoRatioAdapter;



    @Override
    protected List<StoreInfo> fetchStoreInfos(MonitorConfigEntity notifyConfig, TaskExecHistoryEntity execHistory, LocationEntity location) {
        execHistory.setNotifyType(MonitorTypeEnums.MINIMUM_PAY);
        // 歪麦满减走歪麦接口，其余默认小蚕满减
        if (notifyConfig.getStoreType() == StoreTypeEnum.WM_MANJIAN) {
            return wmmtService.fetchWmStoreInfos(notifyConfig.getStoreType(), location, null);
        }
        // 晓晓满减同理走晓晓接口（翻页拉全量池后按类型过滤）
        if (notifyConfig.getStoreType() == StoreTypeEnum.XX_MANJIAN) {
            return xiaoxiaoRatioAdapter.fetchStoreInfos(notifyConfig.getStoreType(), location, null);
        }
        return xiaoChanService.getList(location.getCityCode(), location.getLongitude(), location.getLatitude(), 500, location.getId());
    }

    @Override
    protected List<StoreInfo> filterStoreInfos(MonitorConfigEntity notifyConfig, List<StoreInfo> storeInfos) {
        if (storeInfos == null || storeInfos.isEmpty()) {
            return Collections.emptyList();
        }
        MinimumPayExtNotifyConfig extNotifyConfig = JSON.parseObject(notifyConfig.getExtConfig(), MinimumPayExtNotifyConfig.class);
        if (extNotifyConfig == null || extNotifyConfig.getMinimumPay() == null) {
            return Collections.emptyList();
        }
        java.time.LocalTime now = java.time.LocalTime.now();
        return storeInfos
                .stream()
                .filter(storeInfo -> storeInfo.getLeftNumber() != null && storeInfo.getLeftNumber() > 0)
                .filter(storeInfo -> storeInfo.getDistance() != null && storeInfo.getDistance() <= io.github.xiaocan.constant.StoreConstant.MAX_DISTANCE)
                .filter(storeInfo -> io.github.xiaocan.util.StackRebateCalculator.isCurrentTimeInRange(
                        storeInfo.getStartTime(), storeInfo.getEndTime(), now))
                .filter(storeInfo -> storeInfo.getPrice() != null && storeInfo.getRebatePrice() != null
                        && storeInfo.getPrice().subtract(storeInfo.getRebatePrice()).compareTo(extNotifyConfig.getMinimumPay()) <= 0)
                .filter(storeInfo -> storePushedHistoryService.findByNotifyIdAndUniqIdAll(notifyConfig.getId(), storeInfo.getUniqId()) == null)
                .toList();
    }



    /**
     * 最小实付（静态兜底调度，仅处理未配置 cron 的配置）
     */
    /**
     * 最小实付定时任务（静态兜底调度，每分钟心跳一次，仅处理未配置 cron 的配置）。
     * <p>
     * 真正的执行频率由配置里的 intervalMinutes 决定，在 BaseTask.runSingle 中按
     * 「距上次执行是否已满间隔」判断，这里只负责按分钟粒度唤醒。
     */
    @Scheduled(cron = "0 * * * * ?")
    public void start(){
        try {
            //获取所有配置信息
            List<MonitorConfigEntity> notifyConfigList = monitoryConfigService.listWithoutCron(MonitorTypeEnums.MINIMUM_PAY, MonitorConfigStatusEnums.ENABLE);
            if (notifyConfigList.isEmpty()) {
                return;
            }
            log.info("开始执行 最小实付活动 定时任务，待检查配置: {} 个", notifyConfigList.size());
            // 单个配置的异常不能中断本轮，必须逐配置隔离
            for (MonitorConfigEntity notifyConfig : notifyConfigList) {
                try {
                    execute(notifyConfig, false);
                } catch (Exception e) {
                    log.error("configId: {} 执行异常，跳过后继续其余配置", notifyConfig.getId(), e);
                }
            }
        }catch (Exception e){
            log.error("发生异常 ", e);
        }
    }

    /**
     * 按配置执行任务入口
     *
     * @param cronDriven true 表示由 cron 动态调度器触发，跳过时间窗口和静默期检查
     */
    public void execute(MonitorConfigEntity notifyConfig, boolean cronDriven) {
        runSingle(notifyConfig, cronDriven);
    }
}
