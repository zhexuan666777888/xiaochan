package io.github.xiaocan.http;

import cn.hutool.crypto.digest.MD5;
import cn.hutool.http.HttpResponse;
import cn.hutool.http.HttpUtil;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import io.github.xiaocan.model.vo.AddressVO;
import io.github.xiaocan.model.vo.XcMeituanshangjinPageVO;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.BeanUtils;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.*;
import java.util.concurrent.atomic.AtomicLong;

@Slf4j
public class XiaochanHttp {


    private static final String BASE_URL = "https://gw.xiaocantech.com/rpc";

    /**
     * 版本号与 UA 由 SystemConfig.xiaochan 在启动时注入（见 XiaochanHttpSettings），
     * 默认值仅用于脱离 Spring 的测试/探针场景。
     */
    private static final String MINI_PROGRAM_APP_ID = "wx52ae177248081591";
    private static volatile String version = "3.21.6.81";
    private static volatile String referer = "https://servicewechat.com/" + MINI_PROGRAM_APP_ID + "/812/page-frame.html";
    private static volatile String userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/132.0.0.0 Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows WindowsWechat/WMPF WindowsWechat(0x63090a13) UnifiedPCWindowsWechat(0xf254173b) XWEB/19027";

    public static void setVersion(String v) {
        if (v != null && !v.isBlank()) {
            version = v;
        }
    }

    public static void setUserAgent(String ua) {
        if (ua != null && !ua.isBlank()) {
            userAgent = ua;
        }
    }

    public static void setReferer(String value) {
        if (value != null && !value.isBlank()) referer = value;
    }

    private static volatile boolean proxyEnabled = false;
    private static volatile String proxyHost = null;
    private static volatile int proxyPort = 0;
    private static volatile java.net.Proxy.Type proxyType = java.net.Proxy.Type.HTTP;

    public static void setProxy(boolean enabled, String host, int port, String typeStr) {
        proxyEnabled = enabled;
        proxyHost = host;
        proxyPort = port;
        if ("SOCKS".equalsIgnoreCase(typeStr)) {
            proxyType = java.net.Proxy.Type.SOCKS;
        } else {
            proxyType = java.net.Proxy.Type.HTTP;
        }
        if (enabled && host != null && !host.isBlank() && port > 0) {
            log.info("小蚕上游代理已启用: {}:{} ({})", host, port, proxyType);
        } else {
            log.info("小蚕上游代理未启用或未配置，直连请求");
        }
    }

    private static final String SERVER_NAME = "SilkwormRec";

    /**
     * 上游各接口方法名。同时作为 WAF 退避状态的隔离键：
     * 列表接口被 403 只退避列表自己，搜索/详情照常可用（历史上列表长期被拦，
     * 全局共用一个退避开关会把整条关键词回退链一起杀死，页面直接空白）。
     */
    public static final String METHOD_LIST = "RecService.GetStorePromotionList";
    public static final String METHOD_SEARCH = "RecService.SearchStorePromotionList";
    public static final String METHOD_DETAIL = "SilkwormService.GetStorePromotionDetail";
    public static final String METHOD_MTSJ_LIST = "FusionService.GetMeiTuanPromotions";
    public static final String METHOD_MTSJ_SEARCH = "SilkwormRcsService.MeituanShangjinGetPoiList";
    public static final String METHOD_LBS = "SilkwormLbsService.Suggestion";
    public static final String METHOD_LBS_GEOCODER = "SilkwormLbsService.Geocoder";
    public static final String METHOD_LBS_IP = "SilkwormLbsService.IpLocation";


    /**
     * 列表接口 RecService.GetStorePromotionList 的每页条数。
     * <p>
     * ⚠️ 同域下的兄弟接口 SearchStorePromotionList 对 number>20 会直接返回「参数错误」，
     * 本接口大概率有同样的上限（无法实测：本接口长期被 WAF 直接 403 拦截）。
     * 若某天列表接口恢复可用却报「请求失败:参数错误」，优先怀疑这里应是 20 而不是 30；
     * 注意 {@code XiaoChanServiceImpl.getList} 的 offset 步进用的是
     * {@code StoreConstant.DEFAULT_PAGE_SIZE}，两者必须同时改，否则会漏页。
     */
    private static final int PAGE_SIZE = 30;

    /**
     * 获取Ashe
     * @param timeMillis X-Garen
     * @return
     */
    private static String getAshe(Long timeMillis, String serverName, String methodName, String nami) {
        String x = MD5.create().digestHex((serverName + "." + methodName).toLowerCase());
        return MD5.create().digestHex(x + timeMillis + nami);
    }


    public static List<StoreInfo> getList(Integer cityCode, String longitude, String latitude, int offset){
        String reqBody = getBody(cityCode, longitude, latitude, offset, 0, 0);
        String resBody = postWithRes(BASE_URL, reqBody, cityCode, SERVER_NAME, METHOD_LIST);
        return parseListBody(resBody);
    }

    /**
     * 获取小蚕美团赏金数据
     * @param longitude
     * @param latitude
     * @param pvId 上一页的id
     * @return
     */
    public static XcMeituanshangjinPageVO getMeituanList(String longitude, String latitude, String pvId) {
        return getMeituanList(longitude, latitude, pvId, null);
    }

    public static XcMeituanshangjinPageVO getMeituanList(String longitude, String latitude, String pvId, Integer cityCode){
        Map<String, Object> body = new HashMap<>();
        body.put("lat", safeBigDecimal(latitude, "32.478346"));
        body.put("lon", safeBigDecimal(longitude, "119.940028"));
        body.put("silk_id", 0);
        body.put("pv_id", pvId);
        body.put("scene", 1);
        body.put("app_id", 20);
        Integer targetCity = cityCode != null ? cityCode : 321200;
        String resBody = postWithRes(BASE_URL, JSONObject.toJSONString(body), targetCity, "SilkwormFusion", METHOD_MTSJ_LIST);
        checkResult(resBody);
        JSONObject jsonObject = JSONObject.parseObject(resBody);
        XcMeituanshangjinPageVO xcMeituanshangjinPageVO = new XcMeituanshangjinPageVO();
        xcMeituanshangjinPageVO.setPagePvId(jsonObject.getString("pv_id"));
        xcMeituanshangjinPageVO.setMeituanPvId(jsonObject.getString("mt_pv_id"));
        List<StoreInfo> storeInfos = parseMeituanListBody(jsonObject.getJSONArray("list"));
        xcMeituanshangjinPageVO.setStoreInfos(storeInfos);
        return xcMeituanshangjinPageVO;
    }

    /**
     * 搜索小蚕美团赏金数据
     * @param longitude
     * @param latitude
     * @param keyword
     * @return
     */
    public static XcMeituanshangjinPageVO searchMeituanList(String longitude, String latitude, String keyword, String pvId) {
        return searchMeituanList(longitude, latitude, keyword, pvId, null);
    }

    public static XcMeituanshangjinPageVO searchMeituanList(String longitude, String latitude, String keyword, String pvId, Integer cityCode){
        Map<String, Object> body = new HashMap<>();
        body.put("lat", safeBigDecimal(latitude, "32.478346"));
        body.put("lng", safeBigDecimal(longitude, "119.940028"));
        body.put("silk_id", 0);
        body.put("pv_id", pvId);
        body.put("sort_type", 3);
        body.put("search_word", keyword);
        body.put("app_id", 20);
        Integer targetCity = cityCode != null ? cityCode : 321200;
        String resBody = postWithRes(BASE_URL, JSONObject.toJSONString(body), targetCity, "SilkwormRcs", METHOD_MTSJ_SEARCH);
        checkResult(resBody);
        JSONObject jsonObject = JSONObject.parseObject(resBody);
        XcMeituanshangjinPageVO xcMeituanshangjinPageVO = new XcMeituanshangjinPageVO();
        xcMeituanshangjinPageVO.setPagePvId(jsonObject.getString("page_pv_id"));
        xcMeituanshangjinPageVO.setMeituanPvId(jsonObject.getString("meituan_pv_id"));
        List<StoreInfo> storeInfos = parseMeituanListBody(jsonObject.getJSONArray("poi_list"));
        xcMeituanshangjinPageVO.setStoreInfos(storeInfos);
        return xcMeituanshangjinPageVO;
    }


    private static List<StoreInfo> parseMeituanListBody(JSONArray poiList) {
        if (poiList == null) {
            return Collections.emptyList();
        }
        List<StoreInfo> storeInfos = new ArrayList<>();
        for (int i = 0; i < poiList.size(); i++) {
            JSONObject poi = poiList.getJSONObject(i);
            StoreInfo storeInfo = new StoreInfo();
            storeInfo.setName(poi.getString("name"));
            storeInfo.setType(1);
            storeInfo.setIcon(poi.getString("picture"));
            storeInfo.setDistanceStr(poi.getString("delivery_distance"));
            storeInfo.setUniqId(poi.getString("wm_poi_id"));
            JSONArray plans = poi.getJSONArray("plan_activity_info_list");
            for (int j = 0; j < plans.size(); j++) {
                StoreInfo item = new StoreInfo();
                BeanUtils.copyProperties(storeInfo, item);
                JSONObject activity = plans.getJSONObject(j);
                item.setPromotionId(activity.getString("poi_event_id"));
                item.setRebateRatio(activity.getBigDecimal("ratio").divide(new BigDecimal(100)));
                item.setRebateMax(activity.getBigDecimal("max_commission").divide(new BigDecimal(100)));
                item.setLeftNumber(activity.getInteger("inventory"));
                if (Objects.equals(activity.getInteger("plan_activity_type"), 1)) {
                    item.setRebateConditionStr("无需评价");
                }else if (Objects.equals(activity.getInteger("plan_activity_type"), 2)) {
                    item.setRebateConditionStr("图文评价");
                }
                item.setStartTime("00:00");
                item.setEndTime("24:00");
                item.setStoreTypeEnum(StoreTypeEnum.XC_MTSJ);
                storeInfos.add(item);
            }
        }
        return storeInfos;

    }


    public static List<StoreInfo> searchList(String keyword, Integer cityCode, String longitude, String latitude, int offset, Integer number) {
        HashMap<String, Object> bodyMap = new HashMap<>();
        bodyMap.put("silk_id", 0);
        bodyMap.put("latitude", safeBigDecimal(latitude, "32.478346"));
        bodyMap.put("longitude", safeBigDecimal(longitude, "119.940028"));
        bodyMap.put("promotion_sort", 1);
        bodyMap.put("store_platform", 0);
        bodyMap.put("store_type", 99);
        bodyMap.put("offset",offset);
        bodyMap.put("number",number);
        bodyMap.put("keyword", keyword);
        bodyMap.put("promotion_category", 0);
        bodyMap.put("app_id",20);
        String resBody = postWithRes(BASE_URL, JSONObject.toJSONString(bodyMap), cityCode, "SilkwormRec", "RecService.SearchStorePromotionList");
        return parseListBody(resBody);

    }

    private static String postWithRes(String url, String body, Integer cityCode, String serverName, String methodName) {
        Long timeMillis = System.currentTimeMillis();
        String nami = getNami();
        String ashe = getAshe(timeMillis, serverName, methodName,nami);
        try (HttpResponse response = executeWithWafBackoff(getHeaders(timeMillis, ashe, cityCode, serverName, methodName, nami), body, methodName)) {
            if (!response.isOk()) {
                log.error("状态码错误: {}, body: {}", response.getStatus(), response.body());
                throw new BusinessException("状态码错误:" + response.getStatus());
            }
            return response.body();
        }
    }

    /** 403 状态按接口隔离。列表被拒后在当前进程内停用，其他接口使用定时退避。 */
    private static final long INITIAL_WAF_BACKOFF_MS = 30_000;
    /** 退避上限 30 分钟：每次 403 都在给机房 IP 的风控信誉记一笔，撞墙越少解封越快 */
    private static final long WAF_BACKOFF_MAX_MS = 30 * 60_000L;

    private static final class WafState {
        volatile boolean listDenied;
        final AtomicLong blockedUntil = new AtomicLong(0);
        volatile long backoffMs = INITIAL_WAF_BACKOFF_MS;
    }

    private static final java.util.concurrent.ConcurrentHashMap<String, WafState> WAF_STATES =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static WafState wafState(String methodName) {
        return WAF_STATES.computeIfAbsent(methodName, k -> new WafState());
    }

    /** null 表示该接口在本次进程中已停用，0 表示当前没有限制。 */
    public static Long nextAllowedAt(String methodName) {
        WafState state = wafState(methodName);
        if (state.listDenied) return null;
        long deadline = state.blockedUntil.get();
        return deadline > System.currentTimeMillis() ? deadline : 0L;
    }

    private static long retryDeadline(String value, long now, long minimum) {
        long deadline = now + minimum;
        if (value == null || value.isBlank()) return deadline;
        try {
            return Math.max(deadline, Math.addExact(now, Math.multiplyExact(1000L, Long.parseLong(value.trim()))));
        } catch (ArithmeticException | NumberFormatException ignored) {
            try {
                return Math.max(deadline, java.time.ZonedDateTime.parse(value.trim(),
                        java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME).toInstant().toEpochMilli());
            } catch (java.time.DateTimeException | ArithmeticException invalidDate) {
                return deadline;
            }
        }
    }

    /** 指定接口是否暂停请求。 */
    public static boolean isBlocked(String methodName) {
        WafState state = wafState(methodName);
        return state.listDenied || System.currentTimeMillis() < state.blockedUntil.get();
    }

    /**
     * 上游请求全局节流：无论哪个接口，同时最多 2 个在途请求，相邻请求起始间隔 ≥250ms + 随机抖动。
     * 回退链会并发打多路搜索，加入抖动和代理支持，避免固定频次触发腾讯云 WAF 频率封禁。
     */
    private static final java.util.concurrent.Semaphore UPSTREAM_PERMITS = new java.util.concurrent.Semaphore(2);
    private static final Object UPSTREAM_START_LOCK = new Object();
    private static final AtomicLong LAST_START_AT = new AtomicLong(0);
    private static final long UPSTREAM_MIN_INTERVAL_MS = 250;

    private static HttpResponse executeWithWafBackoff(Map<String, String> headers, String body, String methodName) {
        WafState state = wafState(methodName);
        checkBackoff(state, methodName);
        try {
            UPSTREAM_PERMITS.acquire();
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new BusinessException("小蚕请求被中断");
        }
        try {
            checkBackoff(state, methodName);
            synchronized (UPSTREAM_START_LOCK) {
                checkBackoff(state, methodName);
                long wait = LAST_START_AT.get() + UPSTREAM_MIN_INTERVAL_MS - System.currentTimeMillis();
                wait += java.util.concurrent.ThreadLocalRandom.current().nextLong(50, 150);
                if (wait > 0) Thread.sleep(wait);
                // A preceding in-flight request may have been blocked while this call waited.
                checkBackoff(state, methodName);
                LAST_START_AT.set(System.currentTimeMillis());
            }
            cn.hutool.http.HttpRequest req = HttpUtil.createPost(BASE_URL)
                    .headerMap(headers, true)
                    .timeout(10000)
                    .body(body);
            if (proxyEnabled && proxyHost != null && !proxyHost.isBlank() && proxyPort > 0) {
                req.setProxy(new java.net.Proxy(proxyType, new java.net.InetSocketAddress(proxyHost, proxyPort)));
            }
            HttpResponse response = req.execute();
            if (response.getStatus() == 403) {
                if (METHOD_LIST.equals(methodName)) {
                    state.listDenied = true;
                    log.warn("小蚕列表收到 403，停止自动请求，使用已有数据");
                } else {
                    synchronized (state) {
                        state.blockedUntil.accumulateAndGet(System.currentTimeMillis() + state.backoffMs, Math::max);
                        log.warn("小蚕上游WAF拦截(403)[{}]，退避 {} 秒", methodName, state.backoffMs / 1000);
                        state.backoffMs = Math.min(state.backoffMs * 2, WAF_BACKOFF_MAX_MS);
                    }
                }
            } else if (response.getStatus() == 429 || response.getStatus() == 503) {
                synchronized (state) {
                    long until = retryDeadline(response.header("Retry-After"), System.currentTimeMillis(),
                            Math.max(state.backoffMs, 60_000L));
                    state.blockedUntil.accumulateAndGet(until, Math::max);
                    state.backoffMs = Math.min(Math.max(state.backoffMs, 60_000L) * 2, WAF_BACKOFF_MAX_MS);
                }
            } else if (response.isOk()) {
                synchronized (state) {
                    // 同时在途的旧请求即使成功也不能取消另一个响应要求的等待时间。
                    if (state.blockedUntil.get() <= System.currentTimeMillis()) {
                        state.blockedUntil.set(0);
                        state.backoffMs = INITIAL_WAF_BACKOFF_MS;
                    }
                }
            }
            return response;
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
            throw new BusinessException("小蚕请求被中断");
        } finally {
            UPSTREAM_PERMITS.release();
        }
    }

    private static void checkBackoff(WafState state, String methodName) {
        if (state.listDenied) {
            throw new BusinessException("小蚕满减列表暂不可用");
        }
        long now = System.currentTimeMillis();
        long blockedUntil = state.blockedUntil.get();
        if (now < blockedUntil) {
            throw new BusinessException("小蚕上游WAF退避中[" + methodName + "]，剩余" + ((blockedUntil - now) / 1000 + 1) + "秒");
        }
    }


    /**
     * 搜索地址
     */
    public static List<AddressVO> searchAddress(Integer cityCode, String keyword){
        if (keyword == null || keyword.trim().isEmpty()) {
            return new ArrayList<>();
        }
        final String serverName = "SilkwormLbs";
        final String methodName = "SilkwormLbsService.Suggestion";
        Map<String, Object> bodyMap = Map.of("silk_id", 0, "keyword", keyword.trim(),
                "region", "", "page_size", 20, "page", 1, "app_id", 20);
        try {
            Long timeMillis = System.currentTimeMillis();
            String nami = getNami();
            String ashe = getAshe(timeMillis, serverName, methodName,nami);
            try (HttpResponse response = executeWithWafBackoff(getHeaders(timeMillis, ashe, cityCode, serverName, methodName, nami), JSONObject.toJSONString(bodyMap), methodName)) {
                if (!response.isOk()) {
                    log.warn("{} status error: {}, body: {}", methodName, response.getStatus(), response.body());
                    return new ArrayList<>();
                }
                return parseBodyToAddress(response.body());
            }
        } catch (Exception e) {
            log.error("{} error: {}", methodName, e.getMessage());
            return new ArrayList<>();
        }
    }


    /**
     * 逆地理编码：坐标 -> 地址（供前端「定位当前位置」按钮使用）。
     * <p>
     * 上游语义 2026-10-02 探针确认（LbsGeocoderProbeTest）：
     * <ul>
     * <li>SilkwormLbs 网关封装的是腾讯 Geocoder，lat/lng 必须是 JSON 数字（传字符串 500，
     *     报 GeocoderRequest.lat of type float64）；</li>
     * <li>result 字段是二次序列化的 JSON 字符串，需 parseObject 两次；</li>
     * <li>ad_info.adcode 由坐标计算、与 x-City 头无关（无锡坐标 + 泰州 x-City 头返回 320206）。</li>
     * </ul>
     *
     * @param cityCode 仅用于 x-City 头保持格式合法，不影响解析结果；null 时用泰州默认码
     * @return 解析失败（上游不可用 / WAF 退避 / 坐标非法）返回 null，前端退化为「我的位置 + 坐标」
     */
    public static AddressVO reverseGeocode(String latitude, String longitude, Integer cityCode) {
        final String serverName = "SilkwormLbs";
        final String methodName = METHOD_LBS_GEOCODER;
        try {
            Map<String, Object> bodyMap = Map.of(
                    "lat", Double.parseDouble(latitude.trim()),
                    "lng", Double.parseDouble(longitude.trim()),
                    "silk_id", 0, "app_id", 20);
            Long timeMillis = System.currentTimeMillis();
            String nami = getNami();
            String ashe = getAshe(timeMillis, serverName, methodName, nami);
            try (HttpResponse response = executeWithWafBackoff(getHeaders(timeMillis, ashe,
                    cityCode != null ? cityCode : 321200, serverName, methodName, nami),
                    JSONObject.toJSONString(bodyMap), methodName)) {
                if (!response.isOk()) {
                    log.warn("{} status error: {}, body: {}", methodName, response.getStatus(), response.body());
                    return null;
                }
                return parseGeocoderBody(response.body());
            }
        } catch (Exception e) {
            log.error("{} error: {}", methodName, e.getMessage());
            return null;
        }
    }


    /**
     * 获取活动详情
     * 内容比较丰富，可按需索取
     * @param promotionId
     * @return
     */
    public static StoreInfo getStorePromotionDetail(Integer promotionId){
        Map<String, Integer> reqMap = Map.of("silk_id", 0,
                "promotion_id", promotionId,
                "app_id", 20);
        String resBody = postWithRes(BASE_URL, JSONObject.toJSONString(reqMap), null, "Silkworm", "SilkwormService.GetStorePromotionDetail");
        JSONObject jsonObject = checkResult(resBody);
        List<StoreInfo> storeInfos = parsePromotion(jsonObject.getJSONObject("promotion_detail"));
        return storeInfos.get(0);
    }
    private static List<AddressVO> parseBodyToAddress(String body) {
        if (body == null || body.trim().isEmpty()) {
            return new ArrayList<>();
        }
        JSONObject jsonObject = JSONObject.parseObject(body);
        if (jsonObject == null) {
            return new ArrayList<>();
        }
        JSONObject status = jsonObject.getJSONObject("status");
        if (status != null && status.getInteger("code") != null && status.getInteger("code") != 0) {
            log.warn("parseBodyToAddress status code != 0, body: {} ", body);
            return new ArrayList<>();
        }
        JSONArray jsonArray = jsonObject.getJSONArray("result");
        if (jsonArray == null) {
            return new ArrayList<>();
        }
        List<AddressVO> result = new ArrayList<>();
        for (int i = 0; i < jsonArray.size(); i++) {
            JSONObject obj = jsonArray.getJSONObject(i);
            if (obj == null) continue;
            JSONObject location = obj.getJSONObject("location");
            if (location == null) {
                continue;
            }
            String lat = location.getString("lat");
            String lng = location.getString("lng");
            if (lat == null || lng == null || lat.trim().isEmpty() || lng.trim().isEmpty()) {
                continue;
            }
            String title = obj.getString("title");
            String address = obj.getString("address");
            if ((title == null || title.trim().isEmpty()) && (address == null || address.trim().isEmpty())) {
                continue;
            }
            if (address == null || address.trim().isEmpty()) {
                address = title;
            }
            if (title == null || title.trim().isEmpty()) {
                title = address;
            }

            Integer cityCode = null;
            try {
                cityCode = obj.getInteger("adcode");
            } catch (Exception ignored) {}

            AddressVO addressVO = AddressVO.builder()
                    .id(obj.getString("id"))
                    .title(title.trim())
                    .address(address.trim())
                    .latitude(lat.trim())
                    .longitude(lng.trim())
                    .cityCode(cityCode)
                    .province(obj.getString("province"))
                    .city(obj.getString("city"))
                    .district(obj.getString("district"))
                    .build();
            result.add(addressVO);
        }
        return result;
    }

    /**
     * 解析腾讯 Geocoder 响应（探针实证样例见 LbsGeocoderProbeTest）。
     * 字段取舍：
     * <ul>
     * <li>title 用 formatted_addresses.recommend（POI 名，如「南京师范大学(泰州学院)」），
     *     缺失时退 rough / address；</li>
     * <li>address 用标准地址（含门牌号，如「江苏省泰州市海陵区济川东路96号」），退顶层 address / 省市区拼接；</li>
     * <li>cityCode 用 ad_info.adcode（6 位区县级码，与 city-code.json 的区县叶子同口径）。</li>
     * </ul>
     * 任何环节解析失败返回 null（调用方按"逆编码失败"处理），不抛异常。
     */
    public static AddressVO parseGeocoderBody(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject root = JSONObject.parseObject(body);
            if (root == null) {
                return null;
            }
            JSONObject status = root.getJSONObject("status");
            if (status == null || status.getInteger("code") == null || status.getInteger("code") != 0) {
                log.warn("parseGeocoderBody status code != 0, body: {}", body);
                return null;
            }
            // result 是二次序列化的 JSON 字符串（Go 侧 json.Marshal 后又当字符串塞回来），必须双解析
            String resultStr = root.getString("result");
            if (resultStr == null || resultStr.trim().isEmpty()) {
                return null;
            }
            JSONObject result = JSONObject.parseObject(resultStr);
            if (result == null) {
                return null;
            }
            JSONObject location = result.getJSONObject("location");
            if (location == null) {
                return null;
            }
            String lat = location.getString("lat");
            String lng = location.getString("lng");
            if (lat == null || lng == null || lat.trim().isEmpty() || lng.trim().isEmpty()) {
                return null;
            }

            JSONObject component = result.getJSONObject("address_component");
            String province = component != null ? component.getString("province") : null;
            String city = component != null ? component.getString("city") : null;
            String district = component != null ? component.getString("district") : null;

            JSONObject formatted = result.getJSONObject("formatted_addresses");
            String recommend = formatted != null ? formatted.getString("recommend") : null;
            String rough = formatted != null ? formatted.getString("rough") : null;
            String standard = formatted != null ? formatted.getString("standard_address") : null;
            String streetLevel = result.getString("address");

            String title = firstNonBlank(recommend, rough, standard, streetLevel);
            String address = firstNonBlank(standard, streetLevel,
                    joinNonBlank("", province, city, district));

            Integer adcode = null;
            JSONObject adInfo = result.getJSONObject("ad_info");
            if (adInfo != null && adInfo.getString("adcode") != null) {
                try {
                    adcode = Integer.valueOf(adInfo.getString("adcode").trim());
                } catch (NumberFormatException ignored) {
                }
            }

            return AddressVO.builder()
                    .title(title)
                    .address(address)
                    .latitude(lat.trim())
                    .longitude(lng.trim())
                    .cityCode(adcode)
                    .province(province)
                    .city(city)
                    .district(district)
                    .build();
        } catch (Exception e) {
            log.warn("parseGeocoderBody parse error: {}", e.getMessage());
            return null;
        }
    }

    /**
     * IP 定位：客户端 IP -> 城市级坐标 + adcode（免授权，HTTP 站点浏览器定位被拒时的兜底）。
     * <p>
     * 上游语义 2026-10-02 探针确认（LbsIpLocateProbeTest）：SilkwormLbs 网关封装腾讯
     * IpLocation，body 传 {"ip":"1.2.3.4"} 即可；result 双解析；ad_info.adcode 是**数字**且
     * 跟 IP 走（223.5.5.5 -> 杭州 330100），特殊网段（如 114DNS）city 为空串、退省级。
     * 精度为城市级（市中心坐标），与 GCJ-02 地图系口径一致。
     *
     * @param ip       客户端公网 IP；内网/回环地址直接返回 null（上游解析无意义）
     * @param cityCode 仅作 x-City 头占位，不影响结果
     */
    public static AddressVO ipLocate(String ip, Integer cityCode) {
        if (isPrivateOrBlankIp(ip)) {
            return null;
        }
        final String serverName = "SilkwormLbs";
        final String methodName = METHOD_LBS_IP;
        try {
            Map<String, Object> bodyMap = Map.of("ip", ip.trim(), "silk_id", 0, "app_id", 20);
            Long timeMillis = System.currentTimeMillis();
            String nami = getNami();
            String ashe = getAshe(timeMillis, serverName, methodName, nami);
            try (HttpResponse response = executeWithWafBackoff(getHeaders(timeMillis, ashe,
                    cityCode != null ? cityCode : 321200, serverName, methodName, nami),
                    JSONObject.toJSONString(bodyMap), methodName)) {
                if (!response.isOk()) {
                    log.warn("{} status error: {}, body: {}", methodName, response.getStatus(), response.body());
                    return null;
                }
                return parseIpLocationBody(response.body());
            }
        } catch (Exception e) {
            log.error("{} error: {}", methodName, e.getMessage());
            return null;
        }
    }

    private static boolean isPrivateOrBlankIp(String ip) {
        if (ip == null || ip.trim().isEmpty() || ip.trim().length() > 45
                || "unknown".equalsIgnoreCase(ip.trim())) {
            return true;
        }
        String v = ip.trim();
        if ("0:0:0:0:0:0:0:1".equals(v) || v.startsWith("fc") || v.startsWith("fd")) {
            return true; // IPv6 回环 / ULA
        }
        if (v.startsWith("10.") || v.startsWith("192.168.") || v.startsWith("127.")) {
            return true;
        }
        if (v.startsWith("172.")) {
            int second = Integer.parseInt(v.split("\\.")[1]);
            return second >= 16 && second <= 31;
        }
        return false;
    }

    /**
     * 解析腾讯 IpLocation 响应（探针样例见 LbsIpLocationParseTest）。
     * title 用「IP定位·城市名」，city 为空（特殊网段）退省级；adcode 为数字类型（与
     * Geocoder 的字符串不同，两种都要兼容）。解析失败返回 null，不抛异常。
     */
    public static AddressVO parseIpLocationBody(String body) {
        if (body == null || body.trim().isEmpty()) {
            return null;
        }
        try {
            JSONObject root = JSONObject.parseObject(body);
            if (root == null) {
                return null;
            }
            JSONObject status = root.getJSONObject("status");
            if (status == null || status.getInteger("code") == null || status.getInteger("code") != 0) {
                log.warn("parseIpLocationBody status code != 0, body: {}", body);
                return null;
            }
            // result 同 Geocoder：Go 侧二次序列化的 JSON 字符串，必须双解析
            String resultStr = root.getString("result");
            if (resultStr == null || resultStr.trim().isEmpty()) {
                return null;
            }
            JSONObject result = JSONObject.parseObject(resultStr);
            if (result == null) {
                return null;
            }
            JSONObject location = result.getJSONObject("location");
            if (location == null) {
                return null;
            }
            String lat = location.getString("lat");
            String lng = location.getString("lng");
            if (lat == null || lng == null || lat.trim().isEmpty() || lng.trim().isEmpty()) {
                return null;
            }
            JSONObject adInfo = result.getJSONObject("ad_info");
            String province = adInfo != null ? adInfo.getString("province") : null;
            String city = adInfo != null ? adInfo.getString("city") : null;
            String district = adInfo != null ? adInfo.getString("district") : null;

            Integer adcode = null;
            if (adInfo != null) {
                // 腾讯两个接口口径不一：IpLocation 的 adcode 是数字，Geocoder 是字符串
                Object raw = adInfo.get("adcode");
                if (raw instanceof Number num) {
                    adcode = num.intValue();
                } else if (raw != null) {
                    try {
                        adcode = Integer.valueOf(raw.toString().trim());
                    } catch (NumberFormatException ignored) {
                    }
                }
            }

            String placeName = firstNonBlank(city, province);
            return AddressVO.builder()
                    .title(placeName != null ? "IP定位·" + placeName : null)
                    .address(joinNonBlank("", province, city, district))
                    .latitude(lat.trim())
                    .longitude(lng.trim())
                    .cityCode(adcode)
                    .province(province)
                    .city(city)
                    .district(district)
                    .build();
        } catch (Exception e) {
            log.warn("parseIpLocationBody parse error: {}", e.getMessage());
            return null;
        }
    }

    private static String firstNonBlank(String... values) {        for (String v : values) {
            if (v != null && !v.trim().isEmpty()) {
                return v;
            }
        }
        return null;
    }

    private static String joinNonBlank(String sep, String... values) {
        StringBuilder sb = new StringBuilder();
        for (String v : values) {
            if (v == null || v.trim().isEmpty()) {
                continue;
            }
            if (sb.length() > 0) {
                sb.append(sep);
            }
            sb.append(v.trim());
        }
        return sb.length() > 0 ? sb.toString() : null;
    }


    private static String getNami(){
        String uuid = generateUuid();
        uuid = uuid.replace("-", "");
        String silkId = "0";
        return uuid.substring(0, 4) + silkId + uuid.substring(4, 20 - silkId.length() - 4);
    }

    private static BigDecimal safeBigDecimal(String val, String defaultVal) {
        if (val == null || val.trim().isEmpty()) {
            return new BigDecimal(defaultVal).setScale(6, RoundingMode.HALF_UP);
        }
        try {
            return new BigDecimal(val.trim()).setScale(6, RoundingMode.HALF_UP);
        } catch (Exception e) {
            return new BigDecimal(defaultVal).setScale(6, RoundingMode.HALF_UP);
        }
    }

    private static String getBody(Integer cityCode, String longitude, String latitude, int offset, int promotionCategory, int storeCategory) {
        Map<String, Object> body = new HashMap<>();
        body.put("latitude", safeBigDecimal(latitude, "32.478346"));
        body.put("longitude", safeBigDecimal(longitude, "119.940028"));
        body.put("promotion_sort", 3);
        body.put("store_type", 0);
        body.put("offset", offset);
        body.put("number", PAGE_SIZE);
        body.put("silk_id", 0);
        body.put("promotion_filter", 0);
        body.put("promotion_category", promotionCategory);
        body.put("city_code", cityCode != null ? cityCode : 321200);
        body.put("store_category", storeCategory);
        body.put("store_platform", 0);
        body.put("app_id", 20);
        return JSONObject.toJSONString(body);
    }


    private static Map<String, String> getHeaders(Long timeMillis, String ashe, Integer cityCode, String serverName, String methodName, String nami){
        Map<String, String> headers = new HashMap<>();
        headers.put("x-City", String.valueOf(cityCode != null ? cityCode : 0));
        headers.put("X-Garen", String.valueOf(timeMillis));
        headers.put("X-Nami",nami);
        headers.put("X-Platform","mini");
        headers.put("version", version);
        headers.put("X-Version", version);
        headers.put("appid", MINI_PROGRAM_APP_ID);
        headers.put("X-App-Sr", "20");
        headers.put("x-Teemo", "0");
        headers.put("x-Vayne", "0");
        headers.put("X-Model", "microsoft microsoft");
        headers.put("x-Annie", "XC");
        headers.put("xweb_xhr", "1");
        headers.put("Accept-Encoding", "gzip, deflate, br");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        headers.put("Sec-Fetch-Site", "cross-site");
        headers.put("Sec-Fetch-Mode", "cors");
        headers.put("Sec-Fetch-Dest", "empty");
        headers.put("User-Agent", userAgent);
        headers.put("servername", serverName);
        headers.put("methodname", methodName);
        headers.put("X-Ashe", ashe);
        headers.put("Referer", referer);
        headers.put("Content-Type", "application/json");
        return headers;
    }

    private static List<StoreInfo> parsePromotion(JSONObject jsonObject){
        List<StoreInfo> result = new ArrayList<>();
        StoreInfo storeInfo = new StoreInfo();
        storeInfo.setName(jsonObject.getJSONObject("store").getString("name"));
        storeInfo.setPromotionId(jsonObject.getString("promotion_id"));
        storeInfo.setRebateConditionStr(convertRebateCondition(jsonObject.getInteger("rebate_condition")));
        storeInfo.setStartTime(formatStartEndTime(jsonObject.getInteger("start_time_hour"), jsonObject.getInteger("start_time_minute")));
        storeInfo.setEndTime(formatStartEndTime(jsonObject.getInteger("end_time_hour") ,jsonObject.getInteger("end_time_minute")));
        storeInfo.setDistance(jsonObject.getInteger("distance"));
        storeInfo.setDistanceStr(formatDistance(storeInfo.getDistance()));
        storeInfo.setIcon(jsonObject.getJSONObject("store").getString("icon") );
        storeInfo.setStoreId(jsonObject.getJSONObject("store").getInteger("store_id") );
        storeInfo.setUniqId(String.valueOf(storeInfo.getStoreId()));
        storeInfo.setStoreTypeEnum(StoreTypeEnum.XC_MANJIAN);
        //美团
        if (jsonObject.getInteger("meituan_status") == 1) {
            StoreInfo meituanStoreInfo = new StoreInfo();
            BeanUtils.copyProperties(storeInfo, meituanStoreInfo);
            meituanStoreInfo.setType(1);
            meituanStoreInfo.setLeftNumber(jsonObject.getInteger("meituan_left_number"));
            meituanStoreInfo.setPrice(safeDivide(jsonObject.getBigDecimal("meituan_order_money"), BigDecimal.valueOf(100)));
            meituanStoreInfo.setRebatePrice(safeDivide(jsonObject.getBigDecimal("meituan_user_rebate"), BigDecimal.valueOf(100)));
            result.add(meituanStoreInfo);
        }
        //饿了么
        if (jsonObject.getInteger("eleme_status") == 1) {
            StoreInfo eleStoreInfo = new StoreInfo();
            BeanUtils.copyProperties(storeInfo, eleStoreInfo);
            eleStoreInfo.setType(2);
            eleStoreInfo.setLeftNumber(jsonObject.getInteger("eleme_left_number"));
            eleStoreInfo.setPrice(safeDivide(jsonObject.getBigDecimal("eleme_order_money"), BigDecimal.valueOf(100)));
            eleStoreInfo.setRebatePrice(safeDivide(jsonObject.getBigDecimal("eleme_user_rebate"),BigDecimal.valueOf(100)));
            result.add(eleStoreInfo);
        }
        // 京东
        if (jsonObject.containsKey("tp_promotion")) {
            JSONObject tpPromotion = jsonObject.getJSONObject("tp_promotion");
            if (tpPromotion.getInteger("tp_status") == 1) {
                StoreInfo eleStoreInfo = new StoreInfo();
                BeanUtils.copyProperties(storeInfo, eleStoreInfo);
                eleStoreInfo.setType(3);
                eleStoreInfo.setLeftNumber(tpPromotion.getInteger("tp_left_number"));
                eleStoreInfo.setPrice(safeDivide(tpPromotion.getBigDecimal("tp_order_money"), BigDecimal.valueOf(100)));
                eleStoreInfo.setRebatePrice(safeDivide(tpPromotion.getBigDecimal("tp_user_rebate"),BigDecimal.valueOf(100)));
                result.add(eleStoreInfo);
            }
        }
        return result;
    }

    private static JSONObject checkResult(String body){
        JSONObject jsonBody = JSONObject.parseObject(body);
        if (jsonBody.getJSONObject("status").getInteger("code") != 0) {
            String msg = jsonBody.getJSONObject("status").getString("msg");
            log.error("请求失败: {}", body);
            throw new BusinessException("请求失败:" + msg);
        }
        return jsonBody;
    }
    private static List<StoreInfo> parseListBody(String body){
        JSONObject jsonBody = checkResult(body);
        List<StoreInfo> result = new ArrayList<>();
        JSONArray promotionList = jsonBody.getJSONArray("promotion_list");
        if (promotionList == null) {
            return result;
        }
        for (int i = 0; i < promotionList.size(); i++) {
            JSONObject jsonObject =  promotionList.getJSONObject(i);
            List<StoreInfo> storeInfos = parsePromotion(jsonObject);
            result.addAll(storeInfos);
        }
        return result;
    }

    /**
     * 生成UUID字符串，模仿原始JavaScript版本的行为
     * @return UUID字符串
     */
    public static String generateUuid() {
        char[] chars = new char[36];
        String hexChars = "0123456789abcdef";
        Random random = new Random();
        // 填充随机十六进制字符
        for (int i = 0; i < 36; i++) {
            chars[i] = hexChars.charAt(random.nextInt(16));
        }
        // 设置特定位置确保UUID格式正确
        chars[14] = '4';  // UUID版本
        chars[19] = hexChars.charAt((chars[19] & 0x3) | 0x8);  // UUID变体
        chars[8] = chars[13] = chars[18] = chars[23] = '-';   // 分隔符
        return new String(chars);
    }

    private static String formatStartEndTime(Integer hour, Integer minute){
        return String.format("%02d", hour) + ":" + String.format("%02d", minute);
    }

    /**
     * 距离格式化：小于1000m显示m，大于等于1000m显示km
     */
    private static String formatDistance(Integer distance){
        if (distance == null) {
            return null;
        }
        if (distance >= 1000) {
            BigDecimal km = BigDecimal.valueOf(distance)
                    .divide(BigDecimal.valueOf(1000), 1, RoundingMode.HALF_UP)
                    .stripTrailingZeros();
            return km.toPlainString() + "km";
        }
        return distance + "m";
    }

    /**
     * 好评条件转文案
     * 99：无需评价，2：图文评价
     */
    private static String convertRebateCondition(Integer rebateCondition){
        if (rebateCondition == null) {
            return null;
        }
        return switch (rebateCondition) {
            case 99 -> "无需评价";
            case 2 -> "图文评价";
            default -> "其他";
        };
    }

    private static BigDecimal safeDivide(BigDecimal b1, BigDecimal b2){
        if (b1 == null || b2 == null) {
            return BigDecimal.ZERO;
        }
        if (b2.compareTo(BigDecimal.ZERO) == 0) {
            return BigDecimal.ZERO;
        }
        return b1.divide(b2, 2, RoundingMode.DOWN);
    }
}
