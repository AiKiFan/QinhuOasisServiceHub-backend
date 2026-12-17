package com.qinhu.oasis.common.init;

import com.qinhu.oasis.common.security.PasswordEncoder;
import com.qinhu.oasis.sys.entity.SysUser;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/**
 * 应用启动时管理员账号初始化器
 *
 * <p><b>职责边界：只创建，不重置。</b>账号不存在时按配置的初始密码创建；
 * 已存在则不做任何修改——管理员自行改过的密码不会被启动流程覆盖回去。</p>
 *
 * <p>初始密码从配置读取（{@code app.admin.init-password}），不硬编码在源码里。
 * 未配置时记录明确告警并跳过创建，而不是静默使用某个默认密码。</p>
 *
 * <p>所有日志都不输出密码。如需首次登录凭据，请查阅部署时的配置来源。</p>
 *
 * @author AiKiFan
 * @date 2026-05-06
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class AdminUserInitializer implements ApplicationRunner {

    private static final String ADMIN_USERNAME = "admin";
    private static final String ADMIN_NICKNAME = "系统管理员";
    private static final Integer ADMIN_ROLE = 2;
    private static final Integer ADMIN_STATUS = 1;
    private static final String ADMIN_LOCALE = "zh_CN";

    private final SysUserMapper sysUserMapper;
    private final PasswordEncoder passwordEncoder;

    /**
     * 管理员初始密码，仅用于「账号首次创建」。生产环境请通过环境变量注入。
     */
    @Value("${app.admin.init-password:}")
    private String adminInitPassword;

    @Override
    public void run(ApplicationArguments args) {
        log.info("=== 管理员账号初始化开始 ===");
        try {
            SysUser existingAdmin = sysUserMapper.selectByUsername(ADMIN_USERNAME);
            if (existingAdmin != null) {
                // 已存在则不再干预：不重置密码、不改状态，避免覆盖管理员的修改
                log.info("管理员账号已存在，跳过初始化（不会覆盖现有密码）");
                log.info("=== 管理员账号初始化完成 ===");
                return;
            }

            if (adminInitPassword == null || adminInitPassword.isBlank()) {
                log.warn("未配置 app.admin.init-password，跳过管理员账号创建。"
                        + "请通过配置或环境变量提供初始密码后重启，或直接在数据库中创建管理员。");
                log.info("=== 管理员账号初始化完成 ===");
                return;
            }

            SysUser admin = buildAdminUser();
            sysUserMapper.insert(admin);
            log.info("管理员账号创建成功，用户名: {}", ADMIN_USERNAME);
            log.info("（初始密码来自配置，未写入日志；请首次登录后立即修改）");
            log.info("=== 管理员账号初始化完成 ===");
        } catch (Exception e) {
            log.error("管理员账号初始化失败", e);
        }
    }

    private SysUser buildAdminUser() {
        SysUser admin = new SysUser();
        admin.setUsername(ADMIN_USERNAME);
        admin.setPassword(passwordEncoder.encode(adminInitPassword));
        admin.setNickname(ADMIN_NICKNAME);
        admin.setRole(ADMIN_ROLE);
        admin.setStatus(ADMIN_STATUS);
        admin.setLocale(ADMIN_LOCALE);
        return admin;
    }
}
