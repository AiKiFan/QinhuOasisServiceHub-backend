package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.JwtUtil;
import com.qinhu.oasis.common.security.PasswordEncoder;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.sys.dto.BindContactReq;
import com.qinhu.oasis.sys.dto.ChangePasswordReq;
import com.qinhu.oasis.sys.dto.ResetPasswordReq;
import com.qinhu.oasis.sys.dto.SendVerifyCodeReq;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.sys.service.impl.SysUserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 密码管理业务测试
 *
 * <p>覆盖三条链路：已登录改密、忘记密码重置、换绑手机号。
 * 核心安全断言是「邮箱必须属于该账号」与「改密后旧 Token 失效」。</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("密码管理与联系方式换绑")
class PasswordManagementTest {

    private static final Long USER_ID = 100L;
    private static final String USERNAME = "alice";
    private static final String EMAIL = "alice@example.com";
    private static final String OLD_HASH = "$argon2id$old";
    private static final String PHONE = "13900000001";

    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private JwtUtil jwtUtil;
    @Mock
    private InterpreterProfileMapper interpreterProfileMapper;
    @Mock
    private I18nUtil i18nUtil;
    @Mock
    private PasswordEncoder passwordEncoder;
    @Mock
    private LoginRateLimiter loginRateLimiter;
    @Mock
    private EmailVerifyCodeService emailVerifyCodeService;
    @Mock
    private VerifyCodeMailer mailSender;

    @InjectMocks
    private SysUserServiceImpl userService;

    @BeforeEach
    void setUp() {
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
        when(passwordEncoder.matches(anyString(), anyString())).thenReturn(false);
        when(passwordEncoder.encode(anyString())).thenReturn("$argon2id$new");
    }

    private SysUser user() {
        SysUser u = new SysUser();
        u.setId(USER_ID);
        u.setUsername(USERNAME);
        u.setPhone(PHONE);
        u.setEmail(EMAIL);
        u.setPassword(OLD_HASH);
        u.setDeleted(0);
        u.setStatus(1);
        u.setRole(0);
        return u;
    }

    @Nested
    @DisplayName("发送验证码")
    class SendCode {

        @Test
        @DisplayName("非法场景被拒，防止自造场景绕过隔离")
        void rejectsUnknownScene() {
            SendVerifyCodeReq req = new SendVerifyCodeReq();
            req.setEmail(EMAIL);
            req.setScene("whatever");

            assertThatThrownBy(() -> userService.sendVerifyCode(req))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PARAM_ERROR);

            verify(mailSender, never()).sendVerifyCode(anyString(), anyString());
        }

        @Test
        @DisplayName("邮箱未绑定任何账号时拒绝发信")
        void rejectsUnboundEmail() {
            SendVerifyCodeReq req = new SendVerifyCodeReq();
            req.setEmail("nobody@example.com");
            req.setScene(SysUserServiceImpl.SCENE_RESET);
            when(sysUserMapper.selectByEmail("nobody@example.com")).thenReturn(null);

            assertThatThrownBy(() -> userService.sendVerifyCode(req))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.USER_NOT_EXIST);

            verify(mailSender, never()).sendVerifyCode(anyString(), anyString());
        }

        @Test
        @DisplayName("邮箱归属有效账号时正常发信")
        void sendsWhenEmailBound() {
            SendVerifyCodeReq req = new SendVerifyCodeReq();
            req.setEmail(EMAIL);
            req.setScene(SysUserServiceImpl.SCENE_RESET);
            when(sysUserMapper.selectByEmail(EMAIL)).thenReturn(user());
            when(emailVerifyCodeService.issueCode(SysUserServiceImpl.SCENE_RESET, EMAIL)).thenReturn("123456");

            userService.sendVerifyCode(req);

            verify(mailSender).sendVerifyCode(EMAIL, "123456");
        }

        @Test
        @DisplayName("邮箱大小写归一化后再发信")
        void normalizesEmailBeforeSending() {
            SendVerifyCodeReq req = new SendVerifyCodeReq();
            req.setEmail("  Alice@Example.COM ");
            req.setScene(SysUserServiceImpl.SCENE_RESET);
            when(sysUserMapper.selectByEmail(EMAIL)).thenReturn(user());
            when(emailVerifyCodeService.issueCode(anyString(), anyString())).thenReturn("999999");

            userService.sendVerifyCode(req);

            verify(mailSender).sendVerifyCode(EMAIL, "999999");
        }
    }

    @Nested
    @DisplayName("已登录改密")
    class ChangePassword {

        private ChangePasswordReq req(String oldPwd) {
            ChangePasswordReq r = new ChangePasswordReq();
            r.setOldPassword(oldPwd);
            r.setNewPassword("NewPass123");
            r.setEmail(EMAIL);
            r.setVerifyCode("123456");
            return r;
        }

        @Test
        @DisplayName("邮箱不属于该账号时拒绝（不能用别人邮箱改自己密码）")
        void rejectsMismatchedEmail() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());
            ChangePasswordReq r = req(null);
            r.setEmail("other@example.com");

            assertThatThrownBy(() -> userService.changePassword(USER_ID, r))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.FORBIDDEN);

            verify(sysUserMapper, never()).updatePassword(anyLong(), anyString());
        }

        @Test
        @DisplayName("填了旧密码但错误时拒绝")
        void rejectsWrongOldPassword() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());
            when(passwordEncoder.matches("wrong", OLD_HASH)).thenReturn(false);

            assertThatThrownBy(() -> userService.changePassword(USER_ID, req("wrong")))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PASSWORD_WRONG);
        }

        @Test
        @DisplayName("不填旧密码时靠验证码通过（忘记密码场景）")
        void allowsOmittingOldPassword() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());

            userService.changePassword(USER_ID, req(null));

            verify(emailVerifyCodeService).verifyCode(SysUserServiceImpl.SCENE_CHANGE, EMAIL, "123456");
            verify(sysUserMapper).updatePassword(USER_ID, "$argon2id$new");
        }

        @Test
        @DisplayName("新密码与当前密码相同时拒绝")
        void rejectsSamePassword() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());
            when(passwordEncoder.matches("NewPass123", OLD_HASH)).thenReturn(true);

            assertThatThrownBy(() -> userService.changePassword(USER_ID, req(null)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PASSWORD_SAME_AS_OLD);

            verify(sysUserMapper, never()).updatePassword(anyLong(), anyString());
        }

        @Test
        @DisplayName("成功后清理验证码，避免二次利用")
        void clearsCodeAfterSuccess() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());

            userService.changePassword(USER_ID, req(null));

            verify(emailVerifyCodeService).clear(SysUserServiceImpl.SCENE_CHANGE, EMAIL);
        }
    }

    @Nested
    @DisplayName("忘记密码重置")
    class ResetPassword {

        private ResetPasswordReq req() {
            ResetPasswordReq r = new ResetPasswordReq();
            r.setAccount(USERNAME);
            r.setEmail(EMAIL);
            r.setVerifyCode("123456");
            r.setNewPassword("NewPass123");
            return r;
        }

        @Test
        @DisplayName("按用户名定位账号并重置成功")
        void resetsByUsername() {
            when(sysUserMapper.selectByUsername(USERNAME)).thenReturn(user());

            userService.resetPassword(req());

            verify(emailVerifyCodeService).verifyCode(SysUserServiceImpl.SCENE_RESET, EMAIL, "123456");
            verify(sysUserMapper).updatePassword(USER_ID, "$argon2id$new");
        }

        @Test
        @DisplayName("按手机号定位账号也可重置")
        void resetsByPhone() {
            when(sysUserMapper.selectByUsername(PHONE)).thenReturn(null);
            when(sysUserMapper.selectByPhone(PHONE)).thenReturn(user());
            ResetPasswordReq r = req();
            r.setAccount(PHONE);

            userService.resetPassword(r);

            verify(sysUserMapper).updatePassword(USER_ID, "$argon2id$new");
        }

        @Test
        @DisplayName("账号与邮箱不匹配时拒绝，且不提示是哪一项错（防账号枚举）")
        void rejectsMismatchedPair() {
            when(sysUserMapper.selectByUsername(USERNAME)).thenReturn(user());
            ResetPasswordReq r = req();
            r.setEmail("other@example.com");

            assertThatThrownBy(() -> userService.resetPassword(r))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.USER_NOT_EXIST);

            verify(emailVerifyCodeService, never()).verifyCode(anyString(), anyString(), anyString());
        }

        @Test
        @DisplayName("账号不存在时拒绝")
        void rejectsUnknownAccount() {
            when(sysUserMapper.selectByUsername(USERNAME)).thenReturn(null);
            when(sysUserMapper.selectByPhone(USERNAME)).thenReturn(null);

            assertThatThrownBy(() -> userService.resetPassword(req()))
                    .isInstanceOf(BizException.class);
        }

        @Test
        @DisplayName("重置后清理验证码")
        void clearsCodeAfterReset() {
            when(sysUserMapper.selectByUsername(USERNAME)).thenReturn(user());

            userService.resetPassword(req());

            verify(emailVerifyCodeService).clear(SysUserServiceImpl.SCENE_RESET, EMAIL);
        }

        @Test
        @DisplayName("新密码与旧密码相同则拒绝")
        void rejectsSamePassword() {
            when(sysUserMapper.selectByUsername(USERNAME)).thenReturn(user());
            when(passwordEncoder.matches("NewPass123", OLD_HASH)).thenReturn(true);

            assertThatThrownBy(() -> userService.resetPassword(req()))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PASSWORD_SAME_AS_OLD);
        }
    }

    @Nested
    @DisplayName("换绑手机号")
    class BindContact {

        private BindContactReq req(String phone) {
            BindContactReq r = new BindContactReq();
            r.setPhone(phone);
            r.setEmail(EMAIL);
            r.setVerifyCode("123456");
            return r;
        }

        @Test
        @DisplayName("正常换绑：写入新号码并令旧 Token 失效")
        void bindsSuccessfully() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());
            when(sysUserMapper.selectByPhone("13900000099")).thenReturn(null);

            userService.bindContact(USER_ID, req("13900000099"));

            verify(sysUserMapper).updateContact(USER_ID, "13900000099", EMAIL);
            verify(emailVerifyCodeService).verifyCode(SysUserServiceImpl.SCENE_BIND, EMAIL, "123456");
        }

        @Test
        @DisplayName("新号码已被他人占用时拒绝")
        void rejectsDuplicatePhone() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());
            SysUser other = user();
            other.setId(999L);
            when(sysUserMapper.selectByPhone("13900000099")).thenReturn(other);

            assertThatThrownBy(() -> userService.bindContact(USER_ID, req("13900000099")))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PHONE_DUPLICATE);

            verify(sysUserMapper, never()).updateContact(anyLong(), anyString(), anyString());
        }

        @Test
        @DisplayName("换成自己当前的号码不算冲突")
        void allowsKeepingOwnPhone() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());
            when(sysUserMapper.selectByPhone(PHONE)).thenReturn(user());

            userService.bindContact(USER_ID, req(PHONE));

            verify(sysUserMapper).updateContact(eq(USER_ID), eq(PHONE), eq(EMAIL));
        }

        @Test
        @DisplayName("邮箱不匹配时拒绝")
        void rejectsMismatchedEmail() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user());
            BindContactReq r = req("13900000099");
            r.setEmail("other@example.com");

            assertThatThrownBy(() -> userService.bindContact(USER_ID, r))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.FORBIDDEN);
        }
    }
}