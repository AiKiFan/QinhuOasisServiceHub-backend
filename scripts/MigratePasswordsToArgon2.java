import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

/**
 * 一次性密码迁移工具：把 sys_user.password 全部重编码为 Argon2id。
 *
 * <p><b>不参与打包，仅用于数据迁移。</b>本文件不包含任何明文密码。</p>
 *
 * <p><b>密码通过环境变量传入，不写在命令行参数里</b>——命令行会进入 shell history
 * 与进程列表（ps），把密码暴露给同机其他用户。</p>
 *
 * <p>每个用户单独生成哈希（各自独立随机盐），而不是复用同一个哈希字符串——
 * 相同哈希会让"哪些用户密码相同"变得一目了然。</p>
 *
 * <pre>
 * 用法（密码走环境变量）：
 *   export MIGRATE_DB_URL="jdbc:mysql://localhost:3306/qinhu_oasis"
 *   export MIGRATE_DB_USER="root"
 *   export MIGRATE_DB_PASSWORD="..."        # 数据库密码
 *   export MIGRATE_DEFAULT_PASSWORD="..."   # 普通用户的新密码
 *   export MIGRATE_ADMIN_USERNAME="admin"
 *   export MIGRATE_ADMIN_PASSWORD="..."     # 管理员的新密码
 *   java -cp "target/migrate-classes:$(cat target/cp.txt)" MigratePasswordsToArgon2
 * </pre>
 *
 * <p>执行前请备份 sys_user 表。可重复执行（每次重新生成盐并覆盖）。</p>
 */
public class MigratePasswordsToArgon2 {

    /** 与 Argon2PasswordEncoderAdapter 保持一致的参数 */
    private static final int SALT_LENGTH = 16;
    private static final int HASH_LENGTH = 32;
    private static final int PARALLELISM = 1;
    private static final int MEMORY_KB = 16384;
    private static final int ITERATIONS = 2;

    public static void main(String[] args) throws Exception {
        String jdbcUrl = env("MIGRATE_DB_URL");
        String dbUser = env("MIGRATE_DB_USER");
        String dbPassword = env("MIGRATE_DB_PASSWORD");
        String defaultPassword = env("MIGRATE_DEFAULT_PASSWORD");
        String adminUsername = env("MIGRATE_ADMIN_USERNAME");
        String adminPassword = env("MIGRATE_ADMIN_PASSWORD");

        List<String> missing = new ArrayList<>();
        if (jdbcUrl.isEmpty()) missing.add("MIGRATE_DB_URL");
        if (dbUser.isEmpty()) missing.add("MIGRATE_DB_USER");
        if (dbPassword.isEmpty()) missing.add("MIGRATE_DB_PASSWORD");
        if (defaultPassword.isEmpty()) missing.add("MIGRATE_DEFAULT_PASSWORD");
        if (adminUsername.isEmpty()) missing.add("MIGRATE_ADMIN_USERNAME");
        if (adminPassword.isEmpty()) missing.add("MIGRATE_ADMIN_PASSWORD");
        if (!missing.isEmpty()) {
            System.err.println("缺少环境变量: " + String.join(", ", missing));
            System.err.println("密码类变量请通过环境变量提供，不要写在命令行参数里。");
            System.exit(2);
        }

        Argon2PasswordEncoder encoder =
                new Argon2PasswordEncoder(SALT_LENGTH, HASH_LENGTH, PARALLELISM, MEMORY_KB, ITERATIONS);

        List<Long> ids = new ArrayList<>();
        List<String> names = new ArrayList<>();

        try (Connection conn = DriverManager.getConnection(jdbcUrl, dbUser, dbPassword)) {
            conn.setAutoCommit(false);

            // 1. 读出所有用户（含已软删除的，避免残留旧格式哈希）
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT id, username FROM sys_user ORDER BY id")) {
                while (rs.next()) {
                    ids.add(rs.getLong("id"));
                    names.add(rs.getString("username"));
                }
            }
            System.out.println("待迁移用户数: " + ids.size());

            // 2. 逐个更新：独立盐的 Argon2id 哈希，并重置令牌版本使旧 JWT 全部失效
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE sys_user SET password = ?, token_version = 0, update_time = NOW() "
                            + "WHERE id = ?")) {
                int adminCount = 0;
                for (int i = 0; i < ids.size(); i++) {
                    String username = names.get(i);
                    boolean isAdmin = adminUsername.equalsIgnoreCase(username);
                    String plain = isAdmin ? adminPassword : defaultPassword;
                    if (isAdmin) adminCount++;

                    ps.setString(1, encoder.encode(plain));
                    ps.setLong(2, ids.get(i));
                    ps.addBatch();

                    // 只输出用户名与判定结果，不输出任何密码
                    System.out.printf("  [%s] id=%d username=%s%n",
                            isAdmin ? "管理员" : "普通", ids.get(i), username);
                }
                int[] affected = ps.executeBatch();
                System.out.println("已更新行数: " + affected.length + "（其中管理员 " + adminCount + " 个）");
            }

            conn.commit();
            System.out.println("迁移完成。所有旧 JWT 因 token_version 归零而失效，需重新登录。");
        }
    }

    private static String env(String name) {
        String v = System.getenv(name);
        return v == null ? "" : v.trim();
    }
}
