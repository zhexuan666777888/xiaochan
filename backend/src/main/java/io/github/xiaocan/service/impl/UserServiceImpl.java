package io.github.xiaocan.service.impl;

import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import io.github.xiaocan.config.AuthException;
import io.github.xiaocan.config.BusinessException;
import io.github.xiaocan.config.SystemConfig;
import io.github.xiaocan.mapper.UserMapper;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.UserVO;
import io.github.xiaocan.service.SptService;
import io.github.xiaocan.service.UserService;
import jakarta.annotation.Resource;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.util.UUID;

@Service
public class UserServiceImpl extends ServiceImpl<UserMapper, UserEntity> implements UserService {

    @Resource
    private SptService sptService;

    @Resource
    private SystemConfig systemConfig;

    /** 登录 token 长度：完整 UUID 的 32 位十六进制（128 bit），旧版截 16 位熵偏低 */
    private static String newToken() {
        return UUID.randomUUID().toString().replace("-", "");
    }

    @Override
    public UserVO register(String spt, String code) {
        // 先区分"验证码未发送/已过期"与"验证码填错"：
        // 验证码只存在内存里，后端重启后会全部失效，若统一报"验证码错误"，
        // 用户会反复怀疑自己输错（也掩盖了真正的 token/SPT 问题）。
        if (!sptService.hasPendingCode(spt)) {
            throw new BusinessException("验证码不存在或已过期（验证码保存在内存中，服务重启后会失效）。请重新点击「发送验证码」。");
        }
        if (!sptService.checkSptCode(spt, code)) {
            throw new BusinessException("验证码错误");
        }
        // 如果该 spt 已经存在，直接返回已绑定的用户信息
        UserEntity existingBySpt = this.lambdaQuery().eq(UserEntity::getSpt, spt).oneOpt().orElse(null);
        if (existingBySpt != null) {
            return UserVO.fromEntity(existingBySpt);
        }

        UserEntity currentUser = null;
        try {
            currentUser = getByCurrentRequest();
        } catch (Exception ignored) {
            // 公网模式（local-mode=false）下匿名注册请求没有 token：直接走"独立新用户"分支
        }
        // 仅当当前是初始默认单机用户(id=1)且尚未被机主绑定过时，才升级当前账号，无缝保留机主已有的地址和监控
        UserEntity user1InDb = this.getById(1);
        if (currentUser != null && currentUser.getId() != null && currentUser.getId() == 1
            && user1InDb != null && ("default_local_token".equals(user1InDb.getToken()) || !org.springframework.util.StringUtils.hasText(user1InDb.getSpt()) || "local_spt".equals(user1InDb.getSpt()))) {
            user1InDb.setSpt(spt);
            user1InDb.setToken(newToken());
            this.updateById(user1InDb);
            return UserVO.fromEntity(user1InDb);
        }

        // 部署到服务器后，其他外部访客输入各自的 SPT，均独立创建全新用户与独立 Token
        UserEntity user = new UserEntity();
        user.setSpt(spt);
        user.setToken(newToken());
        save(user);
        return UserVO.fromEntity(user);
    }

    @Override
    public UserVO registerAccount(String username, String password) {
        String name = username == null ? "" : username.trim();
        UserEntity existing = this.lambdaQuery().eq(UserEntity::getUsername, name).oneOpt().orElse(null);
        if (existing != null) {
            throw new BusinessException("用户名已被占用，请换一个");
        }
        UserEntity user = new UserEntity();
        user.setUsername(name);
        // BCrypt 自带随机盐，永不明文落库
        user.setPasswordHash(cn.hutool.crypto.digest.BCrypt.hashpw(password, cn.hutool.crypto.digest.BCrypt.gensalt()));
        user.setToken(newToken());
        save(user);
        return UserVO.fromEntity(user);
    }

    @Override
    public UserVO login(String username, String password) {
        String name = username == null ? "" : username.trim();
        UserEntity user = this.lambdaQuery().eq(UserEntity::getUsername, name).oneOpt()
                .orElseThrow(() -> new BusinessException("用户名或密码错误"));
        if (user.getPasswordHash() == null
                || !cn.hutool.crypto.digest.BCrypt.checkpw(password, user.getPasswordHash())) {
            throw new BusinessException("用户名或密码错误");
        }
        if (!StringUtils.hasText(user.getToken())) {
            user.setToken(newToken());
            this.updateById(user);
        }
        return UserVO.fromEntity(user);
    }

    @Override
    public UserVO changePassword(String oldPassword, String newPassword) {
        UserEntity user = getByCurrentRequest();
        if (user == null || user.getId() == null) {
            throw new AuthException("请先登录账号");
        }
        // 老 SPT 注册账号没有密码（passwordHash 为空），改密无从校验，提示先走 Token 登录后联系重置
        if (user.getPasswordHash() == null
                || !cn.hutool.crypto.digest.BCrypt.checkpw(oldPassword == null ? "" : oldPassword, user.getPasswordHash())) {
            throw new BusinessException("原密码不正确");
        }
        user.setPasswordHash(cn.hutool.crypto.digest.BCrypt.hashpw(newPassword, cn.hutool.crypto.digest.BCrypt.gensalt()));
        updateById(user);
        return UserVO.fromEntity(user);
    }

    @Override
    public UserVO bindSpt(String spt, String code) {
        if (!StringUtils.hasText(spt)) {
            throw new BusinessException("SPT 不能为空");
        }
        String sptTrimmed = spt.trim();
        if (sptTrimmed.startsWith("UID_")) {
            throw new BusinessException("您输入的是 WxPusher 用户 UID，极简推送必须输入以 SPT_ 开头的令牌");
        }
        if (!sptTrimmed.startsWith("SPT_")) {
            throw new BusinessException("SPT 格式不正确，极简推送令牌必须以 SPT_ 开头，请微信扫码获取");
        }
        if (!sptService.hasPendingCode(sptTrimmed)) {
            throw new BusinessException("验证码不存在或已过期（验证码5分钟有效，服务重启后会失效），请重新点击「发送验证码」");
        }
        if (!sptService.checkSptCode(sptTrimmed, code)) {
            throw new BusinessException("验证码错误");
        }
        UserEntity currentUser = getByCurrentRequest();
        if (currentUser == null || currentUser.getId() == null) {
            throw new AuthException("请先登录账号");
        }
        // 若该 SPT 原本绑定在其他账号身上，释放旧账号的绑定
        this.lambdaUpdate()
                .set(UserEntity::getSpt, null)
                .eq(UserEntity::getSpt, sptTrimmed)
                .ne(UserEntity::getId, currentUser.getId())
                .update();

        currentUser.setSpt(sptTrimmed);
        this.updateById(currentUser);
        return UserVO.fromEntity(currentUser);
    }

    @Override
    public UserVO unbindSpt() {
        UserEntity currentUser = getByCurrentRequest();
        if (currentUser == null || currentUser.getId() == null) {
            throw new AuthException("请先登录账号");
        }
        this.lambdaUpdate()
                .set(UserEntity::getSpt, null)
                .eq(UserEntity::getId, currentUser.getId())
                .update();
        currentUser.setSpt(null);
        return UserVO.fromEntity(currentUser);
    }

    @Override
    public UserVO resetMyToken() {
        UserEntity user = getByCurrentRequest();
        if (user == null || user.getId() == null) {
            throw new BusinessException("当前用户不存在，无法重置 token");
        }
        user.setToken(newToken());
        updateById(user);
        return UserVO.fromEntity(user);
    }

    private static final UserEntity DEFAULT_USER;
    static {
        DEFAULT_USER = new UserEntity();
        DEFAULT_USER.setId(1);
        DEFAULT_USER.setToken("default_local_token");
        DEFAULT_USER.setSpt("local_spt");
    }

    /**
     * 按 token 查用户。
     * <p>
     * 语义收紧（2026-09-26）：只有「空 token / default_local_token」才落 DEFAULT_USER(本机免登录模式)，
     * <b>其它未知 token 一律报错</b>。旧实现对任何查不到的 token 都静默降级为 DEFAULT_USER(id=1)，
     * 等于公网上任何人随便编一个 token 就能以机主身份读写数据（地址/监控/收藏/推送绑定）。
     * 本地模式不受影响：浏览器默认存的就是 default_local_token，走第一分支。
     * <p>
     * 2026-09-29 补充：库中已无 default_local_token 行（id=1 曾被注册流程升级为随机 token）时，
     * 兜底改为回源数据库 id=1 机主行，而不是内存静态 DEFAULT_USER——静态对象身上
     * waimai_token/xiaoxiao_token 恒为 NULL，导致本机模式下歪麦/晓晓页签永远显示「未配置」。
     * id=1 与静态兜底是同一位机主（同 id 同数据），写路径本就落在 id=1，语义不变。
     */
    @Override
    public UserEntity getByToken(String token) {
        if (!StringUtils.hasText(token) || "default_local_token".equals(token)) {
            // 公网模式：匿名一律 401，杜绝"不带 token = 机主身份"的裸奔
            if (!systemConfig.isAuthLocalMode()) {
                throw new AuthException("请先登录：点击右上角「设置」注册或粘贴已有 Token");
            }
            return this.lambdaQuery().eq(UserEntity::getToken, "default_local_token").oneOpt()
                    .or(() -> java.util.Optional.ofNullable(this.getById(1)))
                    .orElse(DEFAULT_USER);
        }
        return this.lambdaQuery().eq(UserEntity::getToken, token).oneOpt()
                .orElseThrow(() -> new AuthException("Token 不存在或已失效，请检查或重新注册"));
    }

    @Override
    public UserVO getVOByToken(String token) {
        return UserVO.fromEntity(getByToken(token));
    }

    @Override
    public UserEntity getByCurrentRequest() {
        ServletRequestAttributes requestAttributes = (ServletRequestAttributes) RequestContextHolder.getRequestAttributes();
        if (requestAttributes == null) {
            return DEFAULT_USER;
        }
        HttpServletRequest request = requestAttributes.getRequest();
        String token = request.getHeader("token");
        if (!StringUtils.hasText(token)) {
            token = request.getParameter("token");
        }
        return getByToken(token);
    }

    @Override
    public void updateWaimaiToken(Integer userId, String token) {
        if (userId == null) {
            throw new BusinessException("当前用户不存在，无法保存歪麦 token");
        }
        UserEntity user = getById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在，无法保存歪麦 token");
        }
        user.setWaimaiToken(token);
        updateById(user);
    }

    @Override
    public void updateXiaoxiaoToken(Integer userId, String token) {
        if (userId == null) {
            throw new BusinessException("当前用户不存在，无法保存晓晓 token");
        }
        UserEntity user = getById(userId);
        if (user == null) {
            throw new BusinessException("用户不存在，无法保存晓晓 token");
        }
        user.setXiaoxiaoToken(token);
        updateById(user);
    }
}
