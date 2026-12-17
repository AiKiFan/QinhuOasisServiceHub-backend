package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改密码请求参数（已登录用户）
 *
 * <p><b>为什么旧密码是选填的：</b>用户可能在 Token 仍有效的 7 天内忘了密码，
 * 此时强制要求旧密码就把他锁在门外了。因此以「邮箱验证码」作为账号归属的证明，
 * 旧密码填了就顺带校验，没填也能改。</p>
 *
 * @author AiKiFan
 * @date 2026-12-17
 */
@Data
public class ChangePasswordReq {

    /** 当前密码（选填，填写时会校验；忘记密码时留空） */
    private String oldPassword;

    @NotBlank(message = "{validation.newPassword.notBlank}")
    @Size(min = 8, max = 50, message = "{validation.newPassword.size}")
    private String newPassword;

    /** 账号绑定的邮箱，验证码发送目标 */
    @NotBlank(message = "{validation.email.notBlank}")
    @Email(message = "{validation.email.format}")
    private String email;

    @NotBlank(message = "{validation.verifyCode.notBlank}")
    private String verifyCode;
}