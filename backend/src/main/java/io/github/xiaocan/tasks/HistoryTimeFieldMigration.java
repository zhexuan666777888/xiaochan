package io.github.xiaocan.tasks;

import io.github.xiaocan.model.entity.StorePushedHistoryEntity;
import io.github.xiaocan.service.StorePushedHistoryService;
import io.github.xiaocan.util.StackRebateCalculator;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 历史脏数据迁移：修正 {@code store_pushed_history} 中被写成"范围串"的起止时段。
 * <p>
 * <b>背景</b>：{@code StackRebateTask} 旧实现把 {@code vo.getXcTimeRange()}（它本身已经是
 * {@code "10:00-23:59"} 这种范围串）直接写进 {@code start_time}，{@code end_time} 更可能被
 * 二次拼接成 {@code "10:00-23:59-00:00-23:59-00:00-23:59"}。读取侧 {@code LocalTime.parse}
 * 必然失败，而旧读取侧失败时兜底成"全天命中"，于是时段约束彻底失效。
 * <p>
 * 新写入路径已改成先拆后存，读取侧也改成严格判定；但<b>历史行</b>不会自动变好，
 * 它们会继续被当成"全天"。这个迁移器在启动时把这类行收敛成合法单值。
 * <p>
 * 幂等：只处理"含 '-' 且能拆出合法 HH:mm"的行，重复启动无副作用。
 * 放 Java 而不是 schema.sql：{@code SUBSTRING_INDEX} 是 MySQL 方言，本项目默认跑 H2，
 * schema 必须两边可执行；且拆分口径必须与 {@link StackRebateCalculator#splitTimeRange(String)}
 * 完全一致，放 Java 才能复用同一实现。
 */
@Slf4j
@Component
public class HistoryTimeFieldMigration {

    /** 单批最多处理的行数，避免一次把大表全部载入内存 */
    private static final int BATCH_LIMIT = 5000;

    @Resource
    private StorePushedHistoryService storePushedHistoryService;

    @EventListener(ApplicationReadyEvent.class)
    public void migrate() {
        try {
            // 正常值是 "HH:mm"，永远不含 '-'；只要出现 '-' 就是历史范围串。
            // 注意不能写成 LIKE '%-%-%'：像 "00:00-23:59" 只有一个连字符，匹配不到。
            List<StorePushedHistoryEntity> dirty = storePushedHistoryService.lambdaQuery()
                    .and(w -> w.like(StorePushedHistoryEntity::getStartTime, "%-%")
                            .or()
                            .like(StorePushedHistoryEntity::getEndTime, "%-%"))
                    .last("limit " + BATCH_LIMIT)
                    .list();
            if (dirty == null || dirty.isEmpty()) {
                return;
            }

            int fixed = 0;
            int skipped = 0;
            for (StorePushedHistoryEntity row : dirty) {
                String[] range = resolve(row.getStartTime(), row.getEndTime());
                if (range == null) {
                    skipped++;
                    continue;
                }
                if (range[0].equals(row.getStartTime()) && range[1].equals(row.getEndTime())) {
                    continue;
                }
                StorePushedHistoryEntity update = new StorePushedHistoryEntity();
                update.setId(row.getId());
                update.setStartTime(range[0]);
                update.setEndTime(range[1]);
                try {
                    storePushedHistoryService.updateById(update);
                    fixed++;
                } catch (Exception e) {
                    log.warn("修正历史时段失败 id={}, start={}, end={}", row.getId(),
                            row.getStartTime(), row.getEndTime(), e);
                }
            }
            if (fixed > 0 || skipped > 0) {
                log.warn("历史时段字段迁移完成：扫描 {} 行，修正 {} 行，无法解析跳过 {} 行",
                        dirty.size(), fixed, skipped);
            }
        } catch (Exception e) {
            // 迁移失败绝不能影响主流程启动
            log.error("历史时段字段迁移异常（不影响主流程）", e);
        }
    }

    /**
     * 解析出一对合法起止；无法解析时返回 null。
     * <p>
     * 优先用 start（它承载小蚕侧时段）；start 拆不出时退到 end。
     * 复用 {@link StackRebateCalculator#splitTimeRange(String)} 保证与业务口径一致。
     */
    static String[] resolve(String start, String end) {
        if (!StringUtils.hasText(start) && !StringUtils.hasText(end)) {
            return null;
        }
        if (StringUtils.hasText(start)) {
            String[] s = StackRebateCalculator.splitTimeRange(start);
            if (!"全天".equals(s[0])) {
                return s;
            }
        }
        if (StringUtils.hasText(end)) {
            String[] e = StackRebateCalculator.splitTimeRange(end);
            if (!"全天".equals(e[0])) {
                return e;
            }
        }
        return null;
    }
}
