package com.qinhu.oasis.sys.controller;

import com.qinhu.oasis.common.constant.UserRole;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.Result;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.LoginUser;
import com.qinhu.oasis.sys.dto.AdminUserVO;
import com.qinhu.oasis.sys.dto.UpdateUserRoleReq;
import com.qinhu.oasis.sys.service.SysUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 管理端用户管理 REST 接口（仅管理员可用）
 *
 * @author AiKiFan
 */
@RestController
@RequestMapping("/admin/users")
@RequiredArgsConstructor
public class AdminUserController {

    private final SysUserService sysUserService;
    private final I18nUtil i18nUtil;

    /**
     * 分页查询用户列表
     *
     * @param keyword 关键词（用户名/昵称/手机号/邮箱）
     * @param role    角色筛选：0=游客 1=学生译员 2=管理员
     * @param page    页码，默认 1
     * @param size    每页条数，默认 20
     * @return 用户分页数据
     */
    @GetMapping
    public Result<PageResult<AdminUserVO>> listUsers(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer role,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int size) {
        requireAdmin();
        return Result.ok(sysUserService.adminListUsers(keyword, role, page, size));
    }

    /**
     * 切换普通用户角色（0=游客，1=学生译员）
     *
     * @param id  目标用户 ID
     * @param req 目标角色
     * @return 空数据
     */
    @PutMapping("/{id}/role")
    public Result<Void> updateRole(@PathVariable Long id, @Valid @RequestBody UpdateUserRoleReq req) {
        Long adminId = requireAdmin();
        sysUserService.adminUpdateRole(id, req.getRole(), adminId);
        return Result.ok();
    }

    /**
     * 软删除普通用户
     *
     * @param id 目标用户 ID
     * @return 空数据
     */
    @DeleteMapping("/{id}")
    public Result<Void> deleteUser(@PathVariable Long id) {
        Long adminId = requireAdmin();
        sysUserService.adminDeleteUser(id, adminId);
        return Result.ok();
    }

    private Long requireAdmin() {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, i18nUtil.msg(ResultCode.UNAUTHORIZED));
        }
        Integer role = LoginUser.getRole();
        if (role == null || role != UserRole.ADMIN) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg(ResultCode.FORBIDDEN));
        }
        return userId;
    }
}
