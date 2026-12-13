package io.github.xiaocan.model.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 账号密码注册（强制登录体系）。SPT 微信推送、歪麦/晓晓令牌都是注册后在设置里绑定的东西。
 */
@Data
public class RegisterAccountDTO {

    @NotEmpty(message = "用户名不能为空")
    @Size(min = 2, max = 20, message = "用户名长度需在 2-20 个字符之间")
    @Pattern(regexp = "^[\\u4e00-\\u9fa5A-Za-z0-9_]+$", message = "用户名只能包含中文、字母、数字和下划线")
    private String username;

    @NotEmpty(message = "密码不能为空")
    @Size(min = 6, max = 64, message = "密码长度需在 6-64 个字符之间")
    private String password;
}
