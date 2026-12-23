package com.qinhu.oasis.sys.controller;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.Result;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.LoginUser;
import com.qinhu.oasis.sys.dto.BindContactReq;
import com.qinhu.oasis.sys.dto.ChangePasswordReq;
import com.qinhu.oasis.sys.dto.UserInfoVO;
import com.qinhu.oasis.sys.dto.UpdateUserReq;
import com.qinhu.oasis.sys.service.SysUserService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 用户信息 REST 接口控制器（需携带有效 JWT Token）
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@RestController
@RequestMapping("/users")
@RequiredArgsConstructor
public class UserController {

    private final SysUserService sysUserService;
    private final I18nUtil i18nUtil;

    /**
     * 获取当前登录用户信息
     *
     * @return 当前用户信息视图对象
     */
    @GetMapping("/me")
    public Result<UserInfoVO> me() {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, i18nUtil.msg(ResultCode.UNAUTHORIZED));
        }
        return Result.ok(sysUserService.getUserInfo(userId));
    }

    /**
     * 更新当前登录用户信息
     * <p>支持更新昵称、邮箱、头像（需登录）</p>
     *
     * @param req 更新请求参数
     * @return 更新后的用户信息视图对象
     */
    @PutMapping("/me")
    public Result<UserInfoVO> updateMe(@Valid @RequestBody UpdateUserReq req) {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, i18nUtil.msg(ResultCode.UNAUTHORIZED));
        }
        UserInfoVO updated = sysUserService.updateUserInfo(userId, req);
        return Result.ok(updated);
    }

    /**
     * 修改密码（需登录）
     *
     * <p>以邮箱验证码作为账号归属证明，旧密码选填——Token 有效期内也可能忘记密码。
     * 修改成功后该用户所有旧 Token 立即失效，需要重新登录。</p>
     *
     * @param req 改密参数
     * @return 空数据
     */
    @PostMapping("/me/password")
    public Result<Void> changePassword(@Valid @RequestBody ChangePasswordReq req) {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, i18nUtil.msg(ResultCode.UNAUTHORIZED));
        }
        sysUserService.changePassword(userId, req);
        return Result.ok();
    }

    /**
     * 换绑手机号（需登录，凭邮箱验证码确认）
     *
     * @param req 新手机号与验证码
     * @return 空数据
     */
    @PostMapping("/me/contact")
    public Result<Void> bindContact(@Valid @RequestBody BindContactReq req) {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, i18nUtil.msg(ResultCode.UNAUTHORIZED));
        }
        sysUserService.bindContact(userId, req);
        return Result.ok();
    }
}
