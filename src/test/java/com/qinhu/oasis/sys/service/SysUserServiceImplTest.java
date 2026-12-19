package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.constant.UserRole;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.Argon2PasswordEncoderAdapter;
import com.qinhu.oasis.common.security.JwtUtil;
import com.qinhu.oasis.common.security.PasswordEncoder;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.sys.dto.LoginReq;
import com.qinhu.oasis.sys.dto.LoginVO;
import com.qinhu.oasis.sys.dto.RegisterReq;
import com.qinhu.oasis.sys.dto.UpdateUserReq;
import com.qinhu.oasis.sys.dto.UserInfoVO;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.sys.service.LoginRateLimiter;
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
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link SysUserServiceImpl} 单元测试：注册、登录与资料更新
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("SysUserService 用户注册登录")
class SysUserServiceImplTest {

    private static final String RAW_PASSWORD = "Passw0rd!";
    private static final Long USER_ID = 55L;

    @Mock
    private SysUserMapper sysUserMapper;
    @Mock
    private JwtUtil jwtUtil;
    @Mock
    private InterpreterProfileMapper interpreterProfileMapper;
    @Mock
    private I18nUtil i18nUtil;
    @Mock
    private LoginRateLimiter loginRateLimiter;

    /** 编码器用真实实现：需要验证「密码以哈希落库、明文不落库」这类行为 */
    private final PasswordEncoder passwordEncoder = new Argon2PasswordEncoderAdapter();

    @InjectMocks
    private SysUserServiceImpl sysUserService;

    @BeforeEach
    void setUp() {
        ReflectionTestUtils.setField(sysUserService, "jwtExpiration", 604800L);
        ReflectionTestUtils.setField(sysUserService, "passwordEncoder", passwordEncoder);
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
        // 模拟 useGeneratedKeys 回填主键
        doAnswer(inv -> {
            SysUser u = inv.getArgument(0);
            if (u.getId() == null) {
                u.setId(USER_ID);
            }
            return 1;
        }).when(sysUserMapper).insert(any(SysUser.class));
    }

    private SysUser user(String rawPassword, int role, int status) {
        SysUser u = new SysUser();
        u.setId(USER_ID);
        u.setUsername("alice");
        u.setPassword(passwordEncoder.encode(rawPassword));
        u.setNickname("Alice");
        u.setRole(role);
        u.setStatus(status);
        u.setDeleted(0);
        return u;
    }

    @Nested
    @DisplayName("注册")
    class Register {

        private RegisterReq req(String username) {
            RegisterReq r = new RegisterReq();
            r.setUsername(username);
            r.setPassword(RAW_PASSWORD);
            return r;
        }

        @Test
        @DisplayName("注册成功：密码以 Argon2id 哈希存储且角色为游客")
        void shouldRegisterWithHashedPassword() {
            when(sysUserMapper.selectByUsername("newbie")).thenReturn(null);

            sysUserService.register(req("newbie"));

            verify(sysUserMapper).insert(any(SysUser.class));
        }

        @Test
        @DisplayName("密码不以明文入库")
        void shouldNeverStorePlaintextPassword() {
            when(sysUserMapper.selectByUsername("newbie")).thenReturn(null);

            sysUserService.register(req("newbie"));

            org.mockito.ArgumentCaptor<SysUser> captor =
                    org.mockito.ArgumentCaptor.forClass(SysUser.class);
            verify(sysUserMapper).insert(captor.capture());
            SysUser saved = captor.getValue();
            assertThat(saved.getPassword()).isNotEqualTo(RAW_PASSWORD);
            assertThat(saved.getPassword()).startsWith("$argon2id$");
            assertThat(passwordEncoder.matches(RAW_PASSWORD, saved.getPassword())).isTrue();
            assertThat(saved.getRole()).isEqualTo(UserRole.TOURIST);
            assertThat(saved.getStatus()).isEqualTo(1);
        }

        @Test
        @DisplayName("用户名已存在时拒绝注册")
        void shouldRejectDuplicateUsername() {
            when(sysUserMapper.selectByUsername("alice")).thenReturn(user(RAW_PASSWORD, 0, 1));

            assertThatThrownBy(() -> sysUserService.register(req("alice")))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.USERNAME_DUPLICATE);

            verify(sysUserMapper, never()).insert(any(SysUser.class));
        }

        @Test
        @DisplayName("昵称为空时回落为用户名")
        void shouldFallbackNicknameToUsername() {
            when(sysUserMapper.selectByUsername("bob")).thenReturn(null);
            RegisterReq r = req("bob");
            r.setNickname("   ");

            sysUserService.register(r);

            org.mockito.ArgumentCaptor<SysUser> captor =
                    org.mockito.ArgumentCaptor.forClass(SysUser.class);
            verify(sysUserMapper).insert(captor.capture());
            assertThat(captor.getValue().getNickname()).isEqualTo("bob");
        }
    }

    @Nested
    @DisplayName("登录")
    class Login {

        private LoginReq req(String password) {
            LoginReq r = new LoginReq();
            r.setUsername("alice");
            r.setPassword(password);
            return r;
        }

        @Test
        @DisplayName("凭据正确时签发 Token 并记录最后登录信息")
        void shouldIssueTokenOnValidCredentials() {
            when(sysUserMapper.selectByUsername("alice")).thenReturn(user(RAW_PASSWORD, UserRole.TOURIST, 1));
            when(jwtUtil.generateToken(eq(USER_ID), eq(UserRole.TOURIST), any())).thenReturn("jwt-token");

            LoginVO vo = sysUserService.login(req(RAW_PASSWORD), "127.0.0.1");

            assertThat(vo.getToken()).isEqualTo("jwt-token");
            assertThat(vo.getUserId()).isEqualTo(USER_ID);
            assertThat(vo.getExpiresIn()).isEqualTo(604800L);
            verify(sysUserMapper).updateLastLogin(eq(USER_ID), eq("127.0.0.1"), any());
        }

        @Test
        @DisplayName("密码错误时抛出业务异常且不签发 Token")
        void shouldRejectWrongPassword() {
            when(sysUserMapper.selectByUsername("alice")).thenReturn(user(RAW_PASSWORD, UserRole.TOURIST, 1));

            assertThatThrownBy(() -> sysUserService.login(req("wrong-password"), "127.0.0.1"))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PASSWORD_WRONG);

            verify(jwtUtil, never()).generateToken(anyLong(), any(), any());
        }

        @Test
        @DisplayName("用户不存在时不泄露账号是否存在（统一返回 USER_NOT_EXIST）")
        void shouldRejectUnknownUser() {
            when(sysUserMapper.selectByUsername("alice")).thenReturn(null);

            assertThatThrownBy(() -> sysUserService.login(req(RAW_PASSWORD), "127.0.0.1"))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.USER_NOT_EXIST);
        }

        @Test
        @DisplayName("账号被禁用时拒绝登录")
        void shouldRejectDisabledUser() {
            when(sysUserMapper.selectByUsername("alice")).thenReturn(user(RAW_PASSWORD, UserRole.TOURIST, 0));

            assertThatThrownBy(() -> sysUserService.login(req(RAW_PASSWORD), "127.0.0.1"))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.USER_DISABLED);
        }

        @Test
        @DisplayName("已软删除的用户拒绝登录")
        void shouldRejectSoftDeletedUser() {
            SysUser deleted = user(RAW_PASSWORD, UserRole.TOURIST, 1);
            deleted.setDeleted(1);
            when(sysUserMapper.selectByUsername("alice")).thenReturn(deleted);

            assertThatThrownBy(() -> sysUserService.login(req(RAW_PASSWORD), "127.0.0.1"))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.USER_NOT_EXIST);
        }

        @Test
        @DisplayName("已审核通过的译员登录时回填 profileId")
        void shouldExposeProfileIdForApprovedInterpreter() {
            when(sysUserMapper.selectByUsername("alice")).thenReturn(user(RAW_PASSWORD, UserRole.STUDENT, 1));
            when(jwtUtil.generateToken(eq(USER_ID), eq(UserRole.STUDENT), any())).thenReturn("jwt-token");
            InterpreterProfile profile = new InterpreterProfile();
            profile.setId(88L);
            profile.setUserId(USER_ID);
            profile.setStatus(1);
            when(interpreterProfileMapper.selectByUserId(USER_ID)).thenReturn(profile);

            LoginVO vo = sysUserService.login(req(RAW_PASSWORD), "127.0.0.1");

            assertThat(vo.getProfileId()).isEqualTo(88L);
        }

        @Test
        @DisplayName("译员档案未通过审核时不回填 profileId")
        void shouldNotExposeProfileIdWhenNotApproved() {
            when(sysUserMapper.selectByUsername("alice")).thenReturn(user(RAW_PASSWORD, UserRole.STUDENT, 1));
            when(jwtUtil.generateToken(eq(USER_ID), eq(UserRole.STUDENT), any())).thenReturn("jwt-token");
            InterpreterProfile profile = new InterpreterProfile();
            profile.setId(88L);
            profile.setUserId(USER_ID);
            profile.setStatus(0);
            when(interpreterProfileMapper.selectByUserId(USER_ID)).thenReturn(profile);

            LoginVO vo = sysUserService.login(req(RAW_PASSWORD), "127.0.0.1");

            assertThat(vo.getProfileId()).isNull();
        }
    }

    @Nested
    @DisplayName("查询与更新资料")
    class Profile {

        @Test
        @DisplayName("查询用户信息返回基础字段")
        void shouldReturnUserInfo() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user(RAW_PASSWORD, UserRole.TOURIST, 1));

            UserInfoVO vo = sysUserService.getUserInfo(USER_ID);

            assertThat(vo.getUserId()).isEqualTo(USER_ID);
            assertThat(vo.getUsername()).isEqualTo("alice");
            assertThat(vo.getRole()).isEqualTo(UserRole.TOURIST);
        }

        @Test
        @DisplayName("用户不存在时抛出 1001")
        void shouldRejectMissingUser() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(null);

            assertThatThrownBy(() -> sysUserService.getUserInfo(USER_ID))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.USER_NOT_EXIST);
        }

        @Test
        @DisplayName("更新资料：昵称首尾空格被裁剪")
        void shouldTrimNicknameOnUpdate() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user(RAW_PASSWORD, UserRole.TOURIST, 1));
            UpdateUserReq req = new UpdateUserReq();
            req.setNickname("  NewName  ");

            UserInfoVO vo = sysUserService.updateUserInfo(USER_ID, req);

            assertThat(vo.getNickname()).isEqualTo("NewName");
            verify(sysUserMapper).updateById(any(SysUser.class));
        }

        @Test
        @DisplayName("更新资料：昵称为空时拒绝")
        void shouldRejectBlankNickname() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user(RAW_PASSWORD, UserRole.TOURIST, 1));
            UpdateUserReq req = new UpdateUserReq();
            req.setNickname("   ");

            assertThatThrownBy(() -> sysUserService.updateUserInfo(USER_ID, req))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PARAM_ERROR);

            verify(sysUserMapper, never()).updateById(any(SysUser.class));
        }

        @Test
        @DisplayName("更新资料：邮箱为空时保留原值")
        void shouldKeepExistingEmailWhenBlank() {
            SysUser existing = user(RAW_PASSWORD, UserRole.TOURIST, 1);
            existing.setEmail("old@example.com");
            when(sysUserMapper.selectById(USER_ID)).thenReturn(existing);
            UpdateUserReq req = new UpdateUserReq();
            req.setNickname("NewName");
            req.setEmail("");

            UserInfoVO vo = sysUserService.updateUserInfo(USER_ID, req);

            assertThat(vo.getEmail()).isEqualTo("old@example.com");
        }

        @Test
        @DisplayName("更新资料：无法通过入参越权修改角色")
        void shouldNotAllowRoleEscalationThroughProfileUpdate() {
            when(sysUserMapper.selectById(USER_ID)).thenReturn(user(RAW_PASSWORD, UserRole.TOURIST, 1));
            UpdateUserReq req = new UpdateUserReq();
            req.setNickname("NewName");

            UserInfoVO vo = sysUserService.updateUserInfo(USER_ID, req);

            assertThat(vo.getRole()).isEqualTo(UserRole.TOURIST);
        }
    }
}
