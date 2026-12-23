package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Data;

/**
 * 用户信息更新请求 DTO
 *
 * @author AiKiFan
 * @date 2026-05-05
 */
@Data
public class UpdateUserReq {

    /** 昵称（必填，最长 20 字符） */
    @NotBlank(message = "昵称不能为空")
    @Size(max = 20, message = "昵称长度不能超过20个字符")
    private String nickname;

    /** 邮箱（可选，最长 50 字符） */
    @Email(message = "邮箱格式不正确")
    @Size(max = 50, message = "邮箱长度不能超过50个字符")
    private String email;

    /** 头像 URL（可选，Minio 对象路径） */
    @Size(max = 255, message = "头像地址长度不能超过255个字符")
    private String avatar;
}