package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.constant.InterpreterStatus;
import com.qinhu.oasis.common.constant.UserRole;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.JwtUtil;
import com.qinhu.oasis.common.security.PasswordEncoder;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.sys.dto.AdminUserVO;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.sys.service.impl.SysUserServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 管理端用户管理单元测试：分页查询、游客/译员身份切换与软删除保护
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("管理端用户管理")
class AdminUserManagementTest {

    private static final Long ADMIN_ID = 1L;
    private static final Long TARGET_ID = 55L;

    @Mock private SysUserMapper sysUserMapper;
    @Mock private InterpreterProfileMapper interpreterProfileMapper;
    @Mock private InterpreterOrderMapper interpreterOrderMapper;
    @Mock private JwtUtil jwtUtil;
    @Mock private PasswordEncoder passwordEncoder;
    @Mock private LoginRateLimiter loginRateLimiter;
    @Mock private EmailVerifyCodeService emailVerifyCodeService;
    @Mock private VerifyCodeMailer mailSender;
    @Mock private I18nUtil i18nUtil;

    @InjectMocks
    private SysUserServiceImpl sysUserService;

    @BeforeEach
    void setUp() {
        when(i18nUtil.msg(any(ResultCode.class)))
                .thenAnswer(inv -> ((ResultCode) inv.getArgument(0)).getMessageKey());
    }

    private SysUser buildUser(Long id, int role) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername("user" + id);
        u.setRole(role);
        u.setStatus(1);
        u.setDeleted(0);
        return u;
    }

    private InterpreterProfile buildProfile(int status) {
        InterpreterProfile p = new InterpreterProfile();
        p.setId(88L);
        p.setUserId(TARGET_ID);
        p.setStatus(status);
        return p;
    }

    @Test
    @DisplayName("分页查询：去除关键词首尾空格并透传角色与分页参数")
    void adminListUsersDelegatesQuery() {
        AdminUserVO vo = new AdminUserVO();
        vo.setId(TARGET_ID);
        when(sysUserMapper.selectAdminPage("tom", UserRole.TOURIST, 10, 10)).thenReturn(List.of(vo));
        when(sysUserMapper.countAdminPage("tom", UserRole.TOURIST)).thenReturn(1L);

        PageResult<AdminUserVO> result = sysUserService.adminListUsers(" tom ", UserRole.TOURIST, 2, 10);

        assertThat(result.getTotal()).isEqualTo(1L);
        assertThat(result.getList()).containsExactly(vo);
    }

    @Test
    @DisplayName("游客切译员：更新角色，存在暂停档案时恢复为已通过")
    void promoteTouristRestoresPausedProfile() {
        when(sysUserMapper.selectById(TARGET_ID)).thenReturn(buildUser(TARGET_ID, UserRole.TOURIST));
        when(interpreterProfileMapper.selectByUserId(TARGET_ID))
                .thenReturn(buildProfile(InterpreterStatus.PAUSED));
        when(sysUserMapper.updateRole(TARGET_ID, UserRole.STUDENT)).thenReturn(1);

        sysUserService.adminUpdateRole(TARGET_ID, UserRole.STUDENT, ADMIN_ID);

        verify(sysUserMapper).updateRole(TARGET_ID, UserRole.STUDENT);
        verify(interpreterProfileMapper).updateStatusByUserId(TARGET_ID, InterpreterStatus.APPROVED);
    }

    @Test
    @DisplayName("游客切译员：无档案时仅更新角色，不新建档案")
    void promoteTouristWithoutProfileOnlyUpdatesRole() {
        when(sysUserMapper.selectById(TARGET_ID)).thenReturn(buildUser(TARGET_ID, UserRole.TOURIST));
        when(interpreterProfileMapper.selectByUserId(TARGET_ID)).thenReturn(null);
        when(sysUserMapper.updateRole(TARGET_ID, UserRole.STUDENT)).thenReturn(1);

        sysUserService.adminUpdateRole(TARGET_ID, UserRole.STUDENT, ADMIN_ID);

        verify(sysUserMapper).updateRole(TARGET_ID, UserRole.STUDENT);
        verify(interpreterProfileMapper, never()).updateStatusByUserId(any(), any());
    }

    @Test
    @DisplayName("译员切游客：无未完成订单时更新角色并暂停已通过档案")
    void demoteInterpreterWithoutActiveOrdersPausesProfile() {
        when(sysUserMapper.selectById(TARGET_ID)).thenReturn(buildUser(TARGET_ID, UserRole.STUDENT));
        when(interpreterOrderMapper.countActiveByInterpreterId(TARGET_ID)).thenReturn(0L);
        when(interpreterProfileMapper.selectByUserId(TARGET_ID))
                .thenReturn(buildProfile(InterpreterStatus.APPROVED));
        when(sysUserMapper.updateRole(TARGET_ID, UserRole.TOURIST)).thenReturn(1);

        sysUserService.adminUpdateRole(TARGET_ID, UserRole.TOURIST, ADMIN_ID);

        verify(sysUserMapper).updateRole(TARGET_ID, UserRole.TOURIST);
        verify(interpreterProfileMapper).updateStatusByUserId(TARGET_ID, InterpreterStatus.PAUSED);
    }

    @Test
    @DisplayName("译员切游客：存在未完成订单时拒绝且不写库")
    void demoteInterpreterWithActiveOrdersRejected() {
        when(sysUserMapper.selectById(TARGET_ID)).thenReturn(buildUser(TARGET_ID, UserRole.STUDENT));
        when(interpreterOrderMapper.countActiveByInterpreterId(TARGET_ID)).thenReturn(2L);

        assertThatThrownBy(() -> sysUserService.adminUpdateRole(TARGET_ID, UserRole.TOURIST, ADMIN_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(ResultCode.USER_HAS_ACTIVE_ORDERS));

        verify(sysUserMapper, never()).updateRole(any(), any());
    }

    @Test
    @DisplayName("身份切换：拒绝操作本人、其他管理员与非法角色值")
    void updateRoleProtectsAdminAndValidatesRole() {
        assertThatThrownBy(() -> sysUserService.adminUpdateRole(ADMIN_ID, UserRole.STUDENT, ADMIN_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(ResultCode.USER_ADMIN_PROTECTED));

        when(sysUserMapper.selectById(TARGET_ID)).thenReturn(buildUser(TARGET_ID, UserRole.ADMIN));
        assertThatThrownBy(() -> sysUserService.adminUpdateRole(TARGET_ID, UserRole.TOURIST, ADMIN_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(ResultCode.USER_ADMIN_PROTECTED));

        assertThatThrownBy(() -> sysUserService.adminUpdateRole(TARGET_ID, UserRole.ADMIN, ADMIN_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(ResultCode.USER_ROLE_INVALID));

        verify(sysUserMapper, never()).updateRole(any(), any());
    }

    @Test
    @DisplayName("删除用户：软删除普通用户并暂停其已通过档案")
    void deleteUserSoftDeletesAndPausesProfile() {
        when(sysUserMapper.selectById(TARGET_ID)).thenReturn(buildUser(TARGET_ID, UserRole.TOURIST));
        when(sysUserMapper.softDeleteById(TARGET_ID)).thenReturn(1);
        when(interpreterProfileMapper.selectByUserId(TARGET_ID))
                .thenReturn(buildProfile(InterpreterStatus.APPROVED));

        sysUserService.adminDeleteUser(TARGET_ID, ADMIN_ID);

        verify(sysUserMapper).softDeleteById(TARGET_ID);
        verify(interpreterProfileMapper).updateStatusByUserId(TARGET_ID, InterpreterStatus.PAUSED);
    }

    @Test
    @DisplayName("删除用户：本人、管理员与不存在账号均拒绝")
    void deleteUserProtectsAdminAndChecksExistence() {
        assertThatThrownBy(() -> sysUserService.adminDeleteUser(ADMIN_ID, ADMIN_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(ResultCode.USER_ADMIN_PROTECTED));

        when(sysUserMapper.selectById(TARGET_ID)).thenReturn(buildUser(TARGET_ID, UserRole.ADMIN));
        assertThatThrownBy(() -> sysUserService.adminDeleteUser(TARGET_ID, ADMIN_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(ResultCode.USER_ADMIN_PROTECTED));

        when(sysUserMapper.selectById(999L)).thenReturn(null);
        assertThatThrownBy(() -> sysUserService.adminDeleteUser(999L, ADMIN_ID))
                .isInstanceOfSatisfying(BizException.class,
                        e -> assertThat(e.getResultCode()).isEqualTo(ResultCode.USER_NOT_EXIST));

        verify(sysUserMapper, never()).softDeleteById(any());
    }
}
