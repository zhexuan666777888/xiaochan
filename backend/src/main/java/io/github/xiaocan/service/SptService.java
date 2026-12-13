package io.github.xiaocan.service;

import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.http.MessageHttp;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.security.SecureRandom;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * @author wangxiaodong
 * @date 2026/4/15
 */
@Slf4j
@Service
public class SptService {


    /** 验证码有效期（毫秒） */
    private static final long CODE_TTL_MS = 5 * 60_000L;
    /** 验证码最大连续失败次数，超过即作废，防止 6 位数字码被暴力穷举 */
    private static final int CODE_MAX_ATTEMPTS = 5;

    /**
     * 待校验的验证码：值 + 过期时间 + 连续失败次数。
     * 旧实现永不过期（且 hasPendingCode 恒真），既是登录漏洞也是内存泄漏。
     */
    private record PendingCode(String code, long expiresAt, int attempts) {}

    private final Map<String, PendingCode> codeMap = new ConcurrentHashMap<>();

    private static final SecureRandom CODE_RANDOM = new SecureRandom();

    private static String mask(String spt) {
        if (spt == null || spt.isEmpty()) {
            return String.valueOf(spt);
        }
        return spt.substring(0, Math.min(4, spt.length())) + "***";
    }


    private static final String SPT_CODE_KEY_PREFIX = "spt:code:";
    private static final int CODE_LENGTH = 6;

    /**
     * 初始默认用户占位令牌。它<b>不是</b>真实的 WxPusher 令牌，用它发消息只会得到
     * {@code code=1001 用户不存在}。历史问题正是：用户没完成绑定，spt 一直是这个占位值，
     * 于是"监控有数据、通知历史也有数据"，但微信永远收不到。
     */
    public static final String PLACEHOLDER_SPT = "local_spt";

    /** 验证码发送频控（公网防刷）：同一 IP 每分钟最多 1 条、每小时最多 5 条 */
    private static final int RATE_PER_MINUTE = 1;
    private static final int RATE_PER_HOUR = 5;
    private static final long RATE_WINDOW_MS = 3600_000L;

    private final Map<String, ArrayDeque<Long>> sendRateMap = new ConcurrentHashMap<>();

    private static String currentClientIp() {
        try {
            ServletRequestAttributes attrs = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
            if (attrs == null) {
                return "unknown";
            }
            HttpServletRequest request = attrs.getRequest();
            // 反向代理（Caddy/nginx）场景取真实客户端 IP
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
            return request.getRemoteAddr();
        } catch (Exception e) {
            return "unknown";
        }
    }

    private void checkSendRate(String clientIp) {
        long now = System.currentTimeMillis();
        ArrayDeque<Long> stamps = sendRateMap.computeIfAbsent(clientIp, k -> new ArrayDeque<>());
        synchronized (stamps) {
            while (!stamps.isEmpty() && now - stamps.peekFirst() > RATE_WINDOW_MS) {
                stamps.pollFirst();
            }
            if (stamps.size() >= RATE_PER_HOUR) {
                throw new BusinessException("发送太频繁：同一网络每小时最多发 " + RATE_PER_HOUR + " 条验证码，请稍后再试");
            }
            boolean sentWithinMinute = stamps.stream().anyMatch(t -> now - t <= 60_000L);
            if (sentWithinMinute) {
                throw new BusinessException("发送太频繁：请 1 分钟后再试");
            }
            stamps.addLast(now);
        }
        // 惰性清理：长期运行防止 Map 无限膨胀
        if (sendRateMap.size() > 1000) {
            sendRateMap.keySet().removeIf(k -> {
                ArrayDeque<Long> queue = sendRateMap.get(k);
                if (queue == null) {
                    return true;
                }
                synchronized (queue) {
                    return queue.isEmpty() || now - queue.peekLast() > RATE_WINDOW_MS;
                }
            });
        }
    }

    /**
     * 判断当前 SPT 是否是"可用于极简推送"的真实令牌。
     * <p>
     * 空值、占位值 {@link #PLACEHOLDER_SPT}、以及非 {@code SPT_} 前缀（例如 WxPusher 的
     * 用户 UID：{@code UID_xxx}）都视为<b>未绑定</b>，不应再白白调用推送接口。
     */
    public static boolean isBound(String spt) {
        if (spt == null || spt.trim().isEmpty()) {
            return false;
        }
        String v = spt.trim();
        return !PLACEHOLDER_SPT.equals(v) && v.startsWith("SPT_");
    }

    public void sendMessage(String spt, String content, String summary) {
        MessageHttp.sendMessage(spt, content, summary);
    }

    /**
     * 发送一条<b>推送通道自检</b>消息，用来确认"微信到底收不收得到"。
     * <p>
     * 存在的意义：监控要等到真的有满足条件的活动才会推送，命中不了就一直是"没消息"，
     * 用户无法区分「没有符合条件的机会」和「推送通道坏了」——这正是之前
     * "监控有数据、通知也有数据、但微信收不到"能潜伏很久的原因。
     * 有了这个自检，点一下就能立刻拿到结论和失败原因。
     *
     * @param spt 已绑定的极简推送令牌
     * @return 本次推送耗时（毫秒）
     */
    public long sendTestMessage(String spt) {
        String content = """
                <div style="border:1px solid #e5e7eb;border-radius:12px;overflow:hidden;font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;">
                  <div style="height:4px;background:linear-gradient(90deg,#4f6ef7,#a78bfa,#f472b6);"></div>
                  <div style="padding:16px;">
                    <div style="font-size:16px;font-weight:700;color:#1a1a2e;margin-bottom:8px;">✅ 推送通道自检成功</div>
                    <div style="font-size:13px;color:#4b5563;line-height:1.7;">
                      你能看到这条消息，说明<b>监控发现低价活动时也能正常推到微信</b>，无需再担心通道问题。<br/>
                      如果之后又收不到通知，请回到页面查看「推送状态」里的失败原因。
                    </div>
                  </div>
                </div>
                """;
        long start = System.currentTimeMillis();
        sendMessage(spt, content, "推送通道自检");
        return System.currentTimeMillis() - start;
    }

    /**
     * 发送消息并附带卡片直达链接
     *
     * @param spt     用户spt标识
     * @param content 消息内容
     * @param summary 消息摘要
     * @param url     点击卡片直接跳转的网址
     */
    public void sendMessage(String spt, String content, String summary, String url) {
        MessageHttp.sendMessage(spt, content, summary, url);
    }

    /**
     * 发送验证码
     *
     * @param spt 用户spt标识
     */
    public void sendSptCode(String spt) {
        if (spt == null || spt.trim().isEmpty()) {
            throw new BusinessException("SPT 不能为空");
        }
        spt = spt.trim();
        if (spt.startsWith("UID_")) {
            throw new BusinessException("您输入的是 WxPusher 用户 UID（以 UID_ 开头）。极简推送必须输入以 SPT_ 开头的令牌。请微信扫描二维码获取您的专属 SPT 令牌！");
        }
        if (!spt.startsWith("SPT_")) {
            throw new BusinessException("SPT 格式不正确，极简推送令牌必须以 SPT_ 开头，请微信扫码获取。");
        }

        // 频控放在格式校验之后、真正发送之前：格式错误的请求不占额度
        checkSendRate(currentClientIp());

        // 生成6位数字验证码
        String code = generateCode();

        // 先发消息，发送成功后才把验证码存进内存。
        // 旧实现是"先存码再发送"：一旦发送失败（例如令牌无效/未关注），
        // 内存里仍留着一个用户永远收不到的验证码，用户提交任何内容都只会得到
        // 误导性的"验证码错误"，而真正的原因（令牌不对）被掩盖了。
        String content = "您的验证码是: " + code + "，有效期5分钟，请勿泄露给他人。";
        String summary = "验证码通知";
        try {
            sendMessage(spt, content, summary);
        } catch (BusinessException e) {
            log.error("验证码发送失败 spt:{}，原因: {}", spt, e.getMessage());
            throw new BusinessException("验证码发送失败，无法向该令牌推送消息。请确认："
                    + "①令牌是微信扫码得到的、以 SPT_ 开头（UID_ 开头的用户ID不能用）；"
                    + "②已用微信关注推送服务。原始错误：" + e.getMessage());
        }

        String key = SPT_CODE_KEY_PREFIX + spt;
        codeMap.put(key, new PendingCode(code, System.currentTimeMillis() + CODE_TTL_MS, 0));
        log.info("已向 spt:{} 发送验证码", mask(spt));
    }

    /**
     * 判断该 SPT 当前是否还有效的验证码记录。
     * <p>
     * 验证码只存在内存里（5 分钟有效），<b>后端一重启就全部失效</b>。
     * 单独暴露这个方法是为了让上层能区分"验证码还没发/已过期"与"验证码填错了"——
     * 旧实现两种情况都只说"验证码错误"，重启后用户会反复以为自己输错。
     */
    public boolean hasPendingCode(String spt) {
        if (spt == null) {
            return false;
        }
        String key = SPT_CODE_KEY_PREFIX + spt.trim();
        PendingCode entry = codeMap.get(key);
        if (entry == null) {
            return false;
        }
        if (entry.expiresAt() < System.currentTimeMillis()) {
            codeMap.remove(key);
            return false;
        }
        return true;
    }

    /**
     * 校验验证码
     *
     * @param spt  用户spt标识
     * @param code 验证码
     * @return 校验是否通过
     */
    public boolean checkSptCode(String spt, String code) {
        if (spt == null || code == null) {
            return false;
        }

        String key = SPT_CODE_KEY_PREFIX + spt;
        PendingCode entry = codeMap.get(key);

        if (entry == null || entry.expiresAt() < System.currentTimeMillis()) {
            codeMap.remove(key);
            log.warn("spt:{} 验证码已过期或不存在", mask(spt));
            return false;
        }

        if (entry.code().equals(code)) {
            // 校验成功后删除验证码
            codeMap.remove(key);
            log.info("spt:{} 验证码校验成功", mask(spt));
            return true;
        }
        // 穷举防护：连续失败满 5 次作废验证码，需重新发送
        int failed = entry.attempts() + 1;
        if (failed >= CODE_MAX_ATTEMPTS) {
            codeMap.remove(key);
            log.warn("spt:{} 验证码连续失败 {} 次，已作废", mask(spt), failed);
        } else {
            codeMap.put(key, new PendingCode(entry.code(), entry.expiresAt(), failed));
        }
        log.warn("spt:{} 验证码校验失败", mask(spt));
        return false;
    }

    /**
     * 生成6位数字验证码（SecureRandom，不可预测）
     */
    private String generateCode() {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < CODE_LENGTH; i++) {
            code.append(CODE_RANDOM.nextInt(10));
        }
        return code.toString();
    }
}
