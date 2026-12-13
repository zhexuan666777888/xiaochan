package io.github.xiaocan.util;

import org.apache.commons.lang3.StringUtils;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * 店铺名称相似度匹配工具类，用于跨平台（小蚕 vs 美团赏金 / 歪麦）店铺对齐。
 *
 * <h3>为什么原来的算法会算错钱</h3>
 * 旧实现把「同商圈加分」做成了无条件的 {@code +0.20}，而 Lei++ 距离 / Jaccard 对
 * 「共享品类后缀」的店名天然高分，两者叠加后产生大量假阳性。实测铁证：
 * <pre>
 *   calculateSimilarity("万香渝·重庆凉拌菜（惠山万达店）", "蜀渝拌·重庆凉拌菜（惠山万达店）") == 1.0
 * </pre>
 * 两家完全不同品牌的店被判成「同一家」，于是叠加比价时把 <b>蜀渝拌</b> 的 31.5% 比例
 * 算到了 <b>万香渝</b> 头上，得出「净付 4.81 元」这种假优惠，而万香渝自己真正能配到的
 * 组合反而被挤掉 —— 表现为「搜索时能看到、常态页看不到」。
 *
 * <h3>新的三层结构</h3>
 * <ol>
 *   <li><b>品牌门禁（硬条件）</b>：先剥离括号分店信息得到品牌主体，品牌不一致直接返回 0，
 *       任何商圈加分都不能越过这道门。</li>
 *   <li><b>品牌相似度</b>：完全相同 = 1.0；包含（被包含方 ≥2 字符）= 0.85~1.0；字符集
 *       Jaccard ≥ 0.85 且名字较长（≥5 字符）= 0.80；其余视为不同品牌 = 0。
 *       旧版的「最长公共前缀」路径已删除：对中文短品牌名，2~3 字前缀巧合太多
 *       （塔斯汀/塔斯丁堡、蜜雪冰城/蜜雪冰域都能凑到阈值以上）。</li>
 *   <li><b>分店系数</b>：一方无分店信息 = 1.0；完全相同 = 1.0；同商圈地标 = 0.95；
 *       核心位置词 Jaccard ≥ 0.4 = 0.92；都命中不了 = 0（判定为不同分店）。</li>
 * </ol>
 * 最终 {@code sim = 品牌相似度 × 分店系数}，天然落在 [0,1]，不会出现「越加越离谱」。
 */
public class StoreNameMatcher {

    private static final Pattern CLEAN_PATTERN = Pattern.compile("[\\s·\\-_()（）\\[\\]【】/、.,，。]");
    // 从左到右取最短行政区段，避免把“泰州市海陵区”吞成一个“泰州市海陵”。
    private static final Pattern LOCAL_PLACE = Pattern.compile("([\\p{IsHan}]{2,8}?)(省|自治区|特别行政区|市|区|县|街道|镇)");

    /** 常见无区分度后缀 / 修饰词（只影响品牌主体比对，不影响分店判定） */
    private static final String[] NOISE_WORDS = {
            "中国汉堡", "汉堡", "炸鸡", "咖啡", "奶茶", "轻食", "便当",
            "专营店", "旗舰店", "总店", "分店", "外卖店", "外卖专送",
            "精选", "自营", "热销"
    };

    /** 支持全角/半角圆括号、方括号、中括号等包裹的分店模式 */
    private static final Pattern BRACKET_BRANCH_PATTERN = Pattern.compile("[（(\\[【]([^）)\\]】]+)[)）\\]】]");

    /** 分隔符（横线/下划线）连接的末尾分店：如 "龙餐厅·徐福烩饭 - 海陵北路店" */
    private static final Pattern DELIM_BRANCH_PATTERN = Pattern.compile("[-—–_]{1,2}\\s*([^\\-—–_()（）\\[\\]【】\\s]{2,15}(?:店|分店|外卖店|专营店|广场|中心|城|校区|路|街|桥|道)?)$");

    /** 末尾无括号、无分隔符但带有明显地标/路名且以"店"结尾的分店模式（如 "龙餐馆·徐福烩饭泰州大学城店"） */
    private static final Pattern TAIL_BRANCH_PATTERN = Pattern.compile("(?<=[\\p{IsHan}a-zA-Z0-9]{2})([\\p{IsHan}a-zA-Z0-9]{1,10}(?:市|区|县|镇|街道|路|街|桥|大道|广场|中心|城|园区|校区|大学城|开发区|商圈|万达|吾悦|金鹰|宝龙|银泰|大润发|大厦|百货|茂业|苏宁)[^店()（）\\[\\]【】\\s]{0,10}(?:店|分店|外卖店))$");

    /** 默认本地行政区词汇，用于同城分店省写判定（当无上下文时保底使用） */
    private static final java.util.Set<String> DEFAULT_LOCAL_DISTRICTS = java.util.Set.of("海陵", "泰州");

    /**
     * 线程上下文绑定的当前定位行政区词汇<b>栈</b>（如 ["惠山", "无锡"]、["江宁", "南京"]）。
     * <p>
     * 这里必须是栈而不是单值：调用链存在嵌套绑定
     * {@code BaseTask.runSingle} → {@code StackRebateTask.fetchStoreInfos}
     * → {@code StoreCompareServiceImpl.findStackRebateOpportunities}。
     * 旧实现是单值 ThreadLocal，内层用 <b>无条件</b> {@code remove()} 收尾，会把外层刚设好的
     * 行政区一起清掉，外层后续的 {@code isStoreLocationValid} 于是回落到硬编码的默认值
     * （泰州/海陵），跨城市配置（如 locationId=33 无锡惠山）的每一家带分店名的门店
     * 都被判成"异地分店"而剔除。
     * <p>
     * 改成栈后，{@link #pushLocalDistricts} / {@link #popLocalDistricts} 严格配对，
     * 内层退出只会恢复外层值，不会越权清除。
     */
    private static final ThreadLocal<java.util.Deque<java.util.Set<String>>> LOCAL_DISTRICT_STACK =
            ThreadLocal.withInitial(java.util.ArrayDeque::new);

    /**
     * 压入当前线程的本地行政区词汇（进入一个需要行政区上下文的执行段）。
     * <p>
     * 必须与 {@link #popLocalDistricts()} 在 finally 中配对调用。
     */
    public static void pushLocalDistricts(java.util.Set<String> districts) {
        if (districts == null || districts.isEmpty()) {
            return;
        }
        LOCAL_DISTRICT_STACK.get().push(districts);
    }

    /**
     * 弹出当前线程最近一次压入的本地行政区词汇，恢复到上一层。
     */
    public static void popLocalDistricts() {
        java.util.Deque<java.util.Set<String>> stack = LOCAL_DISTRICT_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
        if (stack.isEmpty()) {
            LOCAL_DISTRICT_STACK.remove();
        }
    }

    /**
     * 兼容旧调用名的压入语义。
     *
     * @deprecated 请改用 {@link #pushLocalDistricts(java.util.Set)}，语义更明确（入栈而非覆盖）
     */
    @Deprecated
    public static void setCurrentLocalDistricts(java.util.Set<String> districts) {
        pushLocalDistricts(districts);
    }

    /**
     * 兼容旧调用名的弹出语义。
     *
     * @deprecated 请改用 {@link #popLocalDistricts()}，语义更明确（出栈而非清空）
     */
    @Deprecated
    public static void clearCurrentLocalDistricts() {
        popLocalDistricts();
    }

    /**
     * 获取当前生效的本地行政区词汇集合（栈顶，空栈时回落默认值）。
     */
    public static java.util.Set<String> getEffectiveLocalDistricts() {
        java.util.Deque<java.util.Set<String>> stack = LOCAL_DISTRICT_STACK.get();
        java.util.Set<String> custom = stack.peek();
        return (custom != null && !custom.isEmpty()) ? custom : DEFAULT_LOCAL_DISTRICTS;
    }

    /**
     * 本地行政区上下文：既带词汇集合，也带「粒度是否可信」标志。
     * <p>
     * 为什么需要粒度标志：定位地址可能是乱码（真实库里 location 33/76 的 address 就是
     * {@code ?????????????}），此时只能解析出城市名（如"无锡"），解析不出区县（"惠山"）。
     * 旧实现拿这种只有城市名的集合去判异地分店，会导致该定位下<b>所有</b>带区县名的门店
     * 都被当成异地剔除 —— 表现为"这个地址一条结果都没有"。
     * <p>
     * 正确口径：解析不到区县级粒度时，只做"是否同一城市"的弱判断，不做异地分店剔除。
     */
    public static final class LocalDistricts {

        private final java.util.Set<String> tokens;
        private final boolean districtLevel;
        private final String cityName;

        private LocalDistricts(java.util.Set<String> tokens, boolean districtLevel, String cityName) {
            this.tokens = tokens;
            this.districtLevel = districtLevel;
            this.cityName = cityName;
        }

        /** 可用于比对的全部行政区词汇（城市名 + 区县名） */
        public java.util.Set<String> tokens() {
            return tokens;
        }

        /**
         * 是否解析到了区县级粒度。
         * 为 false 时只代表"知道在哪个城市"，不能据此判定异地分店。
         */
        public boolean districtLevel() {
            return districtLevel;
        }

        public String cityName() {
            return cityName;
        }
    }

    /**
     * 从地址文本、位置名称和城市名中解析本地行政区上下文。
     *
     * @param address  定位地址（可能为乱码）
     * @param name     位置名称（可能为乱码）
     * @param cityCode 城市区编码，可为 null
     */
    public static LocalDistricts resolveLocalDistricts(String address, String name, Integer cityCode) {
        String cityName = null;
        if (cityCode != null) {
            try {
                cityName = io.github.xiaocan.utils.CityCodeUtil.getCityName(cityCode);
            } catch (Exception ignored) {
                // city-code.json 未加载或编码无对应城市：退化为纯文本解析
            }
        }
        return resolveLocalDistricts(address, name, cityName);
    }

    /**
     * 从地址文本、位置名称和城市名中解析本地行政区上下文。
     */
    public static LocalDistricts resolveLocalDistricts(String address, String name, String cityName) {
        java.util.Set<String> result = new java.util.LinkedHashSet<>();
        String cleanCity = "";
        if (StringUtils.isNotBlank(cityName)) {
            cleanCity = cleanName(cityName).replace("市", "").trim();
            if (cleanCity.length() >= 2) {
                result.add(cleanCity);
            }
        }

        boolean garbled = isGarbled(address) || isGarbled(name);
        String combined = (StringUtils.defaultString(address) + " " + StringUtils.defaultString(name)).trim();
        boolean districtLevel = false;

        if (!garbled && StringUtils.isNotBlank(combined)) {
            java.util.regex.Matcher m = LOCAL_PLACE.matcher(combined);
            while (m.find()) {
                String suffix = m.group(2);
                if (suffix.equals("省") || suffix.equals("自治区") || suffix.equals("特别行政区")) continue;
                String token = cleanName(m.group(1));
                if (token.length() >= 2 && !token.equals("中国") && !token.equals("江苏") && !token.equals("省")) {
                    result.add(token);
                    // 与城市名不同的区县词，才算真正解析到了区县级粒度
                    if (!token.equals(cleanCity) && (!suffix.equals("市") || !cleanCity.isEmpty())) {
                        districtLevel = true;
                    }
                }
            }
        }

        if (!districtLevel) {
            // 兜底：地址里直接出现了「区/县/街道/镇」后缀的片段才算区县级
            districtLevel = combined.matches(".*[区县].*") && !garbled && result.size() > 1;
        }

        if (result.isEmpty()) {
            return new LocalDistricts(DEFAULT_LOCAL_DISTRICTS, false, cleanCity.isEmpty() ? null : cleanCity);
        }
        return new LocalDistricts(result, districtLevel, cleanCity.isEmpty() ? null : cleanCity);
    }

    /**
     * 判断文本是否为乱码（编码损坏后常见的问号串、替换字符、NULL 字面量）。
     */
    public static boolean isGarbled(String text) {
        if (StringUtils.isBlank(text)) {
            return false;
        }
        String t = text.trim();
        long q = t.chars().filter(c -> c == '?').count();
        long replacement = t.chars().filter(c -> c == '\uFFFD').count();
        return (q + replacement) > 0 && (q + replacement) * 2 >= t.length();
    }

    /**
     * 从地址文本、位置名称和城市名中智能提取本地行政区/区县关键词。
     *
     * @deprecated 无法表达"是否解析到区县级"这一关键置信度，请改用
     * {@link #resolveLocalDistricts(String, String, String)}。
     */
    @Deprecated
    public static java.util.Set<String> extractDistrictsFromLocation(String address, String name, String cityName) {
        return resolveLocalDistricts(address, name, cityName).tokens();
    }

    /**
     * 针对用户搜索输入的查询词结构化拆解：
     * 自动剥离括号/连字符分店描述，分离出【品牌检索词】与【分店核心词】。
     * 如：
     * "霸王茶姬（海岸城店）" -> brandKeyword="霸王茶姬", branchKeyword="海岸城"
     * "塔斯汀·中国汉堡(海陵万达店)" -> brandKeyword="塔斯汀·中国汉堡", branchKeyword="海陵万达"
     */
    public static final class NormalizedSearchQuery {
        public final String original;
        public final String brandKeyword;
        public final String branchKeyword;

        public NormalizedSearchQuery(String original, String brandKeyword, String branchKeyword) {
            this.original = original;
            this.brandKeyword = brandKeyword;
            this.branchKeyword = branchKeyword;
        }

        public boolean hasBranch() {
            return StringUtils.isNotBlank(branchKeyword);
        }
    }

    public static NormalizedSearchQuery normalizeSearchQuery(String rawQuery) {
        if (StringUtils.isBlank(rawQuery)) {
            return new NormalizedSearchQuery("", "", "");
        }
        String trimmed = rawQuery.trim();
        ParsedNameParts parts = extractMainAndBranch(trimmed);
        String main = parts.mainName.trim();
        String branch = parts.branchText.trim();
        if (main.isEmpty()) {
            main = trimmed;
        }
        // 分店名只剥掉末尾的通用后缀（如"外卖店/专营店/分店/总店/新店/店"），保留路名、地标及商圈名（如"人民路"、"万达广场"、"海岸城"）
        String branchClean = cleanName(branch);
        for (String suffix : new String[]{"外卖店", "专营店", "分店", "总店", "新店", "店"}) {
            if (branchClean.endsWith(suffix) && branchClean.length() - suffix.length() >= 2) {
                branchClean = branchClean.substring(0, branchClean.length() - suffix.length());
                break;
            }
        }
        return new NormalizedSearchQuery(trimmed, main, branchClean);
    }
    private static final String[] LANDMARK_KEYWORDS = {
            "万达", "金鹰", "中百", "茂业", "吾悦", "银泰", "永旺",
            "大润发", "宝龙", "天虹", "凯德", "华润", "印象城",
            "万象城", "龙湖", "步步高", "百联", "太古", "来福士",
            "世纪联华", "苏宁", "五星"
    };

    /** 分店名称中无区分度的通用后缀/通用词 */
    private static final String[] BRANCH_NOISE = {
            "分店", "新店", "总店", "店", "广场", "中心", "商场", "购物", "路", "号",
            "大道", "街"
    };

    /**
     * 行政区划通名字（作前缀出现时剥除）。
     * 涵盖省、市、区、县、旗、州等，剥除后露出"大学城"、"堰桥"等真实分店核心词。
     */
    private static final String[] ADMIN_PREFIX_MARKS = {"省", "市", "区", "县", "旗", "州"};

    /** 品牌相似度 → 对齐阈值；低于该值不认为可叠加 */
    public static final double MATCH_THRESHOLD = 0.65;

    /**
     * 预解析门店名缓存：叠加比价单次需执行 N×M（如 150×420 = 6.3 万次）名称比对，
     * 预解析并缓存每个门店名的品牌主体、去重字符数组、分店核心词与商圈位图，
     * 将 6.3 万次正则替换与 HashSet 分配降为 O(1) 内存读取。
     */
    private static final int MAX_PARSE_CACHE_SIZE = 4096;
    private static final ConcurrentHashMap<String, ParsedStoreName> PARSE_CACHE = new ConcurrentHashMap<>(1024);

    private static final class ParsedStoreName {
        final String brand;
        final char[] brandChars;
        final String branchClean;
        final int branchLandmarkMask;
        final int fullLandmarkMask;
        final String branchCore;
        final char[] branchCoreChars;

        ParsedStoreName(String rawName) {
            ParsedNameParts parts = extractMainAndBranch(rawName);
            this.brand = cleanName(parts.mainName);
            this.brandChars = toUniqueCharArray(this.brand);
            this.branchClean = cleanName(parts.branchText);
            this.branchLandmarkMask = computeLandmarkMask(this.branchClean);
            String landmarkSource = parts.branchText.isEmpty() ? cleanName(rawName) : this.branchClean;
            this.fullLandmarkMask = computeLandmarkMask(landmarkSource);
            // 分店核心词：先砍掉「·」分隔的品类后缀，再去通用词与行政区前缀。
            // 不砍品类后缀的话，"XX店·干拌面·炸鸡排" 与 "YY店·干拌面·炸鸡排" 会因共享
            // "干拌面炸鸡排" 被判成同一家分店（实测线上把如意馄饨坡子街店和
            // 海陵二中店的满减/返利叠在一起，算出根本领不到的"0 元免单"）。
            String branchCoreSource = truncateAtCategorySeparator(parts.branchText);
            this.branchCore = branchCoreSource.isEmpty() ? ""
                    : stripAdminPrefixes(stripBranchNoise(cleanName(branchCoreSource)));
            this.branchCoreChars = toUniqueCharArray(this.branchCore);
        }
    }

    /**
     * 截断「·」「•」「｜」「|」「/」之后的品类/描述性文字，只保留分店位置主体。
     * <p>
     * 例：{@code "坡子街商业中心店·干拌面·炸鸡排"} → {@code "坡子街商业中心店"}。
     * 分隔符必须成段出现（前段至少 2 个汉字）才截断，避免把「A·B」这种
     * 品牌内部用点号连接的正常名字截坏。
     */
    private static String truncateAtCategorySeparator(String branchText) {
        if (StringUtils.isBlank(branchText)) {
            return "";
        }
        String t = branchText.trim();
        int cut = -1;
        for (String sep : new String[]{"·", "•", "｜", "|", "/"}) {
            int idx = t.indexOf(sep);
            if (idx >= 2 && (cut < 0 || idx < cut)) {
                cut = idx;
            }
        }
        return cut > 0 ? t.substring(0, cut).trim() : t;
    }

    private static ParsedStoreName parse(String rawName) {
        ParsedStoreName cached = PARSE_CACHE.get(rawName);
        if (cached != null) {
            return cached;
        }
        if (PARSE_CACHE.size() >= MAX_PARSE_CACHE_SIZE) {
            PARSE_CACHE.clear();
        }
        ParsedStoreName created = new ParsedStoreName(rawName);
        PARSE_CACHE.putIfAbsent(rawName, created);
        return created;
    }

    private static int computeLandmarkMask(String text) {
        if (StringUtils.isBlank(text)) {
            return 0;
        }
        int mask = 0;
        for (int i = 0; i < LANDMARK_KEYWORDS.length; i++) {
            if (text.contains(LANDMARK_KEYWORDS[i])) {
                mask |= (1 << i);
            }
        }
        return mask;
    }

    // ==================== 对外主入口 ====================

    /**
     * 计算两个店铺名称的综合相似度 [0.0, 1.0]。
     * 品牌不同或分店冲突时直接返回 0.0。
     */
    public static double calculateSimilarity(String name1, String name2) {
        if (StringUtils.isBlank(name1) || StringUtils.isBlank(name2)) {
            return 0.0;
        }

        ParsedStoreName p1 = parse(name1);
        ParsedStoreName p2 = parse(name2);
        // 品牌主体缺失（例如整串都是括号内容）时不敢做判断，宁可不匹配
        if (p1.brand.isEmpty() || p2.brand.isEmpty()) {
            return 0.0;
        }

        double brandSim = brandSimilarity(p1, p2);
        if (brandSim <= 0.0) {
            return 0.0; // 品牌门禁：不同品牌绝不叠加
        }

        double branchFactor = branchFactor(p1, p2);
        if (branchFactor <= 0.0) {
            return 0.0; // 同一品牌但确认是不同分店
        }

        return clamp(brandSim * branchFactor);
    }

    /**
     * 判断两个店名是否属于明显冲突的分店（如「海陵店」与「惠山店」）。
     * 品牌不同同样视为「不可对齐」。
     */
    public static boolean hasConflictingBranch(String name1, String name2) {
        if (StringUtils.isBlank(name1) || StringUtils.isBlank(name2)) {
            return false;
        }
        ParsedStoreName p1 = parse(name1);
        ParsedStoreName p2 = parse(name2);
        if (brandSimilarity(p1, p2) <= 0.0) {
            return true;
        }
        return branchFactor(p1, p2) <= 0.0;
    }

    /**
     * 判断是否一方有明确分店名而另一方无分店名（用于结合地理距离做二次强收敛）。
     */
    public static boolean hasOneSidedBranch(String name1, String name2) {
        if (StringUtils.isBlank(name1) || StringUtils.isBlank(name2)) {
            return false;
        }
        ParsedStoreName p1 = parse(name1);
        ParsedStoreName p2 = parse(name2);
        return p1.branchClean.isEmpty() ^ p2.branchClean.isEmpty();
    }

    /**
     * 已知城市 → 该城市专属商圈/区县词表，以及该城市的地级市编码前缀（行政区划前 4 位）。
     * <p>
     * 用途：判断「门店名里出现的地名，是否属于当前定位城市」。
     * <b>只用于排除</b>：店名不带任何已知外地地名时一律放行，
     * 避免把「老王烧烤」这种无地名的本地店误杀。
     * <p>
     * 背景（2026-10-27 线上事故）：{@code store_inventory_history} 没有位置字段，
     * 全平台所有城市的门店混在一张表里。泰州（cityCode=321200）的页面因此出现
     * 「合德记顺德双皮奶（车陂南店）」「合德记（员村棠石路店）」等广州门店。
     * 地名是最可靠的跨城市信号 —— 它不依赖上游 distance 字段（该字段在异地场景下
     * 依然是相对另一城市原点计算的，看似合理却完全错误）。
     * <p>
     * <b>为什么用前 4 位而不是前 2 位：</b>前 2 位是省。广州（440106）、深圳（440300）、
     * 惠州（441302）都在广东，前 2 位都是 "44" —— 按省判断会把广州店当成惠州的本地店。
     * 必须精确到地级市：广州 4401、深圳 4403、惠州 4413。
     */
    private static final String[][] CITY_MARKERS = {
            // { 地级市编码前4位, 该城市地名1, 地名2, ... }
            {"4401", "车陂", "员村", "黄村", "琶洲", "棠东", "天河", "越秀", "海珠", "番禺", "增城", "从化", "荔湾", "南沙", "花都", "白云区"},
            {"4403", "沙井", "公明", "龙华", "宝安", "福田", "罗湖", "龙岗", "光明", "坪山", "南山"},
            {"4413", "惠城", "惠阳", "博罗", "惠东"},
            {"4419", "虎门", "厚街", "塘厦", "长安镇"},
            {"4406", "顺德", "南海", "禅城", "三水", "高明"},
            {"4503", "桂林", "秀峰", "象山", "七星", "临桂", "阳朔"},
            {"3606", "鹰潭", "月湖", "贵溪", "余江"},
            {"4301", "长沙", "岳麓", "芙蓉", "天心", "开福", "雨花区", "望城", "星沙"},
            {"4201", "武汉", "武昌", "汉口", "汉阳", "洪山", "江汉", "硚口"},
            {"5001", "重庆", "渝中", "江北", "南岸", "九龙坡", "沙坪坝", "石坪桥"},
            {"5101", "成都", "锦江", "青羊", "金牛", "武侯", "成华"},
    };

    /**
     * 判断门店是否属于指定城市。
     *
     * @param storeName 门店名
     * @param cityCode  当前定位的 6 位行政区划编码（如 321200=泰州）
     * @return true 表示未发现异地证据（放行）；false 表示确认属于其它城市（剔除）
     */
    public static boolean isStoreInCity(String storeName, Integer cityCode) {
        if (StringUtils.isBlank(storeName)) {
            return true;
        }
        if (cityCode == null) {
            // 没有城市编码时无法判断，保守放行（由距离门禁兜底）
            return true;
        }
        String code = String.valueOf(cityCode);
        // 取地级市前缀：6 位编码的前 4 位（如 321200 → 3212 泰州；440106 → 4401 广州）
        String cityPrefix = code.length() >= 4 ? code.substring(0, 4) : code;

        // 【关键】地名检查的范围要同时覆盖「分店括号」和「店名末尾」：
        //   1) 括号分店：「合德记（车陂南店）」→ branch="车陂南店"
        //   2) 末尾直接缀分店：「江湖渝味烤鱼馆（牛蛙·龙虾·水煮鱼）员村店」
        //      → 解析器会把「牛蛙·龙虾·水煮鱼」当分店（因为它也在括号里），
        //        而真正的「员村店」留在品牌尾部，只查 branch 会漏判。
        //   3) 但绝不能查整个品牌主体：「合德记顺德双皮奶·甜品糖水铺」里的「顺德」
        //      是品牌名，不代表门店在佛山，整串匹配会导致广州门店被佛山组误杀。
        // 折中：查 branch + 店名末尾 12 字。品牌前缀（前 12 字）不参与匹配。
        ParsedNameParts parts = extractMainAndBranch(storeName);
        String branch = StringUtils.isNotBlank(parts.branchText) ? parts.branchText : "";
        String tail = storeName.length() > 12
                ? storeName.substring(storeName.length() - 12) : storeName;
        String haystack = branch.isEmpty() ? tail : (branch + "|" + tail);

        for (String[] group : CITY_MARKERS) {
            String groupPrefix = group[0];
            // 当前定位就在这个地级市 → 该组地名是同城，跳过
            if (cityPrefix.equals(groupPrefix)) {
                continue;
            }
            for (int i = 1; i < group.length; i++) {
                if (haystack.contains(group[i])) {
                    return false;
                }
            }
        }
        return true;
    }

    /**
     * 判断两个店铺是否对齐。
     *
     * @param distanceMeters 两店距离（米），未知可传 null；距离越近阈值越宽松
     */
    public static boolean isSameStore(String name1, String name2, Double distanceMeters) {
        double sim = calculateSimilarity(name1, name2);
        if (distanceMeters != null && distanceMeters >= 0) {
            if (distanceMeters <= 500) {
                return sim >= 0.60;
            } else if (distanceMeters <= 1500) {
                return sim >= 0.75;
            } else {
                return sim >= 0.90;
            }
        }
        return sim >= 0.72;
    }

    /** 结构化提取的主店名与分店名容器 */
    public static final class ParsedNameParts {
        public final String mainName;
        public final String branchText;

        public ParsedNameParts(String mainName, String branchText) {
            this.mainName = mainName;
            this.branchText = branchText;
        }
    }

    /**
     * 统一提取主店名与分店描述。
     * 支持全/半角圆括号、方括号、中括号、连字符分隔、以及末尾明显商圈/路名分店模式。
     */
    public static ParsedNameParts extractMainAndBranch(String rawName) {
        if (StringUtils.isBlank(rawName)) {
            return new ParsedNameParts("", "");
        }
        String text = rawName.trim();
        // 1. 优先提取括号内的分店信息（支持各种括号）
        var bm = BRACKET_BRANCH_PATTERN.matcher(text);
        StringBuilder sb = new StringBuilder();
        while (bm.find()) {
            sb.append(bm.group(1));
        }
        if (sb.length() > 0) {
            String main = BRACKET_BRANCH_PATTERN.matcher(text).replaceAll("").trim();
            return new ParsedNameParts(main, sb.toString());
        }

        // 2. 检查分隔符（横线/下划线）连接的末尾分店（如 "龙餐厅·徐福烩饭 - 海陵北路店"）
        var dm = DELIM_BRANCH_PATTERN.matcher(text);
        if (dm.find()) {
            String branch = dm.group(1).trim();
            String main = text.substring(0, dm.start()).trim();
            if (main.length() >= 2) {
                return new ParsedNameParts(main, branch);
            }
        }

        // 3. 检查无括号末尾带有明显地标/路名且以"店"结尾的分店（如 "龙餐馆·徐福烩饭泰州大学城店"）
        var tm = TAIL_BRANCH_PATTERN.matcher(text);
        if (tm.find()) {
            String branch = tm.group(1).trim();
            String main = text.substring(0, tm.start()).trim();
            if (main.length() >= 2) {
                return new ParsedNameParts(main, branch);
            }
        }

        return new ParsedNameParts(text, "");
    }

    /** 提取主店名（去除分店后缀） */
    public static String extractMainName(String rawName) {
        return extractMainAndBranch(rawName).mainName;
    }

    /** 取分店描述；无分店信息时返回空串 */
    public static String branchText(String rawName) {
        return extractMainAndBranch(rawName).branchText;
    }

    /** 检测双方是否命中同一商圈地标 */
    public static boolean sharesLandmark(String name1, String name2) {
        if (StringUtils.isBlank(name1) || StringUtils.isBlank(name2)) {
            return false;
        }
        ParsedStoreName p1 = parse(name1);
        ParsedStoreName p2 = parse(name2);
        return (p1.fullLandmarkMask & p2.fullLandmarkMask) != 0;
    }

    /**
     * 清理店铺名称中的干扰字符和标点（不含括号内容剥离）。
     * <p>
     * 噪声词（汉堡/咖啡/炸鸡等品类词）只剥<b>末尾</b>位置的，且剥完至少保留 2 个字符。
     * 旧实现用 replace 全串删除，会把品牌名本身侵蚀掉：
     * {@code cleanName("汉堡王") == "王"}，与"王记XX"在包含判定下产生误配——
     * 这正是叠加列表"不同品牌的店被配到一起"的一类根因。
     */
    public static String cleanName(String rawName) {
        if (StringUtils.isBlank(rawName)) {
            return "";
        }
        String cleaned = CLEAN_PATTERN.matcher(rawName).replaceAll("").toLowerCase();
        for (String noise : NOISE_WORDS) {
            String n = noise.toLowerCase();
            if (cleaned.endsWith(n) && cleaned.length() - n.length() >= 2) {
                cleaned = cleaned.substring(0, cleaned.length() - n.length());
            }
        }
        return cleaned.trim();
    }

    // ==================== 内部实现 ====================

    /**
     * 品牌相似度。返回 0 表示"判定为不同品牌"。
     */
    private static double brandSimilarity(ParsedStoreName p1, ParsedStoreName p2) {
        String a = p1.brand;
        String b = p2.brand;
        if (a.isEmpty() || b.isEmpty()) {
            return 0.0;
        }
        if (a.equals(b)) {
            return 1.0;
        }
        // 一方完整包含另一方（如「这家炒菜巨好吃炒范」⊃「这家炒菜炒范」）。
        // 被包含方至少要有 2 个字符：单字符品牌（如被侵蚀出来的"王"）包含判定毫无区分度。
        if ((a.contains(b) || b.contains(a))) {
            int min = Math.min(a.length(), b.length());
            int max = Math.max(a.length(), b.length());
            if (min < 2) {
                return 0.0;
            }
            return Math.max(0.85, (double) min / max);
        }
        // 字符集高度重合（如「鲜潮果品橙小狐」vs「橙小狐鲜潮果品」）。
        // 要求字符集至少 5 个：短名重排（「王国烧烤」vs「国王烧烤」这类 4 字集）
        // 重合度天然高，但完全没有区分度，错配的代价（算错钱）远大于漏配。
        if (Math.max(a.length(), b.length()) >= 5
                && jaccardSimilarity(p1.brandChars, p2.brandChars) >= 0.85) {
            return 0.80;
        }
        return 0.0;
    }

    /**
     * 分店一致系数。返回 0 表示"确认是不同分店"。
     */
    private static double branchFactor(ParsedStoreName p1, ParsedStoreName p2) {
        String b1 = p1.branchClean;
        String b2 = p2.branchClean;
        boolean b1Empty = b1.isEmpty();
        boolean b2Empty = b2.isEmpty();
        // 双方均无分店信息 → 视为同一家（仅凭品牌比对）
        if (b1Empty && b2Empty) {
            return 1.0;
        }
        // 一方有明确分店名、另一方无分店名 → 纯文本降权至 0.80（留给业务层物理距离强收敛）
        if (b1Empty || b2Empty) {
            return 0.80;
        }
        // 检查商圈地标：若双方命中同名商圈（如都带"万达"），优先进行商圈及区域前缀冲突排查！
        if ((p1.branchLandmarkMask & p2.branchLandmarkMask) != 0) {
            if (hasLandmarkRegionConflict(p1, p2)) {
                return 0.0;
            }
            return 0.95;
        }
        if (b1.equals(b2)) {
            return 1.0;
        }
        if (b1.contains(b2) || b2.contains(b1)) {
            String shorter = b1.length() <= b2.length() ? b1 : b2;
            String longer = b1.length() > b2.length() ? b1 : b2;
            if (longer.startsWith(shorter)) {
                return 0.95;
            } else {
                int prefixLen = longer.indexOf(shorter);
                String prefix = longer.substring(0, prefixLen);
                if (!stripAdminPrefixes(longer).equals(shorter)) {
                    if (prefix.length() >= 2 && !getEffectiveLocalDistricts().contains(cleanName(prefix))) {
                        return 0.0;
                    }
                }
                return 0.95;
            }
        }
        // 去掉「店/广场/路/号」等通用后缀、再剥掉「XX省/XX市/XX区/XX县/XX州」行政区划前缀后，
        // 看核心位置词重合度（branchCore 已在解析阶段截断过品类后缀，见 ParsedStoreName 构造）。
        //
        // 关键：必须先剥掉「·」后面的品类词（"·干拌面·炸鸡排"）再比。
        // 否则「如意馄饨(坡子街商业中心店·干拌面·炸鸡排)」与
        // 「如意馄饨(海陵二中店·干拌面·炸鸡排)」会共享"干拌面炸鸡排"这一大段品类字符，
        // 字符集 Jaccard 被抬到 0.4 以上 → 判为同一家 → 把 A 店的满减和 B 店的返利叠在一起，
        // 算出的"0 元免单"根本领不到。实测（2026-10-27 线上真实数据）这种误配占了
        // 名称维度全部命中的 100%（6/6 全是如意馄饨的不同分店）。
        if (!p1.branchCore.isEmpty() && !p2.branchCore.isEmpty()
                && jaccardSimilarity(p1.branchCoreChars, p2.branchCoreChars) >= 0.4) {
            return 0.92;
        }
        return 0.0;
    }

    /**
     * 判断同名商圈是否存在前缀行政区/地名冲突（如"海陵万达" vs "惠山万达"，"泰州万达" vs "无锡万达"）。
     */
    private static boolean hasLandmarkRegionConflict(ParsedStoreName p1, ParsedStoreName p2) {
        for (String landmark : LANDMARK_KEYWORDS) {
            if (p1.branchClean.contains(landmark) && p2.branchClean.contains(landmark)) {
                String pre1 = cleanName(extractPrefixBefore(p1.branchClean, landmark));
                String pre2 = cleanName(extractPrefixBefore(p2.branchClean, landmark));
                // 1. 双方都有非空区域修饰词（至少2字符）
                if (pre1.length() >= 2 && pre2.length() >= 2) {
                    if (!pre1.contains(pre2) && !pre2.contains(pre1)) {
                        char[] c1 = toUniqueCharArray(pre1);
                        char[] c2 = toUniqueCharArray(pre2);
                        if (hasNoIntersection(c1, c2)) {
                            return true; // 区域冲突，不可对齐！
                        }
                    }
                }
                // 2. 一方有明确区域前缀（>=2字符），另一方没有前缀（如"惠山万达" vs "万达"）
                //    若该前缀不是本地生效行政区，说明是明确的异地/外区分店，坚决判定为冲突！
                if (pre1.length() >= 2 && pre2.isEmpty()) {
                    if (!getEffectiveLocalDistricts().contains(pre1)) {
                        return true;
                    }
                } else if (pre2.length() >= 2 && pre1.isEmpty()) {
                    if (!getEffectiveLocalDistricts().contains(pre2)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static String extractPrefixBefore(String text, String keyword) {
        int idx = text.indexOf(keyword);
        if (idx <= 0) {
            return "";
        }
        return text.substring(0, idx);
    }

    private static boolean hasNoIntersection(char[] set1, char[] set2) {
        for (char c1 : set1) {
            for (char c2 : set2) {
                if (c1 == c2) {
                    return false;
                }
            }
        }
        return true;
    }

    /** 去除分店名称中末尾的通用无区分度后缀（同理只剥后缀，避免侵蚀位置词本身） */
    private static String stripBranchNoise(String branchName) {
        String result = branchName;
        for (String noise : BRANCH_NOISE) {
            if (result.endsWith(noise) && result.length() - noise.length() >= 2) {
                result = result.substring(0, result.length() - noise.length());
            }
        }
        return result.trim();
    }

    /**
     * 剥除分店核心词中的行政区划前缀（如「无锡市惠山区堰桥」→「堰桥」）。
     * 逐层剥：每轮找最靠前的 市/区/县/旗 通名字，从它往后截取（要求剩余 ≥2 个字符，剥不出核心词就保留原样）。
     */
    private static String stripAdminPrefixes(String branchCore) {
        String result = branchCore;
        for (int i = 0; i < 3; i++) {
            int cut = -1;
            for (String mark : ADMIN_PREFIX_MARKS) {
                int idx = result.indexOf(mark);
                if (idx >= 0 && (cut < 0 || idx < cut)) {
                    cut = idx;
                }
            }
            if (cut < 0) {
                break;
            }
            String remaining = result.substring(cut + 1);
            if (remaining.length() < 2) {
                break;
            }
            result = remaining;
        }
        return result;
    }

    /** 零分配 Jaccard 字符集交并比（基于去重后的 char[]） */
    private static double jaccardSimilarity(char[] set1, char[] set2) {
        if (set1.length == 0 && set2.length == 0) {
            return 1.0;
        }
        int intersection = 0;
        for (char c1 : set1) {
            for (char c2 : set2) {
                if (c1 == c2) {
                    intersection++;
                    break;
                }
            }
        }
        int union = set1.length + set2.length - intersection;
        if (union <= 0) {
            return 1.0;
        }
        return (double) intersection / union;
    }

    private static char[] toUniqueCharArray(String s) {
        if (StringUtils.isBlank(s)) {
            return new char[0];
        }
        Set<Character> set = new LinkedHashSet<>(s.length());
        for (int i = 0; i < s.length(); i++) {
            set.add(s.charAt(i));
        }
        char[] arr = new char[set.size()];
        int idx = 0;
        for (Character c : set) {
            arr[idx++] = c;
        }
        return arr;
    }

    private static double clamp(double v) {
        if (v < 0.0) {
            return 0.0;
        }
        return Math.min(v, 1.0);
    }
}
