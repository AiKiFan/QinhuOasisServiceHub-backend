package com.qinhu.oasis.sys.dto;

import lombok.Data;

import java.time.LocalDateTime;

/**
 * 管理端用户列表视图对象
 *
 * @author AiKiFan
 */
@Data
public class AdminUserVO {

    private Long id;
    private String username;
    private String nickname;
    private String phone;
    private String email;
    private String avatar;
    /** 用户角色：0-游客 1-学生译员 2-管理员 */
    private Integer role;
    /** 账号状态：0-禁用 1-正常 */
    private Integer status;
    /** 译员档案审核状态（0待审核 1已通过 2已拒绝 3已暂停），无档案时为 null */
    private Integer profileStatus;
    private LocalDateTime lastLoginTime;
    private LocalDateTime createTime;
}
