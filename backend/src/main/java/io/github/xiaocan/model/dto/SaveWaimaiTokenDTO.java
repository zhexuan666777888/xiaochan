package io.github.xiaocan.model.dto;

import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 保存歪麦（霸王餐）token 请求
 */
@Data
public class SaveWaimaiTokenDTO {

    /**
     * 从小程序抓包获得的登录 token，与微信账号一一对应
     */
    @NotBlank(message = "歪麦 token 不能为空")
    private String token;
}
