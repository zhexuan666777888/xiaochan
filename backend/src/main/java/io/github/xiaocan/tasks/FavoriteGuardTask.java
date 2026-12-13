package io.github.xiaocan.tasks;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import io.github.xiaocan.mapper.FavoriteStoreMapper;
import io.github.xiaocan.http.XiaochanHttp;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.service.impl.RefreshSettings;
import io.github.xiaocan.model.entity.FavoriteStoreEntity;
import io.github.xiaocan.model.entity.LocationEntity;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.service.MessageBatchRecordService;
import io.github.xiaocan.service.SptService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.util.StackRebateCalculator;
import jakarta.annotation.Resource;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 收藏护航定时任务（收藏即自动监控）。
 * <p>
 * 只使用当前地址本进程已确认的库存。已开启的叠加监控时段内可限量补查收藏店。
 * <ul>
 *   <li>🟢 放单实时提醒：门店可抢单数从无到有（边沿检测，依赖内存中的上一轮状态）；</li>
 *   <li>💰 低价机会：净实付（满X − 返Y）≤ {@value #LOW_PAY_THRESHOLD} 元（状态检测）；</li>
 *   <li>🔥 0元免单：净实付 ≤ 0（优先级高于低价，同一轮只推一条）。</li>
 * </ul>
 * 防骚扰：每用户每门店每天最多 {@value #MAX_PUSH_PER_STORE_PER_DAY} 条、同类型当日去重、
 * 仅推已绑定 WxPusher 的用户；放单边沿检测在进程重启后的第一轮只建基线不推送，
 * 避免重启把历史状态当"新放单"轰炸。
 * <p>
 * 第一版只覆盖小蚕满减收藏（库存快照只有拉小蚕池时落库，歪麦/晓晓没有连续观测数据，
 * 与放单预测任务 {@link RestockPredictTask} 的限制一致）。
 */
@Slf4j
@Component
public class FavoriteGuardTask {

    /** 净实付 ≤ 该值（元）判定为低价机会 */
    static final BigDecimal LOW_PAY_THRESHOLD = BigDecimal.valueOf(5);

    /** 每用户每门店每天的推送上限（防骚扰） */
    static final int MAX_PUSH_PER_STORE_PER_DAY = 3;

    /** 同一门店两次放单（RESTOCK）提醒之间的最小冷却分钟数（防退单引起的 +1 抖动刷屏，同时允许午/晚多波次补货提醒） */
    static final long RESTOCK_COOLDOWN_MINUTES = 25;

    /** 每分钟最多补查两家，优先照顾最久没有补查的店。 */
    private static final int MAX_PROBES_PER_ROUND = 2;

    @Resource
    private FavoriteStoreMapper favoriteStoreMapper;
    @Resource
    private RefreshSettings settings;
    @Resource
    private OfferRefreshTask refresh;
    @Resource
    private UserService userService;
    @Resource
    private SptService sptService;
    @Resource
    private MessageBatchRecordService messageBatchRecordService;
    @Resource
    private io.github.xiaocan.service.LocationService locationService;
    @Resource
    private io.github.xiaocan.service.XiaoChanService xiaoChanService;

    /** 上一轮门店状态按用户、地址、平台、门店隔离。 */
    private final Map<String, StoreState> prevStates = new ConcurrentHashMap<>();

    /** 当日状态类推送去重：userId|uniqId|type -> 已推送日期 */
    private final Map<String, LocalDate> pushedToday = new ConcurrentHashMap<>();

    /** 最近一次放单边沿推送时间：userId|uniqId -> 推送时刻（允许一日内午/晚多波次放单提醒） */
    private final Map<String, LocalDateTime> lastRestockPushAt = new ConcurrentHashMap<>();

    /** 当日每用户每门店推送计数：userId|uniqId|date -> 次数 */
    private final Map<String, Integer> pushCountToday = new ConcurrentHashMap<>();

    /** 与上一轮状态使用相同的隔离范围。 */
    private final Map<String, Long> lastProbedAt = new ConcurrentHashMap<>();

    /**
     * 门店某一时刻的快照状态（按 uniqId 聚合该时刻的全部活动行）。
     * 满减档位固定为「满X返Y」。
     */
    public record StoreState(int totalLeft, BigDecimal minNetPay, String bestSkuName, String name) {
        public static final StoreState EMPTY = new StoreState(0, null, null, null);
    }

    /** 每分钟第 45 秒触发：监控任务(0秒)、放单预测(30秒)之后错峰，读库避开它们的拉池高峰 */
    @Scheduled(cron = "45 * * * * ?")
    public void start() {
        try {
            List<FavoriteStoreEntity> favorites = favoriteStoreMapper.selectList(
                    new LambdaQueryWrapper<FavoriteStoreEntity>()
                            .eq(FavoriteStoreEntity::getStoreType, StoreTypeEnum.XC_MANJIAN));
            if (favorites.isEmpty()) {
                return;
            }
            check(favorites,LocalDateTime.now());
        } catch (Exception e) {
            log.error("执行收藏护航定时任务异常", e);
        }
    }

    private String key(FavoriteStoreEntity f) {
        return f.getUserId()+"|"+f.getLocationId()+"|"+f.getType()+"|"+f.getUniqId();
    }

    void check(List<FavoriteStoreEntity> favorites, LocalDateTime at) {
        long now = at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();
        var windows = refresh.windows().stream().filter(rule -> RefreshSettings.inWindow(rule,at)).toList();
        var order = new ArrayList<>(favorites);
        order.sort(Comparator.comparingLong(f -> lastProbedAt.getOrDefault(key(f),0L)));
        Set<String> seen = new HashSet<>();
        Map<Long,LocationEntity> addresses = new HashMap<>();
        int probes = 0;
        for (var fav : order) {
            if (fav.getUserId() == null || fav.getLocationId() == null || StringUtils.isBlank(fav.getUniqId())
                    || fav.getStoreType()!=StoreTypeEnum.XC_MANJIAN || !seen.add(key(fav))) continue;
            try {
                var loc = addresses.computeIfAbsent(fav.getLocationId(),id -> locationService.getById(id));
                if (loc == null || !fav.getUserId().equals(loc.getUserId()) || loc.getCityCode() == null
                        || StringUtils.isAnyBlank(loc.getLongitude(),loc.getLatitude())) continue;
                String scope = key(fav);
                var rows = xiaoChanService.confirmedShop(loc,fav.getUniqId(),fav.getType());
                long confirmed = rows.stream().filter(s -> !s.isHistorical() && s.getObservedAt()!=null)
                        .mapToLong(StoreInfo::getObservedAt).max().orElse(0L);
                var mode = settings.mode(loc.getId());
                long cooldown = mode.plan(at.toLocalTime()).favoriteMinutes()*60_000L;
                boolean enabled = mode != RefreshSettings.Mode.OFF && windows.stream().anyMatch(w ->
                        w.getLocationId().equals(loc.getId()) && w.getUserId().equals(loc.getUserId()));
                if (enabled && probes < MAX_PROBES_PER_ROUND && StringUtils.isNotBlank(fav.getName())
                        && now - Math.max(confirmed,lastProbedAt.getOrDefault(scope,0L)) >= cooldown
                        && !XiaochanHttp.isBlocked(XiaochanHttp.METHOD_SEARCH)
                        && !XiaochanHttp.isBlocked(XiaochanHttp.METHOD_LIST)) {
                    lastProbedAt.put(scope,now);
                    probes++;
                    try {
                        xiaoChanService.searchList(fav.getName().trim(),loc.getCityCode(),loc.getLongitude(),loc.getLatitude(),loc.getId());
                    } finally {
                        xiaoChanService.consumeQuerySource();
                    }
                    rows = xiaoChanService.confirmedShop(loc,fav.getUniqId(),fav.getType());
                }
                StoreState current = currentState(fav.getUniqId(),fav.getType(),rows,at.toLocalTime());
                // 查询中断、冷启动或本轮没找到该店，都不能当成一次库存归零。
                if (current == null) {
                    prevStates.remove(scope);
                    continue;
                }
                var previous = prevStates.put(scope,current);
                guardOne(fav.getUserId(),fav.getUniqId(),fav.getName(),previous,current,at.toLocalDate());
            } catch (Exception error) {
                log.warn("收藏更新未完成 ({})",error.getClass().getSimpleName());
            }
        }
        lastProbedAt.keySet().retainAll(seen);
        prevStates.keySet().retainAll(seen);
    }

    /**
     * 单个用户单店的护航判定。优先级：免单 > 低价 > 放单，一轮最多推一条。
     * <p>
     * 修复说明：
     * 1. 若上午已推送过 FREE / CHEAP 状态提醒，随后门店抢光归零并在午间/晚间重新补货（{@link #isRestockEdge}），
     *    自动降级为 RESTOCK 边沿提醒，避免因 FREE/CHEAP 当日去重把后续真正的补货放单吞掉；
     * 2. RESTOCK 采用 {@value #RESTOCK_COOLDOWN_MINUTES} 分钟冷却 + 每日总上限 {@value #MAX_PUSH_PER_STORE_PER_DAY} 次，
     *    支持午间、晚间多波次放单提醒；
     * 3. pushCountToday 键绑定当天日期，跨日自动归零，避免次日被永久锁死。
     *
     * @return 是否发生了推送
     */
    public boolean guardOne(Integer userId, String uniqId, String fallbackName,
                            StoreState prev, StoreState cur, LocalDate today) {
        String kind = evaluateKind(prev, cur);
        if (kind == null) {
            return false;
        }
        String todaySuffix = "|" + today;
        String countKey = userId + "|" + uniqId + todaySuffix;
        if (pushCountToday.getOrDefault(countKey, 0) >= MAX_PUSH_PER_STORE_PER_DAY) {
            return false;
        }

        String dedupeKey = userId + "|" + uniqId + "|" + kind;
        if (!"RESTOCK".equals(kind) && Objects.equals(pushedToday.get(dedupeKey), today)) {
            // 当日已推过 FREE/CHEAP 状态提醒，但本轮恰逢 0 -> >0 补货边沿时，转为 RESTOCK 放单提醒
            if (isRestockEdge(prev, cur)) {
                kind = "RESTOCK";
                dedupeKey = userId + "|" + uniqId + "|RESTOCK";
            } else {
                return false;
            }
        }

        if ("RESTOCK".equals(kind)) {
            String restockKey = userId + "|" + uniqId;
            LocalDateTime lastPush = lastRestockPushAt.get(restockKey);
            LocalDateTime now = LocalDateTime.now();
            if (lastPush != null && java.time.Duration.between(lastPush, now).toMinutes() < RESTOCK_COOLDOWN_MINUTES) {
                return false;
            }
            lastRestockPushAt.put(restockKey, now);
        } else {
            pushedToday.put(dedupeKey, today);
        }

        String storeName = cur.name() != null ? cur.name() : fallbackName;
        push(userId, kind, storeName, cur);
        pushCountToday.put(countKey, pushCountToday.getOrDefault(countKey, 0) + 1);
        // 惰性清理过期去重项，防止 Map 随日期无限堆积
        pushedToday.values().removeIf(d -> !today.equals(d));
        pushCountToday.keySet().removeIf(k -> !k.endsWith(todaySuffix));
        return true;
    }

    /** 是否为从无可抢到有可抢的放单边沿（prev == null 重启首轮不算） */
    public static boolean isRestockEdge(StoreState prev, StoreState cur) {
        return cur != null && cur.totalLeft() > 0 && prev != null && prev.totalLeft() <= 0;
    }

    /**
     * 护航判定（纯函数，供单测锁定口径）。
     * 低价/免单是状态检测（有名额 + 净付达标即推，首轮也能推）；
     * 放单是边沿检测（上一轮无可抢 -> 本轮有可抢），prev == null（重启首轮）只建基线不推放单。
     *
     * @return FREE / CHEAP / RESTOCK，无命中返回 null
     */
    public static String evaluateKind(StoreState prev, StoreState cur) {
        boolean hasStock = cur != null && cur.totalLeft() > 0;
        // 状态类：有名额时的低价/免单机会
        if (hasStock && cur.minNetPay() != null) {
            if (cur.minNetPay().compareTo(BigDecimal.ZERO) <= 0) {
                return "FREE";
            }
            if (cur.minNetPay().compareTo(LOW_PAY_THRESHOLD) <= 0) {
                return "CHEAP";
            }
        }
        // 边沿类：从无可抢到有可抢
        if (isRestockEdge(prev, cur)) {
            return "RESTOCK";
        }
        return null;
    }

    static StoreState currentState(String id, Integer platform, List<StoreInfo> rows, java.time.LocalTime now) {
        int left = 0;
        String name = null, label = null;
        BigDecimal best = null;
        boolean confirmed = false;
        for (var row : rows) {
            if (row.isHistorical() || !id.equals(row.getUniqId()) || row.getStoreTypeEnum()!=StoreTypeEnum.XC_MANJIAN
                    || platform != null && !platform.equals(row.getType()) || row.getLeftNumber()==null
                    || row.getDistance()==null || row.getDistance()<0 || row.getDistance()>4500
                    || !StackRebateCalculator.isCurrentTimeInRange(row.getStartTime(),row.getEndTime(),now)) continue;
            confirmed = true;
            name = row.getName();
            if (row.getLeftNumber() <= 0) continue;
            left += row.getLeftNumber();
            if (row.getPrice()==null || row.getRebatePrice()==null) continue;
            var net = row.getPrice().subtract(row.getRebatePrice());
            if (best==null || net.compareTo(best)<0) {
                best=net;
                label="满"+row.getPrice().stripTrailingZeros().toPlainString()+"返"+row.getRebatePrice().stripTrailingZeros().toPlainString();
            }
        }
        return confirmed ? new StoreState(left,best,label,name) : null;
    }

    private void push(Integer userId, String kind, String storeName, StoreState state) {
        UserEntity user = userService.getById(userId);
        if (user == null) {
            log.warn("收藏护航推送跳过：用户不存在 userId: {}", userId);
            return;
        }
        String spt = StringUtils.isNotBlank(user.getSpt()) ? user.getSpt() : SptService.PLACEHOLDER_SPT;

        String sku = state.bestSkuName() != null ? state.bestSkuName() : "满减活动";
        String title;
        String summary;
        switch (kind) {
            case "FREE" -> {
                title = "🔥 0元免单机会";
                summary = "🔥 " + storeName + " 出现0元免单机会";
            }
            case "CHEAP" -> {
                title = "💰 低价机会（净付 " + state.minNetPay().stripTrailingZeros().toPlainString() + " 元）";
                summary = "💰 " + storeName + " 低价 " + state.minNetPay().stripTrailingZeros().toPlainString() + " 元";
            }
            default -> {
                title = "🟢 放单了";
                summary = "🟢 " + storeName + " 放单了，余 " + state.totalLeft() + " 份";
            }
        }

        StringBuilder body = new StringBuilder();
        body.append("<div style=\"border:1px solid #e5e7eb;border-radius:12px;padding:16px;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;\">");
        body.append("<div style=\"font-size:16px;font-weight:700;color:#1d1d1f;margin-bottom:8px;\">").append(title).append("</div>");
        body.append("<div style=\"font-size:14px;color:#1d1d1f;line-height:1.8;\">");
        body.append("你收藏的门店 <b>").append(storeName).append("</b><br/>");
        body.append("活动：<b>").append(sku).append("</b>");
        if (state.totalLeft() > 0) {
            body.append("，剩余名额 <b>").append(state.totalLeft()).append("</b> 份");
        }
        body.append("<br/>发现时间：").append(java.time.LocalTime.now().withSecond(0).format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")));
        body.append("</div>");
        body.append("<div style=\"margin-top:10px;font-size:12px;color:#86868b;\">收藏护航自动提醒 · 比例返现类请先报名再下单</div>");
        body.append("</div>");

        if (!SptService.isBound(spt)) {
            String reason = "用户未绑定微信推送令牌（spt=" + spt + "），收藏护航无法送达";
            log.warn("收藏护航推送跳过 userId: {}, 原因: {}", userId, reason);
            Long recordId = messageBatchRecordService.recordBatch(user.getId(), "", spt);
            messageBatchRecordService.markSendResult(recordId, false, reason);
            return;
        }

        Long recordId = messageBatchRecordService.recordBatch(user.getId(), "", spt);
        try {
            sptService.sendMessage(spt, body.toString(), summary);
            messageBatchRecordService.markSendResult(recordId, true, null);
            log.info("收藏护航已推送 userId: {}, 门店: {}, 类型: {}", userId, storeName, kind);
        } catch (Exception e) {
            messageBatchRecordService.markSendResult(recordId, false, e.getMessage());
            throw e;
        }
    }
}
