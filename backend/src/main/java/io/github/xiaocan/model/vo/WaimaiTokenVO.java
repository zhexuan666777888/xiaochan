package io.github.xiaocan.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 歪麦 token 配置状态
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class WaimaiTokenVO {

    /** 是否已配置 token（未配置时歪麦为匿名请求，可能被上游间歇性要求登录） */
    private Boolean configured;

    /** 打码后的 token，仅保留头尾便于核对 */
    private String maskedToken;

    /** 保存时是否验证通过（仅保存接口返回；验证失败不影响保存） */
    private Boolean verified;

    /** 验证结果说明 */
    private String message;

    /**
     * token 是否已被上游判定失效（已配置但最近一次调用返回 4000010 请登录）。
     * 匿名状态下的「请登录」不算失效，authError 只在 configured=true 时可能出现。
     */
    private Boolean authError;

    /** 失效原因（authError=true 时返回） */
    private String authErrorMsg;
}
