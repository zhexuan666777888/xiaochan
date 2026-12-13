package io.github.xiaocan.http;

import cn.hutool.http.HttpRequest;
import cn.hutool.http.HttpResponse;
import com.alibaba.fastjson2.JSON;
import com.alibaba.fastjson2.JSONArray;
import com.alibaba.fastjson2.JSONObject;
import io.github.xiaocan.model.StoreInfo;
import io.github.xiaocan.model.enums.StoreTypeEnum;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.*;

/**
 * 晓晓优选小程序 HTTP 接口客户端
 * <p>
 * 小程序: 晓晓优选丨外卖霸王餐0元吃大牌 (wx70b6bc21adce9cf4)
 * API 基址: https://xxyx-client-api.xiaoxiaoyouxuan.com
 * 列表接口返回混淆加密数据 (data.a + data.b)，通过 AES-256-CBC 解密
 */
@Slf4j
public class XiaoxiaoHttp {

    public static final String BASE_URL = "https://xxyx-client-api.xiaoxiaoyouxuan.com";
    public static final String VERSION = "30610";
    public static final String PLATFORM = "mp-weixin";
    public static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36 MicroMessenger/7.0.20.1781(0x6700143B) NetType/WIFI MiniProgramEnv/Windows WindowsWechat/WMPF WindowsWechat(0x63090c11)XWEB/11275";
    public static final String REFERER = "https://servicewechat.com/wx70b6bc21adce9cf4/84/page-frame.html";

    /**
     * adCode 兜底默认值。实测该参数只要求非空（全国任意合法 adCode 返回相同结果，门店跟随经纬度），
     * 不绑定城市；无配置来源的调用方（如收藏刷新）统一用它。
     */
    public static final String DEFAULT_AD_CODE = "320206";

    private static final int TIMEOUT_MS = 8000;

    /**
     * 响应混淆解密算法
     *
     * @param encryptedData Base64 加密的密文 (data.a)
     * @param keyString     密钥流字符串 (data.b，前 32 位为 Key，32~48 位为 IV)
     * @return 解密后的明文字符串 (通常为 JSON)
     */
    public static String decrypt(String encryptedData, String keyString) {
        if (StringUtils.isBlank(encryptedData) || StringUtils.isBlank(keyString) || keyString.length() < 48) {
            throw new IllegalArgumentException("晓晓解密入参无效: encryptedData 或 keyString 长度不足 48 位");
        }
        try {
            byte[] keyBytes = keyString.substring(0, 32).getBytes(StandardCharsets.UTF_8);
            byte[] ivBytes = keyString.substring(32, 48).getBytes(StandardCharsets.UTF_8);

            SecretKeySpec keySpec = new SecretKeySpec(keyBytes, "AES");
            IvParameterSpec ivSpec = new IvParameterSpec(ivBytes);

            Cipher cipher = Cipher.getInstance("AES/CBC/PKCS5Padding");
            cipher.init(Cipher.DECRYPT_MODE, keySpec, ivSpec);

            byte[] cipherBytes = Base64.getDecoder().decode(encryptedData);
            byte[] plainBytes = cipher.doFinal(cipherBytes);

            return new String(plainBytes, StandardCharsets.UTF_8);
        } catch (Exception e) {
            log.error("晓晓响应数据 AES-256-CBC 解密失败: len(a)={}, len(b)={}", encryptedData.length(), keyString.length(), e);
            throw new RuntimeException("晓晓响应数据解密失败: " + e.getMessage(), e);
        }
    }

    /**
     * 经纬度换取城市/代理商定位信息（明文接口）
     *
     * @param latitude  纬度
     * @param longitude 经度
     * @return JSONObject 包含 agentId, agentName
     */
    public static JSONObject getPosition(String latitude, String longitude) {
        String url = BASE_URL + "/client/agent/position?lat=" + latitude + "&lng=" + longitude;
        try (HttpResponse response = HttpRequest.get(url)
                .header("xx-platform", PLATFORM)
                .header("xx-version", VERSION)
                .header("User-Agent", USER_AGENT)
                .header("referer", REFERER)
                .timeout(TIMEOUT_MS)
                .execute()) {

            if (response.getStatus() == 200) {
                JSONObject res = JSON.parseObject(response.body());
                if (res != null && Boolean.TRUE.equals(res.getBoolean("success"))) {
                    return res.getJSONObject("data");
                }
            }
            log.warn("获取晓晓定位接口响应异常: status={}, body={}", response.getStatus(), response.body());
        } catch (Exception e) {
            log.error("请求晓晓定位接口失败: lat={}, lng={}", latitude, longitude, e);
        }
        return null;
    }

    /**
     * 分页查询外卖活动列表（混淆加密接口）
     *
     * @param token      用户令牌（可选，为空时不传）
     * @param latitude   纬度
     * @param longitude  经度
     * @param page       页码（从 1 开始）
     * @param limit      每页数量（默认 10）
     * @param keyword    搜索关键词（可选）
     * @param pagePvId   翻页标记（可选）
     * @param requestId  请求会话ID（可选）
     * @param adCode     行政区划代码（可选，如 320206）
     * @return XiaoxiaoPageVO 解密并映射后的分页结果
     */
    public static XiaoxiaoPageVO getTaskList(String token, String latitude, String longitude,
                                            int page, int limit, String keyword,
                                            String pagePvId, String requestId, String adCode) {
        StringBuilder urlBuilder = new StringBuilder(BASE_URL).append("/client/index/task/list/v2?")
                .append("limit=").append(limit > 0 ? limit : 10)
                .append("&page=").append(page > 0 ? page : 1)
                .append("&sort=default")
                .append("&lat=").append(latitude)
                .append("&lng=").append(longitude)
                .append("&cate=wm")
                .append("&version=").append(VERSION)
                .append("&is_new_user_zb=0")
                .append("&ab_sort=true");

        String userId = tryExtractUserId(token);
        if (StringUtils.isNotBlank(userId)) {
            urlBuilder.append("&userId=").append(userId);
        }
        if (StringUtils.isNotBlank(adCode)) {
            urlBuilder.append("&adCode=").append(adCode);
        }
        if (StringUtils.isNotBlank(keyword)) {
            urlBuilder.append("&keyword=").append(cn.hutool.core.util.URLUtil.encode(keyword));
        }
        if (StringUtils.isNotBlank(pagePvId)) {
            urlBuilder.append("&page_pv_id=").append(pagePvId);
        }
        if (StringUtils.isNotBlank(requestId)) {
            urlBuilder.append("&request_id=").append(requestId);
        }

        HttpRequest request = HttpRequest.get(urlBuilder.toString())
                .header("xx-platform", PLATFORM)
                .header("xx-version", VERSION)
                .header("User-Agent", USER_AGENT)
                .header("referer", REFERER)
                .timeout(TIMEOUT_MS);

        if (StringUtils.isNotBlank(token)) {
            request.header("xx-token", token);
        }

        try (HttpResponse response = request.execute()) {
            if (response.getStatus() != 200) {
                log.warn("晓晓外卖列表接口返回非200: status={}, body={}", response.getStatus(), response.body());
                return null;
            }

            JSONObject json = JSON.parseObject(response.body());
            if (json == null) {
                return null;
            }

            Integer code = json.getInteger("code");
            if (code != null && code == 401) {
                log.warn("晓晓外卖列表接口鉴权失败(401)，请更新 token");
                return null;
            }

            JSONObject dataObj = json.getJSONObject("data");
            if (dataObj == null) {
                return null;
            }

            String a = dataObj.getString("a");
            String b = dataObj.getString("b");
            if (StringUtils.isBlank(a) || StringUtils.isBlank(b)) {
                return null;
            }

            // 执行解密
            String decryptedJson = decrypt(a, b);
            JSONObject decryptedObj = JSON.parseObject(decryptedJson);
            if (decryptedObj == null) {
                return null;
            }

            XiaoxiaoPageVO result = new XiaoxiaoPageVO();
            result.setRequestId(decryptedObj.getString("requestId"));
            result.setPagePvId(decryptedObj.getString("pagePvId"));
            result.setMtPvId(decryptedObj.getString("mtPvId"));
            result.setSessionId(decryptedObj.getString("sessionId"));
            result.setFdSessionId(decryptedObj.getString("fdSessionId"));
            result.setOrderNum(decryptedObj.getInteger("orderNum"));

            JSONArray list = decryptedObj.getJSONArray("list");
            List<StoreInfo> storeInfos = new ArrayList<>();
            if (list != null && !list.isEmpty()) {
                for (int i = 0; i < list.size(); i++) {
                    JSONObject store = list.getJSONObject(i);
                    parseStoreToStoreInfos(store, storeInfos);
                }
            }
            result.setStoreInfos(storeInfos);
            return result;
        } catch (Exception e) {
            log.error("请求并解密晓晓外卖列表异常: page={}, keyword={}", page, keyword, e);
            return null;
        }
    }

    /**
     * 将上游原始 store JSON 及其 task_details 映射为小蚕系统的 StoreInfo 实体列表
     */
    private static void parseStoreToStoreInfos(JSONObject store, List<StoreInfo> outList) {
        if (store == null) {
            return;
        }
        String storeName = store.getString("name");
        String storeId = store.getString("id");
        Double distKm = store.getDouble("distance");
        String cover = store.getString("cover");
        String platformAbbr = store.getString("platform_abbr");
        JSONObject style = store.getJSONObject("style");
        String platform = style != null ? style.getString("platform") : "";

        // 平台类型 1:美团外卖, 2:饿了么外卖, 3:京东, 4:淘宝闪购, 5:美团闪购
        int platformType = 1;
        String platDisplay = "美团外卖";
        String pAbbr = platformAbbr != null ? platformAbbr.toLowerCase() : "";
        String pStr = platform != null ? platform : "";
        String sName = storeName != null ? storeName : "";

        if ("tb".equals(pAbbr) || "taobao".equals(pAbbr) || pStr.contains("淘宝") || sName.contains("淘宝闪购")) {
            platformType = 4;
            platDisplay = "淘宝闪购";
        } else if (pStr.contains("美团闪购") || sName.contains("美团闪购")) {
            platformType = 5;
            platDisplay = "美团闪购";
        } else if (pStr.contains("闪购") || sName.contains("闪购")) {
            if ("ele".equals(pAbbr) || pStr.contains("饿了么")) {
                platformType = 4;
                platDisplay = "淘宝闪购";
            } else {
                platformType = 5;
                platDisplay = "美团闪购";
            }
        } else if ("ele".equals(pAbbr) || pStr.contains("饿了么")) {
            platformType = 2;
            platDisplay = "饿了么外卖";
        } else if ("jd".equals(pAbbr) || pStr.contains("京东")) {
            platformType = 3;
            platDisplay = "京东";
        }

        Integer distMeters = distKm != null ? (int) Math.round(distKm * 1000) : null;
        String distStr = distKm != null
                ? (distKm >= 1.0 ? String.format("%.2fkm", distKm) : (distMeters + "m"))
                : null;

        Boolean isSilk = store.getBoolean("is_silk");
        if (Boolean.TRUE.equals(isSilk)) {
            // is_silk 门店不再整店过滤：实测（2026-09-29）晓晓的满减活动（cashback_type=0，如"满20返10"，
            // 带真实 task_id/名额/状态/时段）全部挂在 is_silk=true 门店上；9/28 观察到的未登录占位大牌
            // 同样没有 task_details，由下方空任务过滤兜住，明显假数据另有 is_false_data 标记（照旧过滤）。
            if (store.getJSONArray("task_details") == null || store.getJSONArray("task_details").isEmpty()) {
                return;
            }
        }

        JSONArray taskDetails = store.getJSONArray("task_details");
        if (taskDetails == null || taskDetails.isEmpty()) {
            return;
        }

        for (int j = 0; j < taskDetails.size(); j++) {
            JSONObject task = taskDetails.getJSONObject(j);
            if (task == null) {
                continue;
            }
            Boolean isFalseData = task.getBoolean("is_false_data");
            if (Boolean.TRUE.equals(isFalseData)) {
                continue;
            }

            Integer cashbackType = task.getInteger("cashback_type");
            String taskId = task.getString("task_id");
            Integer remainingQuota = task.getInteger("remaining_quota");
            String requirement = task.getString("requirement");
            Integer isPraise = task.getInteger("is_praise");
            String startTime = task.getString("start_time");
            String endTime = task.getString("end_time");
            BigDecimal cv = task.getBigDecimal("condition_value");
            BigDecimal rv = task.getBigDecimal("reward_value");

            StoreInfo item = new StoreInfo();
            item.setName(storeName);
            item.setUniqId(storeId);
            item.setPromotionId(taskId != null ? taskId : storeId);
            item.setType(platformType);
            // 0 表示抢光，缺失则保留未知。两种活动都需要原始名额来判定可抢性。
            item.setLeftNumber(remainingQuota);
            item.setIcon(cover);
            item.setDistance(distMeters);
            item.setDistanceStr(distStr);
            item.setStartTime(StringUtils.isNotBlank(startTime) ? startTime : "00:00");
            item.setEndTime(StringUtils.isNotBlank(endTime) ? endTime : "23:59");
            if (platformType == 4 || platformType == 5) {
                item.setPlatformName(platDisplay);
                item.setStoreCategory(platDisplay);
            } else {
                item.setPlatformName("晓晓返利");
                item.setStoreCategory("晓晓返利");
            }

            // 好评条件
            if (StringUtils.isNotBlank(requirement)) {
                item.setRebateConditionStr(requirement);
            } else if (isPraise != null && isPraise == 2) {
                item.setRebateConditionStr("评价+晒图");
            } else {
                item.setRebateConditionStr("无需反馈");
            }

            // cashback_type == 1: 比例返活动
            if (cashbackType != null && cashbackType == 1) {
                item.setStoreTypeEnum(StoreTypeEnum.XX_MTSJ);
                if (cv != null) {
                    // cv 为百分比数值（如 22.5 代表 22.5%），转换为 0.225
                    item.setRebateRatio(cv.movePointLeft(2));
                }
                if (rv != null) {
                    item.setRebateMax(rv);
                }
            } else {
                // cashback_type == 0: 满减活动（满 cv 减 rv）
                item.setStoreTypeEnum(StoreTypeEnum.XX_MANJIAN);
                item.setPrice(cv);
                item.setRebatePrice(rv);
            }

            outList.add(item);
        }
    }

    /**
     * 尝试从 Base64 token 中解析 userId（若 token 内部携带了 JSON 载荷）
     */
    private static String tryExtractUserId(String token) {
        if (StringUtils.isBlank(token)) {
            return null;
        }
        try {
            String trimmed = token.trim();
            byte[] decodedBytes = Base64.getDecoder().decode(trimmed);
            String decoded = new String(decodedBytes, StandardCharsets.UTF_8);
            if (decoded.startsWith("{") && decoded.endsWith("}")) {
                JSONObject obj = JSON.parseObject(decoded);
                if (obj.containsKey("userId")) return obj.getString("userId");
                if (obj.containsKey("uid")) return obj.getString("uid");
                if (obj.containsKey("id")) return obj.getString("id");
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 晓晓外卖列表分页与游标数据 VO
     */
    @Data
    @Builder
    @NoArgsConstructor
    @AllArgsConstructor
    public static class XiaoxiaoPageVO {
        private String requestId;
        private String pagePvId;
        private String mtPvId;
        private String sessionId;
        private String fdSessionId;
        private Integer orderNum;
        private List<StoreInfo> storeInfos;
    }
}
