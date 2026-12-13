package io.github.xiaocan.model.vo;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * 晓晓 token 配置状态
 */
@Data
@Builder
@AllArgsConstructor
@NoArgsConstructor
public class XiaoxiaoTokenVO {

    /** 是否已配置 token */
    private Boolean configured;

    /** 打码后的 token，仅保留头尾便于核对 */
    private String maskedToken;

    /** 保存时是否验证通过 */
    private Boolean verified;

    /** 验证结果说明 */
    private String message;

    /** token 是否已被上游判定失效 */
    private Boolean authError;

    /** 失效原因 */
    private String authErrorMsg;
}
