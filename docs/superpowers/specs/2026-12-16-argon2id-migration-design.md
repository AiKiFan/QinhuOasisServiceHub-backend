# Argon2id 密码迁移 + 四项安全修复 — 设计文档

> 日期：2026-12-16
> 状态：已获用户批准
> 范围：后端 `QinhuOasisServiceHub-backend`

## 一、需求

1. **密码哈希从 BCrypt 迁移到 Argon2id**
2. **把所有已有用户密码重置为 `123456`**；管理员保持 `Admin@123456`
   （当前测试阶段，账号均为测试账号，允许）
3. **一并修复以下四条**（Argon2id 本身不会改善它们）：

| # | 风险 | 位置 |
| --- | --- | --- |
| 1 | admin 密码硬编码 + 启动自动重置 + 日志打印 | `AdminUserInitializer` |
| 2 | 登录无限流 | `AuthController` |
| 3 | JWT 无法失效（改密/降权/禁用后旧 Token 7 天内仍有效） | `JwtUtil` / `AuthInterceptor` |
| 4 | 成本因子不一致（`gensalt()`=10 vs `gensalt(12)`=12） | `SysUserServiceImpl` / `AdminUserInitializer` |

## 二、为什么不是「加盐 + 对称加密」

用户曾提议该方案，已说明其不可行：

- **对称加密可逆**，数据库泄露 = 攻击者用密钥直接解出全部明文密码
- 密钥必须与应用同机存放（应用需解密），因此"数据库泄露"的后果从
  「需要爆破」升级为「解密即得」
- 密码校验只需判断"是否同一密码"，不需要还原原文
- 哈希单向且不可逆，是密码存储的唯一正确形态

Argon2id 进一步优于 BCrypt：内存硬（memory-hard），抗 GPU/ASIC 并行爆破。

## 三、Argon2id 参数与兼容性

选用 Spring Security 的 `Argon2PasswordEncoder`（6.5.x，本地仓库已有）。

**已实测验证：** `matches()` 会从 hash 自带的参数解析，与 encoder 实例的配置无关。
即 `encB.matches(pw, hashFromEncA) == true`。因此参数后续调整不会破坏老密码验证。

**升级路径设计：** 哈希字符串自带算法与参数，因此可以做到
「BCrypt 老 hash 仍能验证 → 验证成功时按需重算为 Argon2id」，
无需一次性强制重置。但本次按用户要求，直接全量重置为 `123456`。

## 四、密码编码器设计

抽 `PasswordEncoder` 接口（`encode` / `matches`），提供实现：

- `Argon2PasswordEncoderAdapter`：默认实现，参数固定
  - `saltLength=16, hashLength=32, parallelism=1, memory=16384(16MB), iterations=2`
  - 参数集中在单一类中，**结构上不可能出现"成本因子不一致"**（顺带修第 4 条）
- `DelegatingPasswordEncoder`：按 hash 前缀分派
  - `$argon2id$` → Argon2
  - `$2a$` / `$2b$` / `$2y$` → BCrypt（过渡期兼容历史数据）

## 五、四条修复的具体设计

### 5.1 移除硬编码密码与自动重置

- `AdminUserInitializer` **只创建、不重置**：账号不存在时创建，已存在则不做任何修改
- 管理员初始密码从配置读取，`application-local.yml`（已 gitignore）提供
- 删除所有打印密码的日志行
- 找不到配置时不静默使用默认值，记录明确告警

### 5.2 登录限流

Redis 计数器实现，双维度：

- 账号维度：`login:fail:user:{username}`，连续失败 5 次锁定 15 分钟
- IP 维度：`login:fail:ip:{ip}`，连续失败 20 次锁定 15 分钟

登录成功清除账号维度计数。锁定期间返回明确业务码与剩余时间。

### 5.3 JWT 可失效

- `sys_user` 新增 `token_version` 列（INT DEFAULT 0）
- JWT 载荷新增 `ver` claim，签发时写入当前用户的 `token_version`
- `AuthInterceptor` 解析 Token 后比对数据库中的 `token_version`，
  不一致则拒绝（`TOKEN_INVALID`）
- 以下场景自增 `token_version`，使旧 Token 立即失效：
  改密、改角色、禁用账号

**性能考虑：** 每个请求多一次用户查询。对该项目规模可接受；如需优化可加
Redis 缓存 `token_version`，本次不做（YAGNI）。

### 5.4 成本因子统一

由 5.1 的单一编码器结构保证，无需额外代码。

## 六、数据迁移

迁移工具：`scripts/MigratePasswordsToArgon2.java`（一次性，**不参与打包**）。
把 `sys_user.password` 全部重编码为 Argon2id：

- 普通用户 → 统一的新密码
- 指定管理员账号 → 保持独立密码（按 `MIGRATE_ADMIN_USERNAME` 判定）
- 同时把 `token_version` 归零，使全部旧 JWT 立即失效

**为什么是 Java 工具而不是 SQL 脚本：** 每个用户需要**各自独立的随机盐**，
复用同一个哈希字面量会让「哪些用户密码相同」一目了然。Argon2 的盐与参数
在运行时生成，靠 SQL 预置字面量无法做到逐用户独立盐。

**明文密码一律通过环境变量传入，不写在命令行参数里**——命令行会进入 shell
history 与进程列表（`ps`），把密码暴露给同机其他用户。工具不输出任何密码，
只输出用户名与「管理员/普通」判定结果。

**推荐用法（Windows）：** 直接执行包装脚本，它会自动读取
`application-local.yml` 的 datasource 并备份 `sys_user` 到 `target/backup/`，
新密码通过 `Read-Host -AsSecureString` 交互式输入：

```powershell
.\scripts\migrate-argon2.ps1
```

脚本源码为 UTF-8 **with BOM**——Windows PowerShell 5.1 会按系统 ANSI 代码页
解析无 BOM 的 `.ps1`，中文注释与字符串将变成乱码并导致语法错误。

也可手工调用（环境变量方式）：

```bash
export MIGRATE_DB_URL="jdbc:mysql://localhost:3306/qinhu_oasis"
export MIGRATE_DB_USER="root"
export MIGRATE_DB_PASSWORD="..."
export MIGRATE_DEFAULT_PASSWORD="..."
export MIGRATE_ADMIN_USERNAME="admin"
export MIGRATE_ADMIN_PASSWORD="..."
java -cp "target/migrate-classes:$(cat target/cp.txt)" MigratePasswordsToArgon2
```

**执行前必须备份 `sys_user`。** 工具可重复执行（每次重新生成盐并覆盖）。

## 七、测试

- **单元测试**
  - `PasswordEncoderTest`：Argon2id 编码可往返、不同盐产出不同 hash、
    BCrypt 老 hash 仍可验证、错误密码拒绝、参数从 hash 解析
  - `SysUserServiceImplTest`：注册使用新编码器、登录成功/失败
  - `LoginRateLimiterTest`：连续失败达阈值锁定、成功清零、锁定期间拒绝
  - `JwtTokenVersionTest`：ver claim 签发与校验、版本不匹配拒绝
- **集成测试**
  - `SmokeIT` 增补：未授权访问、限流触发、旧 Token 在改密后失效
- **回归**：`mvn verify` 全量通过（126 单元 + 30 集成/冒烟，共 156 个），
  且跑在已完成 Argon2id 迁移的库上

## 八、提交约定

按用户要求，改动**不自行 commit**，完成后列出改动由用户决定。
提交信息按 `D:/me/prompt/提交统一格式.md`：
`type(scope): 中文 message` + 3~6 条要点。
