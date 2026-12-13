package io.github.xiaocan.service.impl;

import cn.hutool.crypto.digest.DigestUtil;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.StackRebateExtNotifyConfig;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.vo.StackRebateVO;
import io.github.xiaocan.model.entity.StoreInventoryHistoryEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.tasks.DatabaseBackupTask;
import jakarta.annotation.PostConstruct;
import org.springframework.boot.sql.init.dependency.DependsOnDatabaseInitialization;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;

/** 最新确认时间与变化时间分别保存。原库存表继续提供真实跃迁，历史和派生优惠不回流。 */
@Component
@DependsOnDatabaseInitialization
public class OfferLedger {
    private final JdbcTemplate db;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;
    private final DatabaseBackupTask backup;
    private static final String COLS = "location_id,city_code,store_type,unique_id,sku_id,name,sku_name,"
            + "inventory,first_seen_at,requested_at,confirmed_at,changed_at,price_key,activity_json,offer_key";

    public OfferLedger(JdbcTemplate db,TransactionTemplate transaction,ObjectMapper json,DatabaseBackupTask backup) {
        this.db=db;
        this.transaction=transaction;
        this.json=json;
        this.backup=backup;
    }

    @PostConstruct
    void initialize() throws Exception {
        var source=Objects.requireNonNull(db.getDataSource());
        boolean exists=false;
        try (var c=source.getConnection();var tables=c.getMetaData().getTables(c.getCatalog(),null,"%",new String[]{"TABLE","BASE TABLE"})) {
            while (tables.next()) if ("offer_latest".equalsIgnoreCase(tables.getString("TABLE_NAME"))) exists=true;
        }
        if (!exists) backup.ensureBackup(true);
        else backup.backup();
        new ResourceDatabasePopulator(new ClassPathResource("offer-refresh.sql")).execute(source);
    }

    record Reading(String key,StoreInventoryHistoryEntity row,String price,String payload,long requested,long at) {}
    private record Previous(long since,long requested,long at,long changed,String price,int left) {}

    private static String hash(Object... values) {
        StringBuilder s=new StringBuilder();
        for(Object v:values) {
            String text=v instanceof BigDecimal number ? number.stripTrailingZeros().toPlainString() : Objects.toString(v,"");
            s.append(text.length()).append(':').append(text);
        }
        return DigestUtil.sha256Hex(s.toString());
    }

    Reading prepare(StoreInfo s,StoreInventoryHistoryEntity row,long now) {
        // 同一活动编号可能有多个门槛。无活动号时还需要名称防止串店。
        String key=hash(row.getLocationId(),row.getCityCode(),row.getStoreType(),s.getType(),
                row.getUniqueId().isBlank()?row.getName():row.getUniqueId(),row.getSkuId(),
                s.getPrice(),s.getRebateRatio(),s.getStartTime(),s.getEndTime(),s.getRebateConditionStr());
        String price=hash(s.getPrice(),s.getRebatePrice(),s.getRebateRatio(),s.getRebateMax(),s.getRebateConditionStr());
        long at=Objects.requireNonNullElse(s.getObservedAt(),now);
        long requested=Objects.requireNonNullElse(s.getReadStartedAt(),at);
        row.setCreateTime(local(at));
        try {
            // 仅保存可重建活动的字段，不保存渠道凭据、经纬度、图片 URL、收藏关系。
            String payload=json.writeValueAsString(StoreInfo.builder().name(row.getName()).type(s.getType())
                    .storeTypeEnum(row.getStoreType()).uniqId(row.getUniqueId()).promotionId(row.getSkuId())
                    .leftNumber(row.getInventory()).distance(s.getDistance()).price(s.getPrice())
                    .rebatePrice(s.getRebatePrice()).rebateRatio(s.getRebateRatio()).rebateMax(s.getRebateMax())
                    .startTime(s.getStartTime()).endTime(s.getEndTime()).rebateConditionStr(s.getRebateConditionStr())
                    .observedAt(at).build());
            return new Reading(key,row,price,payload,requested,at);
        } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
            throw new IllegalArgumentException("无法保存活动字段",e);
        }
    }

    private static LocalDateTime local(long millis) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(millis),ZoneId.systemDefault());
    }

    /** 队列满时 CallerRuns 也可能进入此处，按请求时间有序提交，避免慢响应倒灌。 */
    synchronized void write(List<Reading> readings) {
        transaction.executeWithoutResult(status -> {
            Map<String,Reading> batch=new LinkedHashMap<>();
            for (var r:readings) batch.merge(r.key,r,(a,b)->a.requested>b.requested?a:b);
            if (batch.isEmpty()) return;
            Map<String,Previous> previous=new HashMap<>();
            String marks=String.join(",",Collections.nCopies(batch.size(),"?"));
            db.query("select offer_key,first_seen_at,requested_at,confirmed_at,changed_at,price_key,inventory from offer_latest where offer_key in ("+marks+")",
                    rs -> { previous.put(rs.getString(1),new Previous(rs.getLong(2),rs.getLong(3),rs.getLong(4),
                            rs.getLong(5),rs.getString(6),rs.getInt(7))); },batch.keySet().toArray());
            var inserts=new ArrayList<Object[]>();
            var changes=new ArrayList<Object[]>();
            var confirmations=new ArrayList<Object[]>();
            var inventory=new ArrayList<Object[]>();
            var prices=new ArrayList<Object[]>();
            for (var r:batch.values()) {
                var old=previous.get(r.key);
                if (old!=null && (old.requested>r.requested || old.requested==r.requested && old.at>r.at)) continue;
                var e=r.row;
                boolean newPrice=old==null || !r.price.equals(old.price);
                boolean changed=newPrice || old.left!=e.getInventory();
                boolean newDay=old==null || !local(old.at).toLocalDate().equals(local(r.at).toLocalDate());
                if (changed || newDay) {
                    inventory.add(new Object[]{e.getLocationId(),e.getCityCode(),e.getStoreType().name(),
                            e.getUniqueId(),e.getSkuId(),e.getName(),e.getSkuName(),e.getInventory(),Timestamp.valueOf(e.getCreateTime())});
                }
                if (newPrice) prices.add(new Object[]{r.key,e.getLocationId(),r.at,e.getSkuName(),e.getUniqueId(),e.getStoreType().name()});
                if (!changed && !newDay) {
                    confirmations.add(new Object[]{r.requested,r.at,r.key});
                } else {
                    (old==null?inserts:changes).add(new Object[]{e.getLocationId(),e.getCityCode(),e.getStoreType().name(),e.getUniqueId(),
                            e.getSkuId(),e.getName(),e.getSkuName(),e.getInventory(),old==null?r.at:old.since,
                            r.requested,r.at,changed?r.at:old.changed,r.price,r.payload,r.key});
                }
            }
            if (!inserts.isEmpty()) db.batchUpdate("insert into offer_latest ("+COLS+") values (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",inserts);
            if (!changes.isEmpty()) db.batchUpdate("update offer_latest set location_id=?,city_code=?,store_type=?,unique_id=?,sku_id=?,name=?,sku_name=?,"
                    +"inventory=?,first_seen_at=?,requested_at=?,confirmed_at=?,changed_at=?,price_key=?,activity_json=? where offer_key=?",changes);
            if (!confirmations.isEmpty()) db.batchUpdate("update offer_latest set requested_at=?,confirmed_at=? where offer_key=?",confirmations);
            if (!inventory.isEmpty()) db.batchUpdate("insert into store_inventory_history (location_id,city_code,store_type,unique_id,sku_id,name,sku_name,inventory,create_time) values (?,?,?,?,?,?,?,?,?)",inventory);
            if (!prices.isEmpty()) db.batchUpdate("insert into offer_price_history (offer_key,location_id,observed_at,sku_name,unique_id,store_type) values (?,?,?,?,?,?)",prices);
        });
    }

    /** 重启后可以展示上次成功的数据，仅供参考。 */
    public List<StoreInfo> snapshots(long location,int city,StoreTypeEnum type,long since) {
        return db.query("select activity_json,confirmed_at,changed_at from offer_latest where location_id=? and city_code=? and store_type=? and confirmed_at>=? order by confirmed_at desc limit 600",
                (rs,index)->{
                    try {
                        StoreInfo s=json.readValue(rs.getString(1),StoreInfo.class);
                        s.setObservedAt(rs.getLong(2));
                        s.setChangedAt(rs.getLong(3));
                        s.setHistorical(true);
                        return s;
                    } catch (com.fasterxml.jackson.core.JsonProcessingException e) {
                        throw new java.sql.SQLException("无法读取活动历史",e);
                    }
                },location,city,type.name(),since);
    }

    public record Totals(long latestRows, Long confirmedAt, Long changedAt, int cheapToday, int freeToday,
                         int checksToday, Long lastCheckAt, String lastResult) {}

    public Totals totals(LocationEntity location) {
        long start = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
        return db.queryForObject("""
            select x.*,d.*,r.* from
               (select count(*) n, max(confirmed_at) confirmed, max(changed_at) changed from offer_latest
                  where location_id=? and city_code=?) x cross join
               (select count(case when best_cost<=? then 1 end) cheap, count(case when free_meal then 1 end) free_count
                  from offer_daily where location_id=? and user_id=? and observed_day=?) d cross join
               (select count(*) checks, max(completed_at) checked,
                  (select result_kind from offer_refresh_log where location_id=? and user_id=?
                   and completed_at>=? order by completed_at desc limit 1) outcome
                  from offer_refresh_log where location_id=? and user_id=? and completed_at>=?) r
            """, (rs, i) -> new Totals(rs.getLong(1),rs.getObject(2,Long.class),rs.getObject(3,Long.class),
                rs.getInt(4),rs.getInt(5),rs.getInt(6),rs.getObject(7,Long.class),rs.getString(8)),
                location.getId(), location.getCityCode(), StackRebateExtNotifyConfig.DEFAULT_MAX_NET_COST,
                location.getId(),location.getUserId(),LocalDate.now(),location.getId(),location.getUserId(),start,
                location.getId(),location.getUserId(),start);
    }

    public void recordCheck(LocationEntity loc, String source, long started, String outcome, int rows) {
        db.update("insert into offer_refresh_log (location_id,user_id,source_name,attempted_at,completed_at,result_kind,row_count)"
                + " values (?,?,?,?,?,?,?)",loc.getId(),loc.getUserId(),source,started,System.currentTimeMillis(),outcome,rows);
    }

    /** 同一天同店只保留可用方案的最低净价。完全复用叠加结果，不再从原始金额推算一次。 */
    public synchronized void summarize(LocationEntity location, List<StackRebateVO> offers, long now) {
        Map<String,StackRebateVO> best = new HashMap<>();
        for (var item : offers) {
            if (item.isHistorical() || !Boolean.TRUE.equals(item.getBothInTime()) || !Boolean.TRUE.equals(item.getBothAvailable())
                    || item.getNetCost() == null || item.getXiaochanStore() == null || item.getRatioStore() == null
                    || item.getXiaochanStore().isHistorical() || item.getRatioStore().isHistorical()) continue;
            String name = item.getStoreName();
            if (name == null || name.isBlank()) continue;
            String key = hash(io.github.xiaocan.util.StoreNameMatcher.cleanName(name));
            best.merge(key,item,(a,b) -> a.getNetCost().compareTo(b.getNetCost())<0 ? a : b);
        }
        if (best.isEmpty()) return;
        LocalDate day = local(now).toLocalDate();
        var id = location.getId();
        var user = location.getUserId();
        transaction.executeWithoutResult(status -> {
            for (var entry : best.entrySet()) {
                var value = entry.getValue();
                var cost = value.getNetCost();
                boolean free = cost.signum() <= 0;
                String key = entry.getKey();
                int rows = db.update("update offer_daily set best_cost=least(best_cost,?),free_meal=(free_meal or ?),"
                        + "last_seen_at=greatest(last_seen_at,?) where location_id=? and user_id=? and observed_day=? and store_key=?",
                        cost,free,now,id,user,day,key);
                if (rows == 0) db.update("insert into offer_daily (location_id,user_id,observed_day,store_key,store_name,best_cost,"
                                + "first_seen_at,last_seen_at,free_meal) values (?,?,?,?,?,?,?,?,?)",
                        id,user,day,key,value.getStoreName().substring(0,Math.min(value.getStoreName().length(),255)),cost,now,now,free);
            }
        });
    }

    public void clean(long now) {
        db.update("delete from offer_refresh_log where completed_at < ?",now-Duration.ofDays(30).toMillis());
        db.update("delete from offer_latest where confirmed_at < ?",now-Duration.ofDays(90).toMillis());
        db.update("delete from offer_price_history where observed_at < ?",now-Duration.ofDays(180).toMillis());
    }
}
