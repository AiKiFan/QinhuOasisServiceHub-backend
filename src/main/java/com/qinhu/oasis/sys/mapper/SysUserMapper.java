package com.qinhu.oasis.sys.mapper;

import com.qinhu.oasis.sys.dto.AdminUserVO;
import com.qinhu.oasis.sys.entity.SysUser;
import org.apache.ibatis.annotations.Param;

import java.time.LocalDateTime;
import java.util.List;

/**
 * 用户 MyBatis Mapper 接口（XML 模式，对应 sys_user 表）
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
public interface SysUserMapper {

    /**
     * 根据主键查询用户（不过滤软删除，由业务层判断）
     *
     * @param id 用户 ID
     * @return 用户实体，不存在时返回 null
     */
    SysUser selectById(Long id);

    /**
     * 根据用户名查询用户（用于登录/注册唯一校验）
     *
     * @param username 用户名
     * @return 用户实体，不存在时返回 null
     */
    SysUser selectByUsername(String username);

    /**
     * 根据手机号查询用户（找回密码时按手机号定位账号）
     *
     * @param phone 手机号
     * @return 用户实体，不存在时返回 null
     */
    SysUser selectByPhone(String phone);

    /**
     * 根据邮箱查询用户（找回密码时按邮箱定位账号）
     *
     * @param email 邮箱
     * @return 用户实体，不存在时返回 null
     */
    SysUser selectByEmail(String email);

    /**
     * 插入新用户
     *
     * @param user 用户实体（插入后回填 id）
     * @return 影响行数
     */
    int insert(SysUser user);

    /**
     * 更新最后登录 IP 和时间
     *
     * @param id        用户 ID
     * @param ip        登录 IP
     * @param loginTime 登录时间
     * @return 影响行数
     */
    int updateLastLogin(@Param("id") Long id,
                        @Param("ip") String ip,
                        @Param("loginTime") LocalDateTime loginTime);

    /**
     * 更新用户角色（译员审核通过后升级为 STUDENT）
     *
     * @param id   用户 ID
     * @param role 目标角色（参见 UserRole）
     * @return 影响行数
     */
    int updateRole(@Param("id") Long id, @Param("role") Integer role);

    /**
     * 更新用户基本信息（昵称、邮箱、头像）
     *
     * @param user 用户实体（必须包含 id）
     * @return 影响行数
     */
    int updateById(SysUser user);

    /**
     * 更新用户密码
     *
     * @param id       用户 ID
     * @param password 新密码（BCrypt 哈希）
     * @return 影响行数
     */
    int updatePassword(@Param("id") Long id, @Param("password") String password);

    /**
     * 查询所有有头像的用户（用于图片清理）
     */
    List<SysUser> selectAllForCleanup();

    /**
     * 自增令牌版本，使该用户已签发的所有 JWT 立即失效
     * <p>用于改密、改角色、禁用账号等需要强制重新登录的场景。</p>
     *
     * @param id 用户 ID
     * @return 受影响行数
     */
    int incrementTokenVersion(@Param("id") Long id);

    /**
     * 更新手机号与邮箱（换绑操作）
     *
     * @param id    用户 ID
     * @param phone 新手机号
     * @param email 邮箱（换绑手机号时保持不变）
     * @return 影响行数
     */
    int updateContact(@Param("id") Long id,
                      @Param("phone") String phone,
                      @Param("email") String email);

    /**
     * 管理端分页查询未删除用户（联表带出译员档案状态）
     *
     * @param keyword 关键词（用户名/昵称/手机号/邮箱），可为 null
     * @param role    角色筛选，可为 null
     * @param offset  分页偏移量
     * @param size    每页条数
     * @return 用户列表
     */
    List<AdminUserVO> selectAdminPage(@Param("keyword") String keyword,
                                      @Param("role") Integer role,
                                      @Param("offset") int offset,
                                      @Param("size") int size);

    /**
     * 统计管理端用户总数
     */
    long countAdminPage(@Param("keyword") String keyword,
                        @Param("role") Integer role);

    /**
     * 软删除普通用户：置 deleted=1、status=0 并自增令牌版本（排除管理员与已删除账号）
     *
     * @param id 用户 ID
     * @return 受影响行数（0 表示目标不存在、已删除或为管理员）
     */
    int softDeleteById(@Param("id") Long id);
}
