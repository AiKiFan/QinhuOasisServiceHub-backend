package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import lombok.Data;

/**
 * 换绑手机号 / 邮箱请求
 *
 * <p>换绑是敏感操作：新手机号会直接搜到，验证码也发到新邮箱，
 * 若泄露即等于账号被接管。因此换绑要求<b>邮箱验证码</b>作为二次确认。</p>
 *
 * @author AiKiFan
 * @date 2026-12-17
 */
@Data
public class BindContactReq {

    /** 新手机号 */
    @NotBlank(message = "{validation.phone.notBlank}")
    @Pattern(regexp = "^1[3-9]\\d{9}$", message = "{validation.phone.format}")
    private String phone;

    /** 当前账号绑定的邮箱，验证码发送目标 */
    @NotBlank(message = "{validation.email.notBlank}")
    @Email(message = "{validation.email.format}")
    private String email;

    @NotBlank(message = "{validation.verifyCode.notBlank}")
    private String verifyCode;
}