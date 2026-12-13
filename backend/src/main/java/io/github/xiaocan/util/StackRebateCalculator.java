package io.github.xiaocan.util;

import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.vo.StackRebateVO;
import org.apache.commons.lang3.StringUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 叠加套利算钱核心（纯函数，无 IO、无 Spring 依赖）。
 * <p>
 * 从 {@code StoreCompareServiceImpl.findStackRebateOpportunities} 中原样抽出：
 * 给定一家满减门店与一家比例返门店，产出该组合的收益计算（比例换算、限额封顶、
 * 叠加总返、净成本、0 元免单判定与文案）。这是全项目最"错一分钱就白跑"的逻辑，
 * 抽成纯函数是为了能用单测锁死口径（{@code StackRebateCalculatorTest}）。
 * <p>
 * 口径备忘（改动必须同步测试）：
 * <ul>
 *   <li>比例返传 37.5 视为 37.5%，传 0.375 也视为 37.5%（≥1 按百分数、&lt;1 按小数）。</li>
 *   <li>预计比例返 = min(实付门槛 × 比例小数, 最高限额)；限额 ≤0 视为不封顶(9999)。</li>
 *   <li>净成本 = 实付门槛 − (满返 + 实际比例返)，四舍五入到分。</li>
 *   <li>净成本 ≤ 0 即 0 元免单；&lt; 0 为"倒赚"。</li>
 *   <li>闪购（淘宝闪购/美团闪购等即时零售）与美团常规餐饮外卖/美团赏金互斥，严禁跨业务线叠加。</li>
 *   <li>叠加两侧平台类型必须一致（美团只能与美团叠加，饿了么只能与饿了么叠加）。</li>
 * </ul>
 */
public final class StackRebateCalculator {

    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm");

    /** 限额缺省值：比例返无封顶（或封顶 ≤0）时使用，实际不可能触顶 */
    private static final BigDecimal DEFAULT_MAX_REBATE = BigDecimal.valueOf(9999);

    private StackRebateCalculator() {
    }

    /**
     * 判断门店/活动是否属于闪购（淘宝闪购、美团闪购、即时零售等）。
     * 闪购业务线与常规餐饮外卖 / 美团赏金不可跨界叠加。
     */
    public static boolean isFlashPurchase(StoreInfo store) {
        if (store == null) {
            return false;
        }
        Integer type = store.getType();
        if (type != null && (type == 4 || type == 5)) {
            return true;
        }
        String name = store.getName();
        if (name != null && (name.contains("闪购") || name.contains("淘宝闪购") || name.contains("美团闪购")
                || name.contains("即时零售") || name.contains("淘鲜达"))) {
            return true;
        }
        String cat = store.getStoreCategory();
        if (cat != null && (cat.contains("闪购") || cat.contains("淘宝"))) {
            return true;
        }
        String plat = store.getPlatformName();
        if (plat != null && (plat.contains("闪购") || plat.contains("淘宝"))) {
            return true;
        }
        String cond = store.getRebateConditionStr();
        if (cond != null && (cond.contains("闪购") || cond.contains("淘宝"))) {
            return true;
        }
        return false;
    }

    /**
     * 判断满减门店与比例返门店是否满足叠加套利资格：
     * 1. 闪购活动（淘宝闪购/美团闪购等即时零售）与常规餐饮外卖/美团赏金互斥，严禁跨业务线叠加。
     * 2. 两侧平台类型必须一致（美团只能与美团叠加，饿了么只能与饿了么叠加）。
     */
    public static boolean isStackable(StoreInfo xcStore, StoreInfo ratioStore) {
        if (xcStore == null || ratioStore == null) {
            return false;
        }
        // 闪购互斥：任意一方是闪购，禁止叠加套利
        if (isFlashPurchase(xcStore) || isFlashPurchase(ratioStore)) {
            return false;
        }
        // 平台一致性校验：两边类型若已知且不同，禁止跨平台叠加
        if (xcStore.getType() != null && ratioStore.getType() != null
                && !Objects.equals(xcStore.getType(), ratioStore.getType())) {
            return false;
        }
        return true;
    }

    /**
     * 计算一个「满减 × 比例返」组合的叠加收益。
     *
     * @param xcStore    满减侧门店（price/rebatePrice 必须已就绪，调用方保证）
     * @param ratioStore 比例返侧门店（rebateRatio ≤0 或为 null 时返回 null，调用方可跳过）
     * @param now        当前时间（时段判断用，便于测试注入）
     * @return 叠加收益 VO；比例返无有效比例或不可叠加时返回 null
     */
    public static StackRebateVO buildOpportunity(StoreInfo xcStore, StoreInfo ratioStore, LocalTime now) {
        if (ratioStore == null || ratioStore.getRebateRatio() == null
                || ratioStore.getRebateRatio().compareTo(BigDecimal.ZERO) <= 0) {
            return null;
        }
        if (!isStackable(xcStore, ratioStore)) {
            return null;
        }
        BigDecimal fullPrice = xcStore.getPrice();
        BigDecimal xcRebate = xcStore.getRebatePrice();
        if (fullPrice == null || fullPrice.compareTo(BigDecimal.ZERO) <= 0 || xcRebate == null) {
            return null;
        }

        // 比例口径：≥1 视为百分数（37.5 → 0.375），<1 视为小数（0.375 → 0.375）
        BigDecimal rawRatio = ratioStore.getRebateRatio();
        BigDecimal ratioDecimal;
        BigDecimal displayPercent;
        if (rawRatio.compareTo(BigDecimal.ONE) >= 0) {
            ratioDecimal = rawRatio.movePointLeft(2);
            displayPercent = rawRatio.stripTrailingZeros();
        } else {
            ratioDecimal = rawRatio;
            displayPercent = rawRatio.movePointRight(2).stripTrailingZeros();
        }

        BigDecimal maxRebate = ratioStore.getRebateMax() != null && ratioStore.getRebateMax().compareTo(BigDecimal.ZERO) > 0
                ? ratioStore.getRebateMax() : DEFAULT_MAX_REBATE;

        // 预计比例返金额 = min(实付门槛 * 返现比例小数, 最高限额)
        BigDecimal calculatedRatioRebate = fullPrice.multiply(ratioDecimal).setScale(2, RoundingMode.HALF_UP);
        BigDecimal ratioActualRebate = calculatedRatioRebate.min(maxRebate);

        // 叠加总返利 = 小蚕满返 + 比例返；净成本 = 实付要求 - 叠加总返利
        BigDecimal totalRebate = xcRebate.add(ratioActualRebate);
        BigDecimal netCost = fullPrice.subtract(totalRebate).setScale(2, RoundingMode.HALF_UP);

        boolean isFreeMeal = netCost.compareTo(BigDecimal.ZERO) <= 0;
        BigDecimal profit = isFreeMeal ? netCost.abs() : BigDecimal.ZERO;

        String badgeText;
        if (isFreeMeal) {
            if (profit.compareTo(BigDecimal.ZERO) > 0) {
                badgeText = "🔥 0元免单并倒赚 " + profit.stripTrailingZeros().toPlainString() + " 元";
            } else {
                badgeText = "🎉 0元免单吃大餐";
            }
        } else {
            badgeText = "✨ 实付仅需 " + netCost.stripTrailingZeros().toPlainString() + " 元 (双重返现省" + totalRebate.stripTrailingZeros().toPlainString() + "元)";
        }

        // 抢单时段解析
        String xcStart = xcStore.getStartTime();
        String xcEnd = xcStore.getEndTime();
        String xcTimeRange = (StringUtils.isNotBlank(xcStart) && StringUtils.isNotBlank(xcEnd))
                ? xcStart + "-" + xcEnd : "全天";

        String ratioStart = ratioStore.getStartTime();
        String ratioEnd = ratioStore.getEndTime();
        String ratioTimeRange = (StringUtils.isNotBlank(ratioStart) && StringUtils.isNotBlank(ratioEnd))
                ? ratioStart + "-" + ratioEnd : "全天";

        String commonTimeRange = calculateCommonTimeRange(xcStart, xcEnd, ratioStart, ratioEnd);
        boolean xcInTime = isCurrentTimeInRange(xcStart, xcEnd, now);
        boolean ratioInTime = isCurrentTimeInRange(ratioStart, ratioEnd, now);
        boolean bothInTime = xcInTime && ratioInTime;

        // 缺失名额不证明仍有库存，不能用于可抢筛选或提醒。
        boolean bothAvailable = (xcStore.getLeftNumber() != null && xcStore.getLeftNumber() > 0)
                && (ratioStore.getLeftNumber() != null && ratioStore.getLeftNumber() > 0);

        return StackRebateVO.builder()
                .storeName(xcStore.getName())
                .icon(StringUtils.isNotBlank(xcStore.getIcon()) ? xcStore.getIcon() : ratioStore.getIcon())
                .distanceStr(StringUtils.isNotBlank(xcStore.getDistanceStr()) ? xcStore.getDistanceStr() : ratioStore.getDistanceStr())
                .xiaochanStore(xcStore)
                .ratioStore(ratioStore)
                .ratioPlatformName(ratioStore.getStoreCategory() != null ? ratioStore.getStoreCategory() : "美团赏金")
                .fullPayPrice(fullPrice)
                .xcRebatePrice(xcRebate)
                .rebateRatio(displayPercent)
                .rebateMax(ratioStore.getRebateMax())
                .ratioActualRebate(ratioActualRebate)
                .totalRebate(totalRebate)
                .netCost(netCost)
                .isFreeMeal(isFreeMeal)
                .profit(profit)
                .badgeText(badgeText)
                .bothAvailable(bothAvailable)
                .xcTimeRange(xcTimeRange)
                .ratioTimeRange(ratioTimeRange)
                .commonTimeRange(commonTimeRange)
                .xcInTime(xcInTime)
                .ratioInTime(ratioInTime)
                .bothInTime(bothInTime)
                .build();
    }

    /**
     * 生成该组合的多平台比价候选条目。
     */
    public static StackRebateVO.RatioCandidate buildRatioCandidate(StackRebateVO vo) {
        return StackRebateVO.RatioCandidate.builder()
                .platformName(vo.getRatioStore() != null && vo.getRatioStore().getStoreCategory() != null
                        ? vo.getRatioStore().getStoreCategory() : "美团赏金")
                .rebateRatio(vo.getRebateRatio())
                .rebateMax(vo.getRebateMax())
                .actualRebate(vo.getRatioActualRebate())
                .netCost(vo.getNetCost())
                .available(Boolean.TRUE.equals(vo.getBothAvailable()) && Boolean.TRUE.equals(vo.getBothInTime()))
                .isBest(false)
                .build();
    }

    /**
     * 按「可抢优先，再比净成本，最后比实际比例返金额」判断 candidate 是否比 current 更优。
     */
    public static boolean isBetterChoice(StackRebateVO candidate, StackRebateVO current) {
        boolean candGrabbable = Boolean.TRUE.equals(candidate.getBothAvailable()) && Boolean.TRUE.equals(candidate.getBothInTime());
        boolean curGrabbable = Boolean.TRUE.equals(current.getBothAvailable()) && Boolean.TRUE.equals(current.getBothInTime());
        if (candGrabbable != curGrabbable) {
            return candGrabbable;
        }
        int costComp = candidate.getNetCost().compareTo(current.getNetCost());
        if (costComp != 0) {
            return costComp < 0;
        }
        BigDecimal candRatio = candidate.getRatioActualRebate() != null ? candidate.getRatioActualRebate() : BigDecimal.ZERO;
        BigDecimal curRatio = current.getRatioActualRebate() != null ? current.getRatioActualRebate() : BigDecimal.ZERO;
        return candRatio.compareTo(curRatio) > 0;
    }

    /**
     * 按平台名称合并比价候选（每平台保留净成本最低一条，升序排列），
     * 并给与最优组合同平台且净成本相同的那条打上 isBest；找不到时兜底标第一条。
     */
    public static List<StackRebateVO.RatioCandidate> mergeCandidatesPerPlatform(
            List<StackRebateVO.RatioCandidate> candidates, StackRebateVO best) {
        Map<String, StackRebateVO.RatioCandidate> platMap = new LinkedHashMap<>();
        candidates.sort(Comparator.comparing(StackRebateVO.RatioCandidate::getNetCost));
        for (StackRebateVO.RatioCandidate c : candidates) {
            platMap.putIfAbsent(c.getPlatformName(), c);
        }
        List<StackRebateVO.RatioCandidate> distinctCandidates = new ArrayList<>(platMap.values());
        distinctCandidates.sort(Comparator.comparing(StackRebateVO.RatioCandidate::getNetCost));

        boolean markedBest = false;
        for (StackRebateVO.RatioCandidate c : distinctCandidates) {
            if (c.getPlatformName().equals(best.getRatioPlatformName()) && c.getNetCost().compareTo(best.getNetCost()) == 0) {
                c.setIsBest(true);
                markedBest = true;
                break;
            }
        }
        if (!markedBest && !distinctCandidates.isEmpty()) {
            distinctCandidates.get(0).setIsBest(true);
        }
        return distinctCandidates;
    }

    /**
     * 两个时段的公共部分（按字符串比较 HH:mm；无重叠返回"时段无重叠"）。
     */
    public static String calculateCommonTimeRange(String start1, String end1, String start2, String end2) {
        if (StringUtils.isBlank(start1) || StringUtils.isBlank(end1)) {
            return StringUtils.isNotBlank(start2) && StringUtils.isNotBlank(end2) ? start2 + "-" + end2 : "全天";
        }
        if (StringUtils.isBlank(start2) || StringUtils.isBlank(end2)) {
            return start1 + "-" + end1;
        }
        String s1 = start1.trim();
        String e1 = end1.trim();
        String s2 = start2.trim();
        String e2 = end2.trim();
        String commonStart = s1.compareTo(s2) >= 0 ? s1 : s2;
        String commonEnd = e1.compareTo(e2) <= 0 ? e1 : e2;
        if (commonStart.compareTo(commonEnd) <= 0) {
            return commonStart + "-" + commonEnd;
        }
        return "时段无重叠";
    }

    /**
     * 当前时间是否落在时段内；空时段视为全天；支持跨日时段（如 22:00-02:00）。
     * 与 XiaoChanServiceImpl.isInActiveTime 的口径保持一致。
     * <p>
     * <b>关于解析失败：</b>旧实现 catch 后直接 {@code return true}（视为全天命中），本意是
     * "脏数据不误杀"，实际后果是任何时段约束都形同虚设。真实触发场景是
     * {@code StackRebateTask} 把已经成型的范围串 {@code "10:00-23:59"} 写进了
     * {@code startTime} 字段，于是每次解析都失败、每次都判"在时段内"，
     * 连"已过抢单时段"的门店也会照常参与推荐与推送。
     * <p>
     * 现在的口径：
     * <ul>
     *   <li>单侧为空 → 该侧视为无约束（保持原行为）；</li>
     *   <li>两侧都空 → 全天命中；</li>
     *   <li>能解析 → 按真实时段判断；</li>
     *   <li>解析失败 → <b>判定为不在时段内</b>（宁可少推，不可推错）。</li>
     * </ul>
     * 同时兼容"范围串被误填进单侧"的历史脏数据：{@code start="10:00-23:59"} 会被
     * 拆回 {@code 10:00} 与 {@code 23:59}，尽量把老数据判对而不是一律判死。
     */
    public static boolean isCurrentTimeInRange(String start, String end, LocalTime now) {
        if (StringUtils.isBlank(start) && StringUtils.isBlank(end)) {
            return true;
        }
        if (StringUtils.isBlank(start) || StringUtils.isBlank(end)) {
            return true;
        }
        // 兼容历史脏数据：一侧被写成了完整的范围串，拆开后重新判断
        String[] reparsed = splitRangeString(start, end);
        String s1 = reparsed[0];
        String s2 = reparsed[1];
        if (s1 == null || s2 == null) {
            return false;
        }
        try {
            LocalTime s = LocalTime.parse(s1, TIME_FORMATTER);
            LocalTime e = "24:00".equals(s2) ? LocalTime.MAX : LocalTime.parse(s2, TIME_FORMATTER);
            if (e.isBefore(s)) {
                return !now.isBefore(s) || !now.isAfter(e);
            }
            return !now.isBefore(s) && !now.isAfter(e);
        } catch (Exception ex) {
            return false;
        }
    }

    /**
     * 当 start / end 之一被误写成 {@code "HH:mm-HH:mm"} 范围串时，还原成真正的起止两个值。
     * <p>
     * {@code StackRebateTask} 曾把 {@code "10:00-23:59"} 写进 {@code startTime}、
     * 把 {@code "10:00-23:59-00:00-23:59"} 写进 {@code endTime}（范围串再拼接一次），
     * 数据库里至今仍有这类行。
     *
     * @return 长度为 2 的数组；无法还原时返回 {@code {null, null}}
     */
    public static String[] splitRangeString(String start, String end) {
        String s = start == null ? null : start.trim();
        String e = end == null ? null : end.trim();
        boolean sSingle = isSingleTime(s);
        boolean eSingle = isSingleTime(e);
        boolean sRange = !sSingle && isRangeString(s);
        boolean eRange = !eSingle && isRangeString(e);

        // 两侧都是合法单值 → 直接用
        if (sSingle && eSingle) {
            return new String[]{s, e};
        }
        // 两侧都是范围串（历史脏数据的典型形态：start 存小蚕时段、end 存共同时段）：
        // 必须取两者的<b>交集</b>，才是真正能下单的窗口。
        // 只取其中一个会把"已过时段"判成"仍在时段内"，等于没修。
        if (sRange && eRange) {
            String[] a = splitFirstRange(s);
            String[] b = splitFirstRange(e);
            if (a[0] == null || b[0] == null) {
                return new String[]{null, null};
            }
            return intersect(a[0], a[1], b[0], b[1]);
        }
        // 只有一侧是范围串 → 用该范围
        if (sRange) {
            return splitFirstRange(s);
        }
        if (eRange) {
            return splitFirstRange(e);
        }
        return new String[]{null, null};
    }

    /**
     * 求两个 HH:mm 时段区间的交集。
     *
     * @return 交集起止；无交集或无法解析时返回 {@code {null, null}}
     */
    private static String[] intersect(String s1, String e1, String s2, String e2) {
        try {
            LocalTime a1 = TIME_FORMATTER.parse(s1, LocalTime::from);
            LocalTime a2 = toEnd(e1);
            LocalTime b1 = TIME_FORMATTER.parse(s2, LocalTime::from);
            LocalTime b2 = toEnd(e2);
            // 任一侧为跨日时段时不在这里做交集（语义复杂），交给原始判断
            if (a2.isBefore(a1) || b2.isBefore(b1)) {
                return new String[]{null, null};
            }
            LocalTime from = a1.isAfter(b1) ? a1 : b1;
            LocalTime to = a2.isBefore(b2) ? a2 : b2;
            if (to.isBefore(from)) {
                return new String[]{null, null};
            }
            return new String[]{TIME_FORMATTER.format(from), "24:00".equals(e1) || "24:00".equals(e2)
                    ? "24:00" : TIME_FORMATTER.format(to)};
        } catch (Exception ex) {
            return new String[]{null, null};
        }
    }

    private static LocalTime toEnd(String v) {
        return "24:00".equals(v) ? LocalTime.MAX : TIME_FORMATTER.parse(v, LocalTime::from);
    }

    /** 是否为合法的单个 HH:mm（含 24:00） */
    private static boolean isSingleTime(String v) {
        if (StringUtils.isBlank(v)) {
            return false;
        }
        if ("24:00".equals(v)) {
            return true;
        }
        return v.matches("\\d{1,2}:\\d{2}");
    }

    /** 是否为 "HH:mm-HH:mm" 或多段拼接的形式 */
    private static boolean isRangeString(String v) {
        if (StringUtils.isBlank(v) || v.indexOf('-') < 0) {
            return false;
        }
        String[] parts = v.split("-");
        for (String p : parts) {
            if (!p.trim().matches("\\d{1,2}:\\d{2}")) {
                return false;
            }
        }
        return parts.length >= 2;
    }

    /** 从范围串里取第一段与第二段（"A-B" / "A-B-C-D" 都取 A 与 B 作为起止） */
    private static String[] splitFirstRange(String v) {
        String[] parts = v.split("-");
        if (parts.length < 2) {
            return new String[]{null, null};
        }
        String a = parts[0].trim();
        // "A-B-C-D" 形态：B 是 A 的结束，也是 C 的开始，取 B 作为结束更贴近原始语义
        String b = parts[1].trim();
        return new String[]{a, b};
    }

    /**
     * 把 {@code StackRebateVO} 上的范围串拆成真正的 start / end 两个单值。
     * <p>
     * 供 {@code StackRebateTask} 落库与推送文案使用，避免把范围串写进时间字段。
     *
     * @return 长度为 2 的数组，无法拆分时返回 {@code {"全天", "全天"}}
     */
    public static String[] splitTimeRange(String range) {
        if (StringUtils.isBlank(range) || "全天".equals(range.trim())) {
            return new String[]{"全天", "全天"};
        }
        String[] parts = splitFirstRange(range.trim());
        if (parts[0] == null) {
            return new String[]{"全天", "全天"};
        }
        // 收尾统一补零，"9:00" -> "09:00"，便于入库后仍能被解析
        return new String[]{normalizeClock(parts[0]), normalizeClock(parts[1])};
    }

    /** "9:00" -> "09:00"；非法值原样返回 */
    private static String normalizeClock(String v) {
        if (StringUtils.isBlank(v)) {
            return v;
        }
        if ("24:00".equals(v)) {
            return v;
        }
        String[] hm = v.split(":");
        if (hm.length != 2) {
            return v;
        }
        try {
            String h = String.valueOf(Integer.parseInt(hm[0].trim()));
            if (h.length() == 1) {
                h = "0" + h;
            }
            return h + ":" + hm[1].trim();
        } catch (Exception e) {
            return v;
        }
    }
}
