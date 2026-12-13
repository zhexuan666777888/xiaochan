package io.github.xiaocan.model.dto;

import jakarta.validation.constraints.NotEmpty;
import lombok.Data;

@Data
public class BindSptDTO {
    @NotEmpty(message = "SPT 令牌不能为空")
    private String spt;

    @NotEmpty(message = "验证码不能为空")
    private String code;
}
