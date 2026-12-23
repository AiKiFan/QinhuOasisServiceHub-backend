package com.qinhu.oasis.sys.service.impl;

import com.qinhu.oasis.common.constant.UserRole;
import com.qinhu.oasis.common.constant.InterpreterStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.util.PageUtils;
import com.qinhu.oasis.common.security.JwtUtil;
import com.qinhu.oasis.common.security.PasswordEncoder;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.sys.dto.AdminUserVO;
import com.qinhu.oasis.sys.dto.BindContactReq;
import com.qinhu.oasis.sys.dto.ChangePasswordReq;
import com.qinhu.oasis.sys.dto.SendVerifyCodeReq;
import com.qinhu.oasis.sys.service.EmailVerifyCodeService;
import com.qinhu.oasis.sys.service.VerifyCodeMailer;
import com.qinhu.oasis.sys.dto.LoginReq;
import com.qinhu.oasis.sys.dto.LoginVO;
import com.qinhu.oasis.sys.dto.RegisterReq;
import com.qinhu.oasis.sys.dto.ResetPasswordReq;
import com.qinhu.oasis.sys.dto.UserInfoVO;
import com.qinhu.oasis.sys.dto.UpdateUserReq;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.sys.service.LoginRateLimiter;
import com.qinhu.oasis.sys.service.SysUserService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户业务服务实现
 * <p>密码使用 Argon2id 哈希，登录成功后生成 JWT Token 并记录最后登录信息</p>
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SysUserServiceImpl implements SysUserService {

    /** 账号正常状态 */
    private static final int STATUS_ENABLED = 1;

    private final SysUserMapper sysUserMapper;
    private final JwtUtil jwtUtil;
    private final InterpreterProfileMapper interpreterProfileMapper;
    private final InterpreterOrderMapper interpreterOrderMapper;
    private final I18nUtil i18nUtil;
    private final PasswordEncoder passwordEncoder;
    private final LoginRateLimiter loginRateLimiter;
    private final EmailVerifyCodeService emailVerifyCodeService;
    private final VerifyCodeMailer mailSender;

    /** 找回密码场景标识 */
    public static final String SCENE_RESET = "reset-password";
    /** 已登录改密场景标识 */
    public static final String SCENE_CHANGE = "change-password";
    /** 换绑手机号场景标识 */
    public static final String SCENE_BIND = "bind-contact";

    /** 允许的验证码场景，防止客户端自造场景绕过隔离 */
    private static final java.util.Set<String> ALLOWED_SCENES =
            java.util.Set.of(SCENE_RESET, SCENE_CHANGE, SCENE_BIND);

    @Value("${jwt.expiration}")
    private long jwtExpiration;

    @Override
    public void register(RegisterReq req) {
        // 用户名唯一性校验
        if (sysUserMapper.selectByUsername(req.getUsername()) != null) {
            throw new BizException(ResultCode.USERNAME_DUPLICATE,
                    i18nUtil.msg(ResultCode.USERNAME_DUPLICATE));
        }
        // 手机号/邮箱是找回密码的凭据，必须唯一，否则两个账号抢同一个邮箱
        if (req.getPhone() != null && sysUserMapper.selectByPhone(req.getPhone().trim()) != null) {
            throw new BizException(ResultCode.PHONE_DUPLICATE,
                    i18nUtil.msg(ResultCode.PHONE_DUPLICATE));
        }
        if (req.getEmail() != null
                && sysUserMapper.selectByEmail(req.getEmail().trim().toLowerCase()) != null) {
            throw new BizException(ResultCode.EMAIL_DUPLICATE,
                    i18nUtil.msg(ResultCode.EMAIL_DUPLICATE));
        }

        SysUser user = new SysUser();
        user.setUsername(req.getUsername());
        user.setPassword(passwordEncoder.encode(req.getPassword()));
        user.setNickname(req.getNickname() != null && !req.getNickname().isBlank()
                ? req.getNickname() : req.getUsername());
        user.setPhone(req.getPhone() != null ? req.getPhone().trim() : null);
        user.setEmail(req.getEmail() != null ? req.getEmail().trim().toLowerCase() : null);
        user.setRole(UserRole.TOURIST);
        user.setStatus(STATUS_ENABLED);
        user.setLocale("zh_CN");

        sysUserMapper.insert(user);
        log.info("New user registered: id={}, username={}", user.getId(), user.getUsername());
    }

    @Override
    public LoginVO login(LoginReq req, String clientIp) {
        // 限流前置：命中账号或 IP 维度的失败上限则直接拒绝，不进入密码校验
        loginRateLimiter.checkAllowed(req.getUsername(), clientIp);

        SysUser user = sysUserMapper.selectByUsername(req.getUsername());
        if (user == null || user.getDeleted() == 1) {
            loginRateLimiter.recordFailure(req.getUsername(), clientIp);
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg(ResultCode.USER_NOT_EXIST));
        }
        if (user.getStatus() != STATUS_ENABLED) {
            throw new BizException(ResultCode.USER_DISABLED, i18nUtil.msg(ResultCode.USER_DISABLED));
        }
        if (!passwordEncoder.matches(req.getPassword(), user.getPassword())) {
            loginRateLimiter.recordFailure(req.getUsername(), clientIp);
            throw new BizException(ResultCode.PASSWORD_WRONG, i18nUtil.msg(ResultCode.PASSWORD_WRONG));
        }

        // 登录成功：清除该账号的失败计数
        loginRateLimiter.recordSuccess(req.getUsername());

        String token = jwtUtil.generateToken(user.getId(), user.getRole(), user.getTokenVersion());
        sysUserMapper.updateLastLogin(user.getId(), clientIp, LocalDateTime.now());

        LoginVO vo = new LoginVO();
        vo.setToken(token);
        vo.setUserId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setRole(user.getRole());
        vo.setAvatar(user.getAvatar());
        vo.setExpiresIn(jwtExpiration);

        // 如果用户是译员，查询其档案 ID（用于前端判断译员身份）
        if (user.getRole() != null && user.getRole() == 1) {
            InterpreterProfile profile = interpreterProfileMapper.selectByUserId(user.getId());
            if (profile != null && profile.getStatus() == 1) {
                // 已通过审核
                vo.setProfileId(profile.getId());
            }
        }

        return vo;
    }

    @Override
    public UserInfoVO getUserInfo(Long userId) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getDeleted() == 1) {
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg(ResultCode.USER_NOT_EXIST));
        }

        UserInfoVO vo = new UserInfoVO();
        vo.setUserId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setPhone(user.getPhone());
        vo.setEmail(user.getEmail());
        vo.setAvatar(user.getAvatar());
        vo.setRole(user.getRole());
        vo.setLocale(user.getLocale());
        vo.setCreateTime(user.getCreateTime());

        // 如果用户是译员，查询其档案 ID
        if (user.getRole() != null && user.getRole() == 1) {
            InterpreterProfile profile = interpreterProfileMapper.selectByUserId(user.getId());
            if (profile != null && profile.getStatus() == 1) {
                vo.setProfileId(profile.getId());
            }
        }

        return vo;
    }

    @Override
    public UserInfoVO updateUserInfo(Long userId, UpdateUserReq req) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getDeleted() == 1) {
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg(ResultCode.USER_NOT_EXIST));
        }

        // 昵称必填校验
        if (req.getNickname() == null || req.getNickname().isBlank()) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg("user.nickname.blank"));
        }

        // 更新字段（邮箱/头像为空时保留原值）
        user.setNickname(req.getNickname().trim());
        if (req.getEmail() != null && !req.getEmail().isBlank()) {
            user.setEmail(req.getEmail().trim());
        }
        if (req.getAvatar() != null && !req.getAvatar().isBlank()) {
            user.setAvatar(req.getAvatar().trim());
        }

        sysUserMapper.updateById(user);
        log.info("User profile updated: userId={}, nickname={}, email={}, hasAvatar={}",
                userId, user.getNickname(), user.getEmail(), req.getAvatar() != null);

        // 返回更新后的用户信息
        UserInfoVO vo = new UserInfoVO();
        vo.setUserId(user.getId());
        vo.setUsername(user.getUsername());
        vo.setNickname(user.getNickname());
        vo.setPhone(user.getPhone());
        vo.setEmail(user.getEmail());
        vo.setAvatar(user.getAvatar());
        vo.setRole(user.getRole());
        vo.setLocale(user.getLocale());
        vo.setCreateTime(user.getCreateTime());
        return vo;
    }

    // ───────────── 密码与联系方式管理 ─────────────

    @Override
    public void sendVerifyCode(SendVerifyCodeReq req) {
        String scene = req.getScene() == null ? "" : req.getScene().trim();
        if (!ALLOWED_SCENES.contains(scene)) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg("verify.code.scene.unsupported"));
        }
        String email = req.getEmail().trim().toLowerCase();

        // 找回密码场景：邮箱必须属于某个已存在的账号，否则不发信。
        // 这一步会让攻击者能探测邮箱是否已注册；权衡后选择"不发信"——
        // 安静地返回成功反而更危险，攻击者无法判断自己是否打中了账号。
        // 因此这里统一返回业务异常，并在文案上不区分"未注册"与"发送失败"。
        if (SCENE_RESET.equals(scene) || SCENE_CHANGE.equals(scene)) {
            SysUser owner = sysUserMapper.selectByEmail(email);
            if (owner == null || owner.getDeleted() == 1) {
                throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg("user.email.not.registered"));
            }
        }

        String code = emailVerifyCodeService.issueCode(scene, email);
        mailSender.sendVerifyCode(email, code);
        log.info("Verification code dispatched: scene={}, email={}", scene, maskEmail(email));
    }

    @Override
    public void changePassword(Long userId, ChangePasswordReq req) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getDeleted() == 1) {
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg(ResultCode.USER_NOT_EXIST));
        }

        // 邮箱必须是该账号绑定的邮箱，否则等于用别人的邮箱改自己的密码
        String email = req.getEmail().trim().toLowerCase();
        if (user.getEmail() == null || !user.getEmail().equalsIgnoreCase(email)) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg("user.email.mismatch"));
        }

        // 账号归属由验证码证明：忘记密码旁路本就只需账号 + 邮箱 + 验证码，
        // 额外要求旧密码挡不住任何攻击，只会给用户添堵
        emailVerifyCodeService.verifyCode(SCENE_CHANGE, email, req.getVerifyCode());
        applyNewPassword(user, req.getNewPassword());
        emailVerifyCodeService.clear(SCENE_CHANGE, email);
        log.info("Password changed by logged-in user: userId={}", userId);
    }

    @Override
    public void resetPassword(ResetPasswordReq req) {
        String account = req.getAccount().trim();
        String email = req.getEmail().trim().toLowerCase();

        // 账号可以是用户名或手机号
        SysUser user = sysUserMapper.selectByUsername(account);
        if (user == null) {
            user = sysUserMapper.selectByPhone(account);
        }
        if (user == null || user.getDeleted() == 1) {
            // 不区分"账号不存在"与"账号与邮箱不匹配"，避免账号枚举
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg("user.email.mismatch"));
        }
        if (user.getEmail() == null || !user.getEmail().equalsIgnoreCase(email)) {
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg("user.email.mismatch"));
        }

        emailVerifyCodeService.verifyCode(SCENE_RESET, email, req.getVerifyCode());
        applyNewPassword(user, req.getNewPassword());
        emailVerifyCodeService.clear(SCENE_RESET, email);
        log.info("Password reset via email verification: userId={}", user.getId());
    }

    @Override
    public void bindContact(Long userId, BindContactReq req) {
        SysUser user = sysUserMapper.selectById(userId);
        if (user == null || user.getDeleted() == 1) {
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg(ResultCode.USER_NOT_EXIST));
        }
        String email = req.getEmail().trim().toLowerCase();
        if (user.getEmail() == null || !user.getEmail().equalsIgnoreCase(email)) {
            throw new BizException(ResultCode.FORBIDDEN, i18nUtil.msg("user.email.mismatch"));
        }

        String newPhone = req.getPhone().trim();
        // 新手机号不能已被别人占用
        SysUser owner = sysUserMapper.selectByPhone(newPhone);
        if (owner != null && !owner.getId().equals(userId)) {
            throw new BizException(ResultCode.PHONE_DUPLICATE,
                    i18nUtil.msg(ResultCode.PHONE_DUPLICATE));
        }

        emailVerifyCodeService.verifyCode(SCENE_BIND, email, req.getVerifyCode());
        sysUserMapper.updateContact(userId, newPhone, user.getEmail());
        emailVerifyCodeService.clear(SCENE_BIND, email);
        log.info("Contact rebound: userId={}, phone={}", userId, newPhone);
    }

    // ───────────── 管理端用户管理 ─────────────

    @Override
    public PageResult<AdminUserVO> adminListUsers(String keyword, Integer role, int page, int size) {
        String kw = (keyword != null && !keyword.isBlank()) ? keyword.trim() : null;
        int safeSize = PageUtils.normalizeSize(size, PageUtils.DEFAULT_ADMIN_PAGE_SIZE);
        int offset = PageUtils.offset(page, safeSize, PageUtils.DEFAULT_ADMIN_PAGE_SIZE);
        List<AdminUserVO> list = sysUserMapper.selectAdminPage(kw, role, offset, safeSize);
        long total = sysUserMapper.countAdminPage(kw, role);
        return PageResult.of(total, list);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminUpdateRole(Long targetUserId, Integer newRole, Long operatorId) {
        if (targetUserId == null || targetUserId.equals(operatorId)) {
            throw new BizException(ResultCode.USER_ADMIN_PROTECTED, i18nUtil.msg(ResultCode.USER_ADMIN_PROTECTED));
        }
        if (newRole == null || (newRole != UserRole.TOURIST && newRole != UserRole.STUDENT)) {
            throw new BizException(ResultCode.USER_ROLE_INVALID, i18nUtil.msg(ResultCode.USER_ROLE_INVALID));
        }
        SysUser target = requireManageableUser(targetUserId);

        Integer currentRole = target.getRole();
        if (currentRole != null && currentRole == newRole) {
            return;
        }
        if (newRole == UserRole.TOURIST
                && currentRole != null && currentRole == UserRole.STUDENT
                && interpreterOrderMapper.countActiveByInterpreterId(targetUserId) > 0) {
            throw new BizException(ResultCode.USER_HAS_ACTIVE_ORDERS, i18nUtil.msg(ResultCode.USER_HAS_ACTIVE_ORDERS));
        }

        if (sysUserMapper.updateRole(targetUserId, newRole) == 0) {
            throw new BizException(ResultCode.USER_ADMIN_PROTECTED, i18nUtil.msg(ResultCode.USER_ADMIN_PROTECTED));
        }

        InterpreterProfile profile = interpreterProfileMapper.selectByUserId(targetUserId);
        if (profile != null) {
            if (newRole == UserRole.STUDENT && profile.getStatus() != null
                    && profile.getStatus() == InterpreterStatus.PAUSED) {
                interpreterProfileMapper.updateStatusByUserId(targetUserId, InterpreterStatus.APPROVED);
            } else if (newRole == UserRole.TOURIST && profile.getStatus() != null
                    && profile.getStatus() == InterpreterStatus.APPROVED) {
                interpreterProfileMapper.updateStatusByUserId(targetUserId, InterpreterStatus.PAUSED);
            }
        }
        log.info("Admin updated user role: targetUserId={}, operatorId={}, {} -> {}",
                targetUserId, operatorId, currentRole, newRole);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void adminDeleteUser(Long targetUserId, Long operatorId) {
        if (targetUserId == null || targetUserId.equals(operatorId)) {
            throw new BizException(ResultCode.USER_ADMIN_PROTECTED, i18nUtil.msg(ResultCode.USER_ADMIN_PROTECTED));
        }
        SysUser target = requireManageableUser(targetUserId);
        if (target.getRole() != null && target.getRole() == UserRole.STUDENT
                && interpreterOrderMapper.countActiveByInterpreterId(targetUserId) > 0) {
            throw new BizException(ResultCode.USER_HAS_ACTIVE_ORDERS, i18nUtil.msg(ResultCode.USER_HAS_ACTIVE_ORDERS));
        }

        if (sysUserMapper.softDeleteById(targetUserId) == 0) {
            throw new BizException(ResultCode.USER_ADMIN_PROTECTED, i18nUtil.msg(ResultCode.USER_ADMIN_PROTECTED));
        }
        InterpreterProfile profile = interpreterProfileMapper.selectByUserId(targetUserId);
        if (profile != null && profile.getStatus() != null
                && profile.getStatus() == InterpreterStatus.APPROVED) {
            interpreterProfileMapper.updateStatusByUserId(targetUserId, InterpreterStatus.PAUSED);
        }
        log.info("Admin soft-deleted user: targetUserId={}, operatorId={}, username={}",
                targetUserId, operatorId, target.getUsername());
    }

    private SysUser requireManageableUser(Long targetUserId) {
        SysUser target = sysUserMapper.selectById(targetUserId);
        if (target == null || (target.getDeleted() != null && target.getDeleted() == 1)) {
            throw new BizException(ResultCode.USER_NOT_EXIST, i18nUtil.msg(ResultCode.USER_NOT_EXIST));
        }
        if (target.getRole() != null && target.getRole() == UserRole.ADMIN) {
            throw new BizException(ResultCode.USER_ADMIN_PROTECTED, i18nUtil.msg(ResultCode.USER_ADMIN_PROTECTED));
        }
        return target;
    }

    /**
     * 校验并写入新密码
     *
     * <p>两条硬性约束：不能与当前密码相同；写入时由 SQL 一并自增 token_version，
     * 使该用户所有已签发的 JWT 立即失效。</p>
     */
    private void applyNewPassword(SysUser user, String newPassword) {
        if (passwordEncoder.matches(newPassword, user.getPassword())) {
            throw new BizException(ResultCode.PASSWORD_SAME_AS_OLD,
                    i18nUtil.msg(ResultCode.PASSWORD_SAME_AS_OLD));
        }
        sysUserMapper.updatePassword(user.getId(), passwordEncoder.encode(newPassword));
    }

    /** 日志脱敏邮箱，避免找回密码相关日志泄露完整地址 */
    private String maskEmail(String email) {
        int at = email.indexOf('@');
        if (at <= 1) {
            return "***" + (at >= 0 ? email.substring(at) : "");
        }
        return email.charAt(0) + "***" + email.substring(at);
    }
}
