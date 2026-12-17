package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户注册请求参数
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Data
public class RegisterReq {

    @NotBlank(message = "用户名不能为空")
    @Size(min = 4, max = 20, message = "用户名长度须在 4-20 个字符之间")
    @Pattern(regexp = "^[a-zA-Z0-9_]+$", message = "用户名只能包含字母、数字和下划线")
    private String username;

    @NotBlank(message = "{validation.password.notBlank}")
    @Size(min = 8, max = 50, message = "{validation.password.size}")
    @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "{validation.password.complexity}")
    private String password;

    /** 昵称（可选，不填默认与用户名相同） */
    private String nickname;

    /**
     * 手机号（必填，唯一）
     *
     * <p>作为账号找回与联系的重要凭据，注册时必须填写。
     * 历史账号若为空，由数据迁移脚本补录。</p>
     */
    @NotBlank(message = "{validation.phone.notBlank}")
    @Pattern(regexp = "^1[3-9]\\d{9}$", message = "{validation.phone.format}")
    private String phone;

    /**
     * 邮箱（必填，唯一）
     *
     * <p>找回密码的验证码发到这里，所以不能空缺——否则该账号一旦忘记密码就无法自助找回。</p>
     */
    @NotBlank(message = "{validation.email.notBlank}")
    @Email(message = "{validation.email.format}")
    private String email;
}
