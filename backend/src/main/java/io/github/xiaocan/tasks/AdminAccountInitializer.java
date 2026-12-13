package io.github.xiaocan.tasks;

import cn.hutool.crypto.digest.BCrypt;
import io.github.xiaocan.model.entity.UserEntity;
import io.github.xiaocan.service.UserService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.UUID;

/**
 * 启动时检查并初始化管理员账号。
 * 新环境仅在明确配置初始密码时创建管理员，避免公开默认口令。
 * 幂等设计：若 admin 账号已存在，则绝不覆盖现有密码或凭据。
 */
@Slf4j
@Component
@Order(20)
public class AdminAccountInitializer implements ApplicationRunner {

    private final UserService userService;

    @org.springframework.beans.factory.annotation.Value("${system.initial-admin-password:}")
    private String initialPassword;

    public AdminAccountInitializer(UserService userService) {
        this.userService = userService;
    }

    @Override
    public void run(ApplicationArguments args) {
        try {
            UserEntity admin = userService.lambdaQuery()
                    .eq(UserEntity::getUsername, "admin")
                    .oneOpt()
                    .orElse(null);

            if (admin != null) {
                log.info("【管理员账号】已存在管理员账号 (id={}, username={})", admin.getId(), admin.getUsername());
                return;
            }

            if (!StringUtils.hasText(initialPassword)) {
                log.info("【管理员账号】未配置 INITIAL_ADMIN_PASSWORD，跳过自动创建；可通过注册页创建账号");
                return;
            }
            if (initialPassword.length() < 12 || initialPassword.length() > 64) {
                throw new IllegalArgumentException("INITIAL_ADMIN_PASSWORD 必须为 12 至 64 位");
            }

            // 若 id=1 的初始单机账号未设置用户名，直接将其升级为 admin，以保留已有地址与监控配置
            UserEntity user1 = userService.getById(1);
            if (user1 != null && !StringUtils.hasText(user1.getUsername())) {
                user1.setUsername("admin");
                user1.setPasswordHash(BCrypt.hashpw(initialPassword, BCrypt.gensalt()));
                if (!StringUtils.hasText(user1.getToken()) || "default_local_token".equals(user1.getToken())) {
                    user1.setToken(UUID.randomUUID().toString().replace("-", ""));
                }
                userService.updateById(user1);
                log.info("【管理员账号】已将默认初始账号 (id=1) 升级为管理员账号，使用已配置的初始密码");
            } else {
                UserEntity newAdmin = new UserEntity();
                newAdmin.setUsername("admin");
                newAdmin.setPasswordHash(BCrypt.hashpw(initialPassword, BCrypt.gensalt()));
                newAdmin.setToken(UUID.randomUUID().toString().replace("-", ""));
                userService.save(newAdmin);
                log.info("【管理员账号】已新建管理员账号，使用已配置的初始密码");
            }
        } catch (Exception e) {
            log.error("【管理员账号】初始化管理员账号异常: {}", e.getMessage(), e);
        }
    }
}
