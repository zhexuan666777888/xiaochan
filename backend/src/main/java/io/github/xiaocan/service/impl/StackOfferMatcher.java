package io.github.xiaocan.service.impl;

import io.github.xiaocan.model.StoreActivityKey;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.dto.StoreCompareQueryDTO;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.StackRebateVO;
import io.github.xiaocan.util.StackRebateCalculator;
import io.github.xiaocan.util.StoreNameMatcher;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.BeanUtils;

import java.text.Normalizer;
import java.time.LocalTime;
import java.util.*;
import java.util.regex.Pattern;

import static io.github.xiaocan.model.enums.StoreTypeEnum.*;

/** 一次请求内做门店校验、配对和择优，不持有账号信息，不修改来源缓存。 */
final class StackOfferMatcher {
    private static final int MAX_DISTANCE = 4500;
    private static final Pattern PUNCTUATION = Pattern.compile("[\\p{P}\\p{Z}\\s·•]+");
    private static final Pattern SEARCH_PARTS = Pattern.compile("[\\s\\p{Z}()（）【】\\[\\]]+");
    // 只在能确定区县时检查行政区。大学城、农牧、科技学院是商圈，不是行政区。
    private static final String[] DISTRICTS = {
            "海陵", "高港", "姜堰", "泰兴", "靖江", "兴化",
            "惠山", "锡山", "梁溪", "滨湖", "新吴", "江阴", "宜兴",
            "江宁", "玄武", "秦淮", "鼓楼", "栖霞", "雨花台", "浦口", "六合",
            "姑苏", "虎丘", "吴中", "相城", "吴江", "常熟", "张家港", "昆山", "太仓",
            "武进", "新北", "天宁", "钟楼", "金坛", "溧阳",
            "徐州", "南京", "苏州", "洛阳", "武汉", "湘潭"
    };

    record Result(List<StackRebateVO> offers, int localFull, int localRatio, int recoveredDistances,
                  int matchedFullShops, int matchedRatioShops, int pairedShops) {}

    private record Shop(StoreInfo offer, String name, boolean historical) {}

    private final Integer city;
    private final StoreNameMatcher.LocalDistricts districts;
    private final StoreCompareQueryDTO query;
    private final List<String> keywords;
    private final LocalTime now;
    private final boolean requireAvailable;
    private final boolean requireUnavailable;
    private final boolean requireFree;

    StackOfferMatcher(Integer city, StoreNameMatcher.LocalDistricts districts, StoreCompareQueryDTO query, LocalTime now) {
        this.city = city;
        this.districts = districts;
        this.query = query;
        this.keywords = keywords(query.getKeyword());
        this.now = now;
        this.requireAvailable = Boolean.TRUE.equals(query.getOnlyAvailable())
                || "AVAILABLE".equalsIgnoreCase(query.getAvailabilityFilter());
        this.requireUnavailable = !requireAvailable && "UNAVAILABLE".equalsIgnoreCase(query.getAvailabilityFilter());
        this.requireFree = Boolean.TRUE.equals(query.getOnlyFreeMeal());
    }

    Result match(List<StoreInfo> liveFull, List<StoreInfo> liveRatio,
                 List<StoreInfo> pastFull, List<StoreInfo> pastRatio) {
        // 赏金列表有时整页缺少距离。同一次本地查询中，晓晓美团赏金使用相同的 POI 编号。
        // 仅允许编号、完整店名、外卖平台均一致的实时记录互证，不从历史/满减同名店猜距离。
        Map<String, StoreInfo> distances = new HashMap<>();
        Set<String> conflicts = new HashSet<>();
        for (StoreInfo s : liveRatio) {
            if (s.getStoreTypeEnum() != XX_MTSJ || !Integer.valueOf(1).equals(s.getType())
                    || !validDistance(s.getDistance()) || StringUtils.isBlank(s.getUniqId())
                    || StackRebateCalculator.isFlashPurchase(s)) continue;
            StoreInfo previous = distances.putIfAbsent(s.getUniqId(), s);
            if (previous != null && (!canonical(previous.getName()).equals(canonical(s.getName()))
                    || !previous.getDistance().equals(s.getDistance()))) {
                conflicts.add(s.getUniqId());
            }
        }
        conflicts.forEach(distances::remove);
        int recovered = 0;
        List<StoreInfo> resolvedRatio = new ArrayList<>();
        for (StoreInfo s : liveRatio) {
            StoreInfo ref = distances.get(s.getUniqId());
            if (s.getDistance() == null && StringUtils.isBlank(s.getDistanceStr()) && ref != null
                    && s.getStoreTypeEnum() == XC_MTSJ && Integer.valueOf(1).equals(s.getType())
                    && canonical(s.getName()).equals(canonical(ref.getName()))) {
                StoreInfo copy = new StoreInfo();
                BeanUtils.copyProperties(s, copy);
                copy.setDistance(ref.getDistance());
                resolvedRatio.add(copy);
                recovered++;
            } else {
                resolvedRatio.add(s);
            }
        }

        List<Shop> full = localOffers(liveFull, pastFull, true);
        List<Shop> ratios = localOffers(resolvedRatio, pastRatio, false);
        List<StackRebateVO> result = new ArrayList<>();
        Map<String, StackRebateVO> byShop = new LinkedHashMap<>();
        Set<String> paired = new HashSet<>();
        for (Shop base : full) {
            Map<String, StackRebateVO> byChannel = new LinkedHashMap<>();
            for (Shop ratio : ratios) {
                boolean historical = base.historical || ratio.historical;
                if (historical && (requireFree || requireAvailable)) continue;
                if (!keywords.isEmpty() && !keywords.stream().allMatch(k -> base.name.contains(k) || ratio.name.contains(k))) continue;
                if (!sameShop(base, ratio)) continue;
                var candidate = StackRebateCalculator.buildOpportunity(base.offer, ratio.offer, now);
                if (candidate == null) continue;
                if (historical) {
                    candidate.setHistorical(true);
                    candidate.setBothAvailable(false);
                } else {
                    paired.add(base.name);
                }
                if (requireFree && !candidate.getIsFreeMeal()) continue;
                if (requireAvailable && !available(candidate)) continue;
                if (requireUnavailable && available(candidate)) continue;
                // 两侧已按活动档位去重。列表逐条返回，屏蔽规则可检查每一对，前端再按店归组。
                if (query.isIncludeAllPlans()) {
                    result.add(candidate);
                    continue;
                }
                byChannel.merge(candidate.getRatioPlatformName(), candidate, StackOfferMatcher::better);
            }
            if (byChannel.isEmpty()) continue;
            StackRebateVO winner = byChannel.values().stream().reduce(StackOfferMatcher::better).orElseThrow();
            var alternatives = new ArrayList<StackRebateVO.RatioCandidate>();
            byChannel.values().forEach(vo -> alternatives.add(StackRebateCalculator.buildRatioCandidate(vo)));
            winner.setAllRatioCandidates(StackRebateCalculator.mergeCandidatesPerPlatform(alternatives, winner));
            byShop.merge(base.name, winner, StackOfferMatcher::better);
        }
        result.addAll(byShop.values());
        result.sort(Comparator.comparing((StackRebateVO vo) -> !available(vo))
                .thenComparing(StackRebateVO::isHistorical)
                .thenComparing(vo -> !vo.getIsFreeMeal())
                .thenComparing(vo -> !vo.getBothInTime())
                .thenComparing(vo -> !vo.getBothAvailable())
                .thenComparing(StackRebateVO::getNetCost)
                .thenComparing(StackRebateVO::getRatioActualRebate, Comparator.reverseOrder())
                .thenComparing(vo -> vo.getXiaochanStore().getDistance())
                .thenComparing(StackRebateVO::getStoreName));
        return new Result(result, liveCount(full), liveCount(ratios), recovered,
                matchedShops(full), matchedShops(ratios), paired.size());
    }

    private int matchedShops(List<Shop> offers) {
        return (int) offers.stream().filter(s -> !s.historical && keywords.stream().allMatch(s.name::contains))
                .map(Shop::name).distinct().count();
    }

    /** 只在用户输入明确店名、附近有相应比例返却没配上同店时，才需要补查满减。 */
    String missingFullKeyword(Result result) {
        if (result.pairedShops > 0 || result.matchedRatioShops == 0 || keywords.isEmpty()) return null;
        String raw = StringUtils.trimToEmpty(query.getKeyword());
        String first = SEARCH_PARTS.split(raw, 2)[0];
        if (first.length() < 2 || first.length() > 60 || keywords.get(0).length() < 2) return null;
        return first;
    }

    static List<String> keywords(String text) {
        return Arrays.stream(SEARCH_PARTS.split(StringUtils.defaultString(text)))
                .map(StackOfferMatcher::canonical).filter(StringUtils::isNotBlank).toList();
    }

    static boolean containsKeyword(StoreInfo s, String keyword) {
        String name = canonical(s.getName());
        var terms = keywords(keyword);
        return !terms.isEmpty() && terms.stream().allMatch(name::contains);
    }

    private static int liveCount(List<Shop> offers) {
        return (int) offers.stream().filter(s -> !s.historical).count();
    }

    private List<Shop> localOffers(List<StoreInfo> live, List<StoreInfo> history, boolean full) {
        var offers = new LinkedHashMap<StoreActivityKey, Shop>();
        var liveShops = new HashSet<String>();
        for (StoreInfo s : live) {
            String name = canonical(s.getName());
            liveShops.add(name);
            if (eligible(s, full)) offers.putIfAbsent(StoreActivityKey.from(s), new Shop(s, name, false));
        }
        for (StoreInfo s : history) {
            String name = canonical(s.getName());
            if (!liveShops.contains(name) && eligible(s, full)) {
                offers.putIfAbsent(StoreActivityKey.from(s), new Shop(s, name, true));
            }
        }
        return List.copyOf(offers.values());
    }

    private boolean eligible(StoreInfo s, boolean full) {
        if (!validDistance(s.getDistance()) || StringUtils.isBlank(s.getName())
                || !Integer.valueOf(1).equals(s.getType()) || StackRebateCalculator.isFlashPurchase(s)) return false;
        StoreTypeEnum source = s.getStoreTypeEnum();
        if (full) {
            if ((source != XC_MANJIAN && source != WM_MANJIAN && source != XX_MANJIAN)
                    || s.getPrice() == null || s.getPrice().signum() <= 0
                    || s.getRebatePrice() == null || s.getRebatePrice().signum() <= 0) return false;
        } else if ((source != XC_MTSJ && source != WM_MTSJ && source != XX_MTSJ)
                || s.getRebateRatio() == null || s.getRebateRatio().signum() <= 0) return false;
        return matchesArea(s,city,districts);
    }

    static boolean matchesArea(StoreInfo s, Integer city, StoreNameMatcher.LocalDistricts districts) {
        if (!StoreNameMatcher.isStoreInCity(s.getName(), city)) return false;
        if (!districts.districtLevel()) return true;
        String branch = StoreNameMatcher.branchText(s.getName());
        for (String district : DISTRICTS) {
            if (branch.contains(district) && !districts.tokens().contains(district)) return false;
        }
        return true;
    }

    private static boolean validDistance(Integer distance) {
        return distance != null && distance >= 0 && distance <= MAX_DISTANCE;
    }

    private static boolean sameShop(Shop base, Shop ratio) {
        int a = base.offer.getDistance();
        int b = ratio.offer.getDistance();
        int gap = Math.abs(a - b);
        String left = base.offer.getName();
        String right = ratio.offer.getName();
        if (gap > 800) {
            // 同一家分店的直线距离与配送路程可能不同。只有两边完整店名和明确分店都一致
            // 才容许有限绕行；模糊品牌、缺失分店、历史记录继续用原来的距离限制。
            if (base.historical || ratio.historical || gap > 1200 || gap * 2 > Math.min(a, b)
                    || !base.name.equals(ratio.name)) return false;
            String branch = canonical(StoreNameMatcher.branchText(left));
            if (branch.length() < 4 || !branch.endsWith("店")
                    || !branch.equals(canonical(StoreNameMatcher.branchText(right)))) return false;
        }
        if (gap > 500 && StoreNameMatcher.hasOneSidedBranch(left, right)) return false;
        return StoreNameMatcher.calculateSimilarity(left, right) >= StoreNameMatcher.MATCH_THRESHOLD;
    }

    private static String canonical(String name) {
        String text = Normalizer.normalize(StringUtils.defaultString(name), Normalizer.Form.NFKC);
        return PUNCTUATION.matcher(text).replaceAll("").toLowerCase(Locale.ROOT);
    }

    private static boolean available(StackRebateVO vo) {
        return vo.getBothAvailable() && vo.getBothInTime();
    }

    private static StackRebateVO better(StackRebateVO current, StackRebateVO candidate) {
        if (current.isHistorical() != candidate.isHistorical()) return current.isHistorical() ? candidate : current;
        return StackRebateCalculator.isBetterChoice(candidate, current) ? candidate : current;
    }
}
