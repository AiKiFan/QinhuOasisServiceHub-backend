package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.sys.dto.*;

/**
 * 用户业务服务接口
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
public interface SysUserService {

    /**
     * 用户注册
     * <p>校验用户名唯一性，BCrypt 加密密码后写入数据库</p>
     *
     * @param req 注册请求参数
     */
    void register(RegisterReq req);

    /**
     * 用户登录
     * <p>校验用户名/密码，通过后生成 JWT Token 并更新最后登录信息</p>
     *
     * @param req       登录请求参数
     * @param clientIp  客户端 IP（从 HttpServletRequest 中提取）
     * @return 包含 JWT Token 及用户基本信息的视图对象
     */
    LoginVO login(LoginReq req, String clientIp);

    /**
     * 获取当前登录用户信息
     *
     * @param userId 当前登录用户 ID
     * @return 用户信息视图对象
     */
    UserInfoVO getUserInfo(Long userId);

    /**
     * 更新当前登录用户信息
     * <p>支持更新昵称、邮箱、头像；昵称和邮箱不能为空</p>
     *
     * @param userId 当前登录用户 ID
     * @param req    更新请求参数
     * @return 更新后的用户信息视图对象
     */
    UserInfoVO updateUserInfo(Long userId, UpdateUserReq req);

    /**
     * 发送邮箱验证码
     *
     * <p>按场景（找回密码 / 已登录改密）分别限流与隔离，验证码不通用。</p>
     *
     * @param req 邮箱与场景
     */
    void sendVerifyCode(SendVerifyCodeReq req);

    /**
     * 已登录用户修改密码
     *
     * <p>以邮箱验证码作为账号归属证明，旧密码为选填（用户可能已忘记）。
     * 修改成功后该用户的所有旧 Token 立即失效。</p>
     *
     * @param userId 当前登录用户 ID
     * @param req    改密参数
     */
    void changePassword(Long userId, ChangePasswordReq req);

    /**
     * 忘记密码 - 重置密码（无需登录）
     *
     * @param req 账号、邮箱、验证码与新密码
     */
    void resetPassword(ResetPasswordReq req);

    /**
     * 换绑手机号（需登录）
     *
     * @param userId 当前登录用户 ID
     * @param req    新手机号与邮箱验证码
     */
    void bindContact(Long userId, BindContactReq req);

    /**
     * 管理端分页查询用户（支持关键词与角色筛选）
     *
     * @param keyword 关键词（用户名/昵称/手机号/邮箱），可为空
     * @param role    角色筛选（0游客 1学生译员 2管理员），可为空
     * @param page    页码（从 1 开始）
     * @param size    每页条数
     * @return 用户分页结果
     */
    PageResult<AdminUserVO> adminListUsers(String keyword, Integer role, int page, int size);

    /**
     * 管理端切换普通用户角色（仅支持游客 0 与译员 1 互切）
     * <p>译员切回游客时暂停已通过档案；游客切回译员时恢复已暂停档案；旧 Token 立即失效。</p>
     *
     * @param targetUserId 目标用户 ID
     * @param newRole      目标角色
     * @param operatorId   操作管理员 ID
     */
    void adminUpdateRole(Long targetUserId, Integer newRole, Long operatorId);

    /**
     * 管理端软删除普通用户，并暂停其已通过档案
     *
     * @param targetUserId 目标用户 ID
     * @param operatorId   操作管理员 ID
     */
    void adminDeleteUser(Long targetUserId, Long operatorId);
}
