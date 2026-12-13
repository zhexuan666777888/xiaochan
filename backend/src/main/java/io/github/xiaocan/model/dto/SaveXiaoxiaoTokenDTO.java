package io.github.xiaocan.model.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 保存晓晓（优选）token 请求
 */
@Data
public class SaveXiaoxiaoTokenDTO {

    /**
     * 从小程序抓包获得的登录 xx-token，与微信账号一一对应
     */
    @NotBlank(message = "晓晓 xx-token 不能为空")
    private String token;
}
