package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 管理端修改用户角色请求参数（仅支持游客与译员互切）
 *
 * @author AiKiFan
 */
@Data
public class UpdateUserRoleReq {

    /** 目标角色：0=游客 1=学生译员（不允许通过该接口授予或变更管理员） */
    @NotNull(message = "{validation.role.notNull}")
    @Min(value = 0, message = "{validation.role.range}")
    @Max(value = 1, message = "{validation.role.range}")
    private Integer role;
}
