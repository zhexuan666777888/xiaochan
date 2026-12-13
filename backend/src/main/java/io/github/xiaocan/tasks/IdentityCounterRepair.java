package io.github.xiaocan.tasks;

import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import javax.sql.DataSource;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 启动时对齐所有表的自增计数器。
 *
 * <h3>为什么需要这个</h3>
 * 实测踩到过：{@code message_batch_record} 的自增计数器停在 67，而表里最大 id 已经是 75，
 * 于是<b>之后每一条新记录都因主键冲突插入失败</b>。后果不是"少一条日志"，而是：
 * <ul>
 *   <li>通知批次记录写不进去 → "通知历史"与推送状态全部失真；</li>
 *   <li>{@code flushBatch} 在建记录时就抛异常，整批通知直接丢失且无痕。</li>
 * </ul>
 * 而 H2 的表在 {@code ALTER TABLE ... ADD COLUMN} 重建后、以及某些回滚场景下，
 * 自增计数器都可能落后于实际数据；{@code schema.sql} 里的迁移语句本身就属于会重建表的操作。
 *
 * <p>这里在启动时把每张表的计数器无条件对齐到 {@code max(id) + 1}：
 * 正常情况是幂等的空操作，一旦发现计数器落后就会自动修好，彻底消除这类"静默写不进去"的故障。
 */
@Slf4j
@Component
public class IdentityCounterRepair implements ApplicationRunner {

    /**
     * 需要对齐的表。表名只用于拼 SQL，全部来自本常量表，不含外部输入。
     */
    private static final String[][] TABLES = {
            {"message_batch_record", "消息批次记录"},
            {"store_pushed_history", "门店推送历史"},
            {"store_inventory_history", "门店库存历史"},
            {"favorite_store", "收藏门店"},
            {"location", "地址"},
            {"monitor_config", "监控配置"},
            {"task_exec_history", "任务执行历史"},
            {"user", "用户"},
    };

    private final DataSource dataSource;

    public IdentityCounterRepair(DataSource dataSource) {
        this.dataSource = dataSource;
    }

    @Override
    public void run(ApplicationArguments args) {
        List<String> repaired = new ArrayList<>();
        try (Connection conn = dataSource.getConnection(); Statement st = conn.createStatement()) {
            for (String[] table : TABLES) {
                String name = table[0];
                try {
                    long maxId = 0L;
                    // user 是 H2 保留字，统一加双引号最稳
                    try (ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(id), 0) FROM \"" + name + "\"")) {
                        if (rs.next()) {
                            maxId = rs.getLong(1);
                        }
                    }
                    long next = maxId + 1;
                    st.executeUpdate("ALTER TABLE \"" + name + "\" ALTER COLUMN id RESTART WITH " + next);
                    repaired.add(name + "→" + next);
                } catch (Exception e) {
                    // 单表失败不影响其它表；表可能尚未创建（首次启动由 schema.sql 建表）
                    log.warn("对齐自增计数器失败 table={}: {}", name, e.getMessage());
                }
            }
            log.info("自增计数器已对齐: {}", String.join(", ", repaired));
        } catch (Exception e) {
            log.error("对齐自增计数器异常", e);
        }
    }
}
