package io.github.xiaocan.model.entity;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.toolkit.Constants;
import io.github.xiaocan.mapper.NotifyConfigMapper;
import org.apache.ibatis.mapping.BoundSql;
import org.apache.ibatis.mapping.MappedStatement;
import org.apache.ibatis.mapping.ParameterMapping;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertTrue;

class MonitorConfigUpdateSqlTest {

    private static MappedStatement updateById;

    @BeforeAll
    static void initializeMapperSqlWithoutDatabase() {
        // Generate the real mapper SQL; no DataSource, SqlSession or Spring context is created.
        MybatisConfiguration configuration = new MybatisConfiguration();
        configuration.addMapper(NotifyConfigMapper.class);
        updateById = configuration.getMappedStatement(NotifyConfigMapper.class.getName() + ".updateById");
    }

    @Test
    void clearsOldCronWhenSwitchingToTimeWindow() {
        MonitorConfigEntity monitor = new MonitorConfigEntity();
        monitor.setId(43);
        monitor.setStartHour(8);
        monitor.setEndHour(22);
        monitor.setWeeks("1,2,3,4,5,6,7");
        monitor.setIntervalMinutes(30);
        monitor.setCron(null);

        BoundSql sql = updateById.getBoundSql(Map.of(Constants.ENTITY, monitor));

        assertWritesNullField(sql, "et.cron");
    }

    @Test
    void clearsOldIntervalWhenSwitchingToCron() {
        MonitorConfigEntity monitor = new MonitorConfigEntity();
        monitor.setId(43);
        monitor.setCron("0 0 12 * * ?");
        monitor.setIntervalMinutes(null);

        BoundSql sql = updateById.getBoundSql(Map.of(Constants.ENTITY, monitor));

        assertWritesNullField(sql, "et.intervalMinutes");
    }

    private void assertWritesNullField(BoundSql sql, String property) {
        assertTrue(sql.getParameterMappings().stream()
                        .map(ParameterMapping::getProperty)
                        .anyMatch(property::equals),
                () -> "Switching schedule mode must clear " + property + ": " + sql.getSql());
    }
}
