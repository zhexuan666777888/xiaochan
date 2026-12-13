package io.github.xiaocan.controller;

import io.github.xiaocan.http.XiaoxiaoHttp;
import io.github.xiaocan.model.BaseResult;
import io.github.xiaocan.model.dto.RegisterUserDTO;
import io.github.xiaocan.model.dto.SaveWaimaiTokenDTO;
import io.github.xiaocan.model.dto.SaveXiaoxiaoTokenDTO;
import io.github.xiaocan.model.dto.WmmtShopListDTO;
import io.github.xiaocan.model.vo.UserVO;
import io.github.xiaocan.model.vo.WaimaiTokenVO;
import io.github.xiaocan.model.vo.XiaoxiaoTokenVO;
import io.github.xiaocan.service.SptService;
import io.github.xiaocan.service.UserService;
import io.github.xiaocan.service.WmmtService;
import io.github.xiaocan.model.entity.UserEntity;
import jakarta.annotation.Resource;
import jakarta.validation.Valid;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

/**
 * @author wangxiaodong
 * @date 2026/4/15
 */
@RestController
@RequestMapping(value = "/api/user")
@Validated
public class UserController {

    @Resource
    private UserService userService;
    @Resource
    private SptService sptService;
    @Resource
    private WmmtService wmmtService;

    /**
     * 用户注册接口
     * @return 注册成功返回用户信息（包含token）
     */
    @PostMapping("/register")
    public BaseResult<UserVO> register(@RequestBody RegisterUserDTO dto) {
        return BaseResult.ok(userService.register(dto.getSpt(), dto.getCode()));
    }

    // ===== 账号密码注册/登录（强制登录体系）=====

    /** 防爆破频控：同一 IP 注册每分钟 2 次、登录每分钟 5 次 */
    private static final java.util.Map<String, java.util.ArrayDeque<Long>> AUTH_RATE_MAP = new java.util.concurrent.ConcurrentHashMap<>();

    private void checkAuthRate(String action, int limitPerMinute) {
        String ip = currentClientIp();
        String key = action + "|" + ip;
        long now = System.currentTimeMillis();
        java.util.ArrayDeque<Long> stamps = AUTH_RATE_MAP.computeIfAbsent(key, k -> new java.util.ArrayDeque<>());
        synchronized (stamps) {
            while (!stamps.isEmpty() && now - stamps.peekFirst() > 60_000L) {
                stamps.pollFirst();
            }
            if (stamps.size() >= limitPerMinute) {
                throw new io.github.xiaocan.config.BusinessException("操作太频繁，请 1 分钟后再试");
            }
            stamps.addLast(now);
        }
        if (AUTH_RATE_MAP.size() > 2000) {
            AUTH_RATE_MAP.keySet().removeIf(k -> {
                java.util.ArrayDeque<Long> q = AUTH_RATE_MAP.get(k);
                return q == null || q.isEmpty() || now - q.peekLast() > 300_000L;
            });
        }
    }

    private static String currentClientIp() {
        try {
            jakarta.servlet.http.HttpServletRequest request =
                    ((org.springframework.web.context.request.ServletRequestAttributes)
                            org.springframework.web.context.request.RequestContextHolder.getRequestAttributes()).getRequest();
            String forwarded = request.getHeader("X-Forwarded-For");
            if (forwarded != null && !forwarded.isBlank()) {
                return forwarded.split(",")[0].trim();
            }
            return request.getRemoteAddr();
        } catch (Exception e) {
            return "unknown";
        }
    }

    /**
     * 账号密码注册：用户名 + 密码（BCrypt 哈希存储）。注册成功即登录，返回专属 token。
     * 微信推送（SPT）、歪麦/晓晓令牌都是注册后在「账号」弹窗里绑定的东西，注册时不强制。
     */
    @PostMapping("/register-account")
    public BaseResult<UserVO> registerAccount(@Valid @RequestBody io.github.xiaocan.model.dto.RegisterAccountDTO dto) {
        checkAuthRate("register", 2);
        return BaseResult.ok(userService.registerAccount(dto.getUsername(), dto.getPassword()));
    }

    /**
     * 账号密码登录：校验通过返回该账号的 token。
     */
    @PostMapping("/login")
    public BaseResult<UserVO> login(@Valid @RequestBody io.github.xiaocan.model.dto.LoginDTO dto) {
        checkAuthRate("login", 5);
        return BaseResult.ok(userService.login(dto.getUsername(), dto.getPassword()));
    }

    /**
     * 修改当前登录账号的密码：需携带原密码校验身份。token 不轮换，已登录设备不受影响。
     */
    @PostMapping("/change-password")
    public BaseResult<UserVO> changePassword(@Valid @RequestBody io.github.xiaocan.model.dto.ChangePasswordDTO dto) {
        return BaseResult.ok(userService.changePassword(dto.getOldPassword(), dto.getNewPassword()));
    }

    /**
     * 发送验证码接口
     * @param spt 用户SPT
     * @return 发送结果
     */
    @PostMapping("/sendSptCode")
    public BaseResult<Void> sendSptCode(@RequestParam String spt) {
        sptService.sendSptCode(spt);
        return BaseResult.ok();
    }

    /**
     * 绑定微信推送 SPT 到当前登录账号
     */
    @PostMapping("/bind-spt")
    public BaseResult<UserVO> bindSpt(@Valid @RequestBody io.github.xiaocan.model.dto.BindSptDTO dto) {
        return BaseResult.ok(userService.bindSpt(dto.getSpt(), dto.getCode()));
    }

    /**
     * 解绑当前登录账号的微信推送 SPT
     */
    @PostMapping("/unbind-spt")
    public BaseResult<UserVO> unbindSpt() {
        return BaseResult.ok(userService.unbindSpt());
    }

    /**
     * 登录接口
     * @param token 验证码/Token。优先取 query 参数（旧分享链接兼容），否则取请求头 token
     *              （前端拦截器自动附带）。优先走请求头，token 不落 URL/访问日志。
     * @return 登录成功返回用户信息（包含token）
     */
    @GetMapping("/getUserInfo")
    public BaseResult<UserVO> getUserInfo(@RequestParam(required = false) String token,
                                          @RequestHeader(value = "token", required = false) String headerToken) {
        String value = StringUtils.hasText(token) ? token : headerToken;
        if (!StringUtils.hasText(value)) {
            throw new io.github.xiaocan.config.BusinessException("Token 不能为空");
        }
        UserEntity user = userService.getByToken(value);
        if (!"default_local_token".equals(value) && ("default_local_token".equals(user.getToken()) || user.getId() == null)) {
            throw new io.github.xiaocan.config.BusinessException("Token 不存在或已失效，请检查或重新注册");
        }
        return BaseResult.ok(UserVO.fromEntity(user));
    }

    /**
     * 重置当前用户的访问 token：生成新 token、旧 token 立即失效。
     * 用于 token 疑似泄露（分享链接被转发等）时的一键补救；前端拿到新 token 后
     * 替换 localStorage 并刷新页面。
     */
    @PostMapping("/reset-token")
    public BaseResult<UserVO> resetToken() {
        return BaseResult.ok(userService.resetMyToken());
    }

    /**
     * 查询当前用户的歪麦 token 配置状态（打码展示）。
     * <p>
     * 未配置时歪麦以匿名请求访问上游，会被间歇性以 code=4000010「请登录」拒绝，
     * 导致歪麦搜索/比例返/满减监控整条渠道掉线——把这个状态直接摆出来，不再靠猜。
     */
    @GetMapping("/waimai-token")
    public BaseResult<WaimaiTokenVO> getWaimaiTokenStatus() {
        UserEntity user = userService.getByCurrentRequest();
        WaimaiTokenVO vo = buildWaimaiTokenVO(user == null ? null : user.getWaimaiToken());
        if (user != null && Boolean.TRUE.equals(vo.getConfigured())) {
            String authError = wmmtService.getWaimaiAuthError(user.getId());
            if (authError != null) {
                vo.setAuthError(true);
                vo.setAuthErrorMsg(authError);
            }
        }
        return BaseResult.ok(vo);
    }

    /**
     * 保存并立刻验证歪麦 token。
     * <p>
     * token 由用户从小程序抓包获得（与微信账号一一对应）。保存后带 token 调一次歪麦列表
     * 验证是否被上游接受；<b>验证失败不回滚保存</b>——上游可能只是暂时抖动，token 本身以
     * 抓包到的为准，用户可稍后在歪麦页签实际搜索复核。
     */
    @PostMapping("/waimai-token")
    public BaseResult<WaimaiTokenVO> saveWaimaiToken(@Valid @RequestBody SaveWaimaiTokenDTO dto) {
        String token = dto.getToken() == null ? "" : dto.getToken().trim();
        if (!StringUtils.hasText(token)) {
            throw new io.github.xiaocan.config.BusinessException("歪麦 token 不能为空");
        }
        if (token.length() > 255) {
            throw new io.github.xiaocan.config.BusinessException("token 长度超过 255，请确认复制的是请求头 token 字段的值");
        }
        UserEntity user = userService.getByCurrentRequest();
        userService.updateWaimaiToken(user.getId(), token);

        WaimaiTokenVO vo = buildWaimaiTokenVO(token);
        try {
            WmmtShopListDTO probe = new WmmtShopListDTO();
            probe.setLongitude("119.940028");
            probe.setLatitude("32.478346");
            wmmtService.getShopList(token, probe);
            vo.setVerified(true);
            vo.setMessage("已保存并验证通过：歪麦接口接受该 token，匿名时的间歇性「请登录」将不再影响该渠道。");
        } catch (Exception e) {
            vo.setVerified(false);
            vo.setMessage("已保存，但验证未通过：" + e.getMessage()
                    + "。可能是 token 已失效或上游暂时抖动，可稍后在歪麦页签实际搜索复核。");
        }
        return BaseResult.ok(vo);
    }

    /**
     * 查询当前用户的晓晓 token 配置状态（打码展示）。
     */
    @GetMapping("/xiaoxiao-token")
    public BaseResult<XiaoxiaoTokenVO> getXiaoxiaoTokenStatus() {
        UserEntity user = userService.getByCurrentRequest();
        String token = user == null ? null : user.getXiaoxiaoToken();
        XiaoxiaoTokenVO vo = buildXiaoxiaoTokenVO(token);
        return BaseResult.ok(vo);
    }

    /**
     * 保存并验证晓晓 token。
     */
    @PostMapping("/xiaoxiao-token")
    public BaseResult<XiaoxiaoTokenVO> saveXiaoxiaoToken(@Valid @RequestBody SaveXiaoxiaoTokenDTO dto) {
        String token = dto.getToken() == null ? "" : dto.getToken().trim();
        if (!StringUtils.hasText(token)) {
            throw new io.github.xiaocan.config.BusinessException("晓晓 token 不能为空");
        }
        UserEntity user = userService.getByCurrentRequest();
        userService.updateXiaoxiaoToken(user.getId(), token);

        XiaoxiaoTokenVO vo = buildXiaoxiaoTokenVO(token);
        try {
            XiaoxiaoHttp.XiaoxiaoPageVO probe = XiaoxiaoHttp.getTaskList(token, "31.57", "120.30", 1, 1, null, null, null, "320206");
            if (probe != null && probe.getStoreInfos() != null && !probe.getStoreInfos().isEmpty()) {
                vo.setVerified(true);
                vo.setMessage("已保存并验证通过：成功连接晓晓平台并解密数据。");
            } else {
                vo.setVerified(false);
                vo.setMessage("已保存，但验证时未能获取到有效门店数据，请确认 token 是否有效。");
            }
        } catch (Exception e) {
            vo.setVerified(false);
            vo.setMessage("已保存，但验证异常：" + e.getMessage());
        }
        return BaseResult.ok(vo);
    }

    private static XiaoxiaoTokenVO buildXiaoxiaoTokenVO(String token) {
        boolean configured = StringUtils.hasText(token);
        return XiaoxiaoTokenVO.builder()
                .configured(configured)
                .maskedToken(configured ? maskToken(token) : null)
                .build();
    }

    private static WaimaiTokenVO buildWaimaiTokenVO(String token) {
        boolean configured = StringUtils.hasText(token);
        return WaimaiTokenVO.builder()
                .configured(configured)
                .maskedToken(configured ? maskToken(token) : null)
                .build();
    }

    /** 打码：仅保留头尾各 4 字符便于核对身份 */
    private static String maskToken(String token) {
        if (token.length() <= 10) {
            return token.substring(0, Math.min(4, token.length())) + "****";
        }
        return token.substring(0, 4) + "****" + token.substring(token.length() - 4);
    }
}
