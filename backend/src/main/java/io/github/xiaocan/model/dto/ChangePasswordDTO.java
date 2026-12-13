package io.github.xiaocan.model.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改密码：需携带原密码校验身份，防止改密接口被滥用接管账号。
 */
@Data
public class ChangePasswordDTO {

    @NotEmpty(message = "原密码不能为空")
    private String oldPassword;

    @NotEmpty(message = "新密码不能为空")
    @Size(min = 6, max = 64, message = "新密码长度需在 6-64 个字符之间")
    private String newPassword;
}
