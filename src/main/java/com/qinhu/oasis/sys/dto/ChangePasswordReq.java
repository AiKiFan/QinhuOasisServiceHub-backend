package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 修改密码请求参数（已登录用户）
 *
 * <p><b>为什么不要求当前密码：</b>账号归属由「邮箱验证码」证明，而「忘记密码」这条旁路
 * 只需账号 + 邮箱 + 验证码就能改密，从不需要旧密码。因此在改密页额外要求旧密码
 * 挡不住任何攻击，只是多余的 UX 负担。</p>
 *
 * @author AiKiFan
 * @date 2026-12-17
 */
@Data
public class ChangePasswordReq {

    @NotBlank(message = "{validation.newPassword.notBlank}")
    @Size(min = 8, max = 50, message = "{validation.newPassword.size}")
    @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "{validation.newPassword.complexity}")
    private String newPassword;

    /** 账号绑定的邮箱，验证码发送目标 */
    @NotBlank(message = "{validation.email.notBlank}")
    @Email(message = "{validation.email.format}")
    private String email;

    @NotBlank(message = "{validation.verifyCode.notBlank}")
    private String verifyCode;
}