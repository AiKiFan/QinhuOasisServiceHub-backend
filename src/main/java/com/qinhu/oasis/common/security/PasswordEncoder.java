package com.qinhu.oasis.common.security;

/**
 * 密码编码器抽象
 * <p>隔离密码哈希算法，使业务代码不直接依赖具体实现，便于算法升级与测试替换。</p>
 *
 * @author AiKiFan
 * @date 2026-12-16
 */
public interface PasswordEncoder {

    /**
     * 对明文密码编码（含随机加盐）
     *
     * @param rawPassword 明文密码
     * @return 可安全存储的哈希字符串
     */
    String encode(CharSequence rawPassword);

    /**
     * 校验明文密码与已存储哈希是否匹配
     *
     * @param rawPassword     明文密码
     * @param encodedPassword 已存储的哈希
     * @return true 表示匹配
     */
    boolean matches(CharSequence rawPassword, String encodedPassword);
}
