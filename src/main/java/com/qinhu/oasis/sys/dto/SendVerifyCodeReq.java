package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import lombok.Data;

/**
 * 发送邮箱验证码请求
 *
 * @author AiKiFan
 * @date 2026-12-17
 */
@Data
public class SendVerifyCodeReq {

    /** 接收验证码的邮箱 */
    @NotBlank(message = "{validation.email.notBlank}")
    @Email(message = "{validation.email.format}")
    private String email;

    /**
     * 业务场景：reset-password（忘记密码）/ change-password（已登录改密）
     *
     * <p>不同场景的验证码互不通用，避免用一个场景的码去完成另一个场景的操作。</p>
     */
    @NotBlank(message = "{validation.scene.notBlank}")
    private String scene;
}