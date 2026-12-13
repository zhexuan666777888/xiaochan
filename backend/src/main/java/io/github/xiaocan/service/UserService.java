package io.github.xiaocan.service;

import com.baomidou.mybatisplus.extension.service.IService;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.model.vo.UserVO;

public interface UserService extends IService<UserEntity> {


    UserEntity getByToken(String token);

    UserVO getVOByToken(String token);

    UserVO register(String spt, String code);

    /**
     * 账号密码注册（强制登录体系）：用户名唯一、密码 BCrypt 哈希存储。
     * 注册成功即登录（返回专属 token）。
     */
    UserVO registerAccount(String username, String password);

    /**
     * 账号密码登录：校验用户名与 BCrypt 密码哈希，返回该账号的 token。
     */
    UserVO login(String username, String password);

    /**
     * 修改当前登录账号的密码：先校验原密码（BCrypt），通过后更新为新哈希。
     * token 不轮换，已登录设备不受影响。
     */
    UserVO changePassword(String oldPassword, String newPassword);

    /**
     * 绑定微信推送 SPT 到当前登录账号。
     * 校验验证码通过后，将 spt 保存到当前账号下，不修改 token、不创建新用户。
     */
    UserVO bindSpt(String spt, String code);

    /**
     * 解绑当前登录账号的微信推送 SPT。
     */
    UserVO unbindSpt();

    UserEntity getByCurrentRequest();

    /**
     * 重置当前登录用户的访问 token：生成新 token 并立刻使旧 token 失效。
     * 用于 token 疑似泄露（如分享链接被转发）时的一键补救。
     */
    UserVO resetMyToken();

    /**
     * 保存指定用户的歪麦（霸王餐）token。
     * <p>
     * token 由用户从小程序抓包获得，与微信账号一一对应；保存后歪麦请求将携带该 token，
     * 不再依赖匿名请求（匿名会被上游间歇性以 code=4000010「请登录」拒绝，导致整条渠道掉线）。
     */
    void updateWaimaiToken(Integer userId, String token);

    /**
     * 保存指定用户的晓晓（优选）token。
     * <p>
     * token 为用户从小程序抓包获取的 xx-token；保存后晓晓请求将携带该 token，
     * 获取真实个人返利，避免未登录时的通用模拟占位假数据。
     */
    void updateXiaoxiaoToken(Integer userId, String token);
}
