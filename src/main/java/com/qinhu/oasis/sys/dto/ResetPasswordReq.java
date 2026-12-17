package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 忘记密码 - 重置密码请求
 *
 * <p>无需登录：用户忘记了密码，只能凭「邮箱 + 验证码」证明账号归属。</p>
 *
 * @author AiKiFan
 * @date 2026-12-17
 */
@Data
public class ResetPasswordReq {

    /** 账号（用户名或绑定手机号均可，二选一） */
    @NotBlank(message = "{validation.account.notBlank}")
    private String account;

    /** 账号绑定的邮箱 */
    @NotBlank(message = "{validation.email.notBlank}")
    @Email(message = "{validation.email.format}")
    private String email;

    @NotBlank(message = "{validation.verifyCode.notBlank}")
    private String verifyCode;

    @NotBlank(message = "{validation.newPassword.notBlank}")
    @Size(min = 8, max = 50, message = "{validation.newPassword.size}")
    @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "{validation.newPassword.complexity}")
    private String newPassword;
}