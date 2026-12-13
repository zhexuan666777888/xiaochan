package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.MonitorConfigEntity;
import io.github.xiaocan.model.enums.MonitorConfigStatusEnums;
import io.github.xiaocan.model.enums.MonitorTypeEnums;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Arrays;

/** 只控制采集与复用期限。提醒频率继续由监控配置决定。 */
@Service
public class RefreshSettings {
    public record Plan(int listMinutes, int favoriteMinutes, int channelMinutes) {
        public long listMs() { return listMinutes * 60_000L; }
        public long channelMs() { return channelMinutes * 60_000L; }
    }

    public enum Mode {
        ECO, STANDARD, ACTIVE, AUTO, OFF;

        public Plan plan(LocalTime time) {
            return switch (this) {
                case OFF, ECO -> new Plan(8,5,5);
                case STANDARD -> new Plan(5,2,3);
                case ACTIVE -> new Plan(2,1,2);
                case AUTO -> {
                    int minutes = time.getHour() * 60 + time.getMinute();
                    boolean meal = minutes >= 630 && minutes < 810 || minutes >= 990 && minutes < 1200;
                    yield (meal ? ACTIVE : STANDARD).plan(time);
                }
            };
        }
    }

    private final JdbcTemplate db;

    public RefreshSettings(JdbcTemplate db) { this.db = db; }

    public Mode mode(Long locationId) {
        if (locationId == null) return Mode.ECO;
        return db.query("select mode_name from offer_refresh_mode where location_id=?",
                rs -> rs.next() ? Mode.valueOf(rs.getString(1)) : Mode.STANDARD, locationId);
    }

    public void save(LocationEntity location, Mode mode) {
        db.update("merge into offer_refresh_mode (location_id,user_id,mode_name) key(location_id) values (?,?,?)",
                location.getId(), location.getUserId(), mode.name());
    }

    public static boolean inWindow(MonitorConfigEntity config, LocalDateTime at) {
        if (config.getType() != MonitorTypeEnums.STACK_REBATE || config.getStatus() != MonitorConfigStatusEnums.ENABLE
                || config.getLocationId() == null || config.getUserId() == null || Boolean.TRUE.equals(config.getDeleted())
                || config.getCron() != null && !config.getCron().isBlank()
                || config.getStartHour() == null || config.getEndHour() == null || config.getWeeks() == null
                || at.getHour() < config.getStartHour() || at.getHour() >= config.getEndHour()) return false;
        String day = Integer.toString(at.getDayOfWeek().getValue());
        return Arrays.stream(config.getWeeks().split(",")).map(String::trim).anyMatch(day::equals);
    }
}
