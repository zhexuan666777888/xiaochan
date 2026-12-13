package io.github.xiaocan.service.impl;

import com.alibaba.fastjson2.JSONObject;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.mapper.LocationMapper;
import io.github.xiaocan.mapper.NotifyConfigMapper;
import io.github.xiaocan.model.MinimumPayExtNotifyConfig;
import io.github.xiaocan.model.StoreExtNotifyConfig;
import io.github.xiaocan.model.StoreKeywordExtNotifyConfig;
import io.github.xiaocan.model.dto.monitorConfigDTO;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.NotifyConfigVO;
import io.github.xiaocan.service.MonitoryConfigService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.tasks.MonitorCronScheduler;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;
import org.springframework.context.annotation.Lazy;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 通知服务实现类
 *
 * @author xiaochan
 */
@Slf4j
@Service
public class MonitoryConfigServiceImpl extends ServiceImpl<NotifyConfigMapper, MonitorConfigEntity> implements MonitoryConfigService {

    /**
     * 执行间隔上限（分钟），12 小时。再长就没必要用间隔模式了，直接用 cron。
     */
    private static final int MAX_INTERVAL_MINUTES = 720;

    @Resource
    private UserService userService;
    @Resource
    private LocationMapper locationMapper;
    @Resource
    @Lazy
    private MonitorCronScheduler monitorCronScheduler;

    @Override
    public List<NotifyConfigVO> listByUserId() {
        return this.lambdaQuery()
                .eq(MonitorConfigEntity::getUserId, userService.getByCurrentRequest().getId())
                .list().stream().map(entity->{
                    NotifyConfigVO vo = new NotifyConfigVO();
                    BeanUtils.copyProperties(entity, vo);
                    if (entity.getType() == MonitorTypeEnums.STORE_ACTIVITY) {
                        vo.setStoreExtNotifyConfig(JSONObject.parseObject(entity.getExtConfig(), StoreExtNotifyConfig.class));
                    } else if (entity.getType() == MonitorTypeEnums.STORE_KEYWORD) {
                        vo.setStoreKeywordExtNotifyConfig(JSONObject.parseObject(entity.getExtConfig(), StoreKeywordExtNotifyConfig.class));
                    } else if (entity.getType() == MonitorTypeEnums.STACK_REBATE) {
                        vo.setStackRebateExtNotifyConfig(JSONObject.parseObject(entity.getExtConfig(), io.github.xiaocan.model.StackRebateExtNotifyConfig.class));
                    } else {
                        vo.setMinimumPayExtNotifyConfig(JSONObject.parseObject(entity.getExtConfig(), MinimumPayExtNotifyConfig.class));
                    }
                    return vo;
        }).toList();
    }

    @Override
    public List<MonitorConfigEntity> list(MonitorTypeEnums type, MonitorConfigStatusEnums enums) {
        return this.lambdaQuery()
                .eq(MonitorConfigEntity::getType, type)
                .eq(MonitorConfigEntity::getStatus, enums)
                .list();
    }

    @Override
    public List<MonitorConfigEntity> listAllWithCron(MonitorConfigStatusEnums status) {
        return this.lambdaQuery()
                .eq(MonitorConfigEntity::getStatus, status)
                .isNotNull(MonitorConfigEntity::getCron)
                .ne(MonitorConfigEntity::getCron, "")
                .list();
    }

    @Override
    public List<MonitorConfigEntity> listWithoutCron(MonitorTypeEnums type, MonitorConfigStatusEnums enums) {
        return this.lambdaQuery()
                .eq(MonitorConfigEntity::getType, type)
                .eq(MonitorConfigEntity::getStatus, enums)
                .apply("(cron IS NULL OR cron = '')")
                .list();
    }

    @Override
    public List<MonitorConfigEntity> listWithoutCron(List<MonitorTypeEnums> types, MonitorConfigStatusEnums enums) {
        return this.lambdaQuery()
                .in(MonitorConfigEntity::getType, types)
                .eq(MonitorConfigEntity::getStatus, enums)
                .apply("(cron IS NULL OR cron = '')")
                .list();
    }

    @Override
    public void addUpdateConfig(monitorConfigDTO dto) {
        log.info("保存通知配置请求: {}", dto);
        validateExtConfig(dto);
        // 门店类型校验，仅支持满减类型
        if (dto.getStoreType() != StoreTypeEnum.XC_MANJIAN
                && dto.getStoreType() != StoreTypeEnum.WM_MANJIAN
                && dto.getStoreType() != StoreTypeEnum.XX_MANJIAN) {
            throw new BusinessException("门店类型仅支持小蚕满减、歪麦满减、晓晓满减");
        }
        // cron 表达式校验
        String cron = dto.getCron();
        if (StringUtils.hasText(cron)) {
            String trimmedCron = cron.trim();
            if (!CronExpression.isValidExpression(trimmedCron)) {
                throw new BusinessException("cron 表达式格式不正确");
            }
            dto.setCron(trimmedCron);
            // cron 与执行间隔互斥，填了 cron 就以 cron 为准
            dto.setIntervalMinutes(null);
        } else {
            dto.setCron(null);
            // 未填写 cron 时，时间字段必填
            if (dto.getStartHour() == null || dto.getEndHour() == null || !StringUtils.hasText(dto.getWeeks())) {
                throw new BusinessException("未填写 cron 表达式时，开始时间、结束时间、运行星期必须填写");
            }
            if (dto.getStartHour() < 0 || dto.getStartHour() > 23
                    || dto.getEndHour() < 1 || dto.getEndHour() > 24
                    || dto.getStartHour() >= dto.getEndHour()) {
                throw new BusinessException("运行时间须满足 0 ≤ 开始时间 < 结束时间 ≤ 24，不支持跨午夜");
            }
            if (!dto.getWeeks().matches("\\s*[1-7](\\s*,\\s*[1-7])*\\s*")) {
                throw new BusinessException("运行星期须为 1 到 7，以逗号分隔");
            }
            // 执行间隔校验：不填视为按系统默认频率（保持历史行为），填了则必须为正
            Integer intervalMinutes = dto.getIntervalMinutes();
            if (intervalMinutes != null) {
                if (intervalMinutes <= 0) {
                    throw new BusinessException("执行间隔必须大于 0 分钟");
                }
                if (intervalMinutes > MAX_INTERVAL_MINUTES) {
                    throw new BusinessException("执行间隔不能超过 " + MAX_INTERVAL_MINUTES + " 分钟（12 小时）");
                }
                if (dto.getEndHour() > dto.getStartHour()
                        && intervalMinutes >= (dto.getEndHour() - dto.getStartHour()) * 60) {
                    throw new BusinessException("执行间隔需小于所选时间窗 "
                            + (dto.getEndHour() - dto.getStartHour()) * 60 + " 分钟");
                }
            }
        }

        UserEntity user = userService.getByCurrentRequest();
        MonitorConfigEntity entity;
        if (dto.getId() != null) {
            entity = getById(dto.getId());
            if (entity == null || entity.getUserId() == null || !entity.getUserId().equals(user.getId())) {
                throw new BusinessException("无权修改该通知配置");
            }
        }else{
            entity = new MonitorConfigEntity();
            entity.setUserId(user.getId());
        }
        LocationEntity location = locationMapper.selectById(dto.getLocationId());
        if (location == null || location.getUserId() == null || !location.getUserId().equals(user.getId())) {
            throw new BusinessException("所选位置不存在或无权使用该位置");
        }
        BeanUtils.copyProperties(dto, entity);
        if (dto.getType() == MonitorTypeEnums.STORE_ACTIVITY) {
            entity.setExtConfig(JSONObject.toJSONString(dto.getStoreExtNotifyConfig()));
        } else if (dto.getType() == MonitorTypeEnums.STORE_KEYWORD) {
            entity.setExtConfig(JSONObject.toJSONString(dto.getStoreKeywordExtNotifyConfig()));
        } else if (dto.getType() == MonitorTypeEnums.STACK_REBATE) {
            entity.setExtConfig(JSONObject.toJSONString(dto.getStackRebateExtNotifyConfig()));
        } else {
            entity.setExtConfig(JSONObject.toJSONString(dto.getMinimumPayExtNotifyConfig()));
        }
        saveOrUpdate(entity);
        // 配置变更后刷新 cron 调度
        monitorCronScheduler.refresh(entity.getId());
    }

    private void validateExtConfig(monitorConfigDTO dto) {
        if (dto.getType() == null) {
            throw new BusinessException("请选择监控类型");
        }
        switch (dto.getType()) {
            case STORE_ACTIVITY -> {
                StoreExtNotifyConfig ext = dto.getStoreExtNotifyConfig();
                if (ext == null || ext.getStoreInfo() == null
                        || !StringUtils.hasText(ext.getStoreInfo().getName())
                        || !StringUtils.hasText(ext.getStoreInfo().getUniqId())) {
                    throw new BusinessException("指定门店监控必须填写完整的门店信息");
                }
            }
            case MINIMUM_PAY -> {
                MinimumPayExtNotifyConfig ext = dto.getMinimumPayExtNotifyConfig();
                if (ext == null || ext.getMinimumPay() == null) {
                    throw new BusinessException("最小实付监控必须填写实付金额");
                }
            }
            case STORE_KEYWORD -> {
                StoreKeywordExtNotifyConfig ext = dto.getStoreKeywordExtNotifyConfig();
                if (ext == null || !StringUtils.hasText(ext.getKeyword())) {
                    throw new BusinessException("门店关键字监控必须填写关键字");
                }
            }
            case STACK_REBATE -> {
                if (dto.getStackRebateExtNotifyConfig() == null) {
                    throw new BusinessException("叠加套利监控必须填写筛选配置");
                }
            }
        }
    }

    @Override
    public void updateConfig(int id, MonitorConfigStatusEnums statusEnums, String remark) {
        this.lambdaUpdate()
                .eq(MonitorConfigEntity::getId, id)
                .set(MonitorConfigEntity::getStatus, statusEnums)
                .set(MonitorConfigEntity::getRemark, remark)
                .update();
        monitorCronScheduler.refresh(id);
    }

    @Override
    public void deleteById(Integer configId) {
        boolean removed = this.lambdaUpdate()
                .eq(MonitorConfigEntity::getId, configId)
                .eq(MonitorConfigEntity::getUserId, userService.getByCurrentRequest().getId())
                .remove();
        if (removed) {
            monitorCronScheduler.cancel(configId);
        }
    }

    @Override
    public void deleteByLocationId(Long locationId) {
        // 先取消相关调度任务
        this.lambdaQuery()
                .eq(MonitorConfigEntity::getLocationId, locationId)
                .list()
                .forEach(config -> monitorCronScheduler.cancel(config.getId()));
        this.lambdaUpdate()
                .eq(MonitorConfigEntity::getLocationId, locationId)
                .remove();
    }

    @Override
    public void toggleStatus(Integer configId, MonitorConfigStatusEnums status) {
        this.lambdaUpdate()
                .eq(MonitorConfigEntity::getId, configId)
                .set(MonitorConfigEntity::getStatus, status)
                .update();
        monitorCronScheduler.refresh(configId);
    }

    @Override
    public void toggleStatusForCurrentUser(Integer configId, MonitorConfigStatusEnums status) {
        // 属主校验：deleteById/addUpdateConfig 都有校验，此前唯独启停接口没有，
        // 任何用户拿着别人的 configId 就能启停别人的监控。
        MonitorConfigEntity entity = getById(configId);
        if (entity == null) {
            throw new BusinessException("监控配置不存在");
        }
        Integer currentUserId = userService.getByCurrentRequest().getId();
        if (currentUserId == null || !currentUserId.equals(entity.getUserId())) {
            throw new BusinessException("无权操作该监控配置");
        }
        toggleStatus(configId, status);
    }
}
