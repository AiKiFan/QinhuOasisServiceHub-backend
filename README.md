# 沁湖驿站 · Qinhu Oasis Service Hub Backend

<div align="center">

![Java](https://img.shields.io/badge/Java-17-007396?style=flat-square&logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-3.2.5-6DB33F?style=flat-square&logo=spring)
![MyBatis](https://img.shields.io/badge/MyBatis-3.0.3-F7B032?style=flat-square)
![Redis](https://img.shields.io/badge/Redis-Spring%20Data-DC382D?style=flat-square&logo=redis)
![MinIO](https://img.shields.io/badge/MinIO-8.5.9-E02F20?style=flat-square&logo=minio)
![JWT](https://img.shields.io/badge/JJWT-0.12.5-000000?style=flat-square&logo=json-web-tokens)

**沁湖驿站云服务平台 · 后端服务**

*Spring Boot 3 · MyBatis · Redis · MinIO · RESTful API*

</div>

---

## 1. 项目简介

沁湖驿站后端是面向智慧景区服务场景的 RESTful API 项目，为 H5、uni-app 小程序等前端提供统一的数据接口。当前代码覆盖游客端、译员端和管理员端三类角色，核心能力包括账号认证与邮箱验证码找回密码、景点与餐厅展示、译员申请与预约、译员订单自动流转与取消协商、译员评价、智慧停车、投诉建议、攻略内容发布与审核、收藏评论、文件上传、天气查询和后台管理。

项目基础路径为：

```text
http://localhost:8080/api
```

全局接口响应结构统一为：

```json
{
  "code": 200,
  "message": "success",
  "data": {}
}
```

---

## 2. 当前功能模块

| 模块 | 当前实现 |
| --- | --- |
| 用户认证 | 注册、登录、JWT 鉴权、当前用户信息查询与修改、修改密码、邮箱验证码、忘记密码重置；密码使用 Argon2id 哈希，登录失败按账号与 IP 限流 |
| 角色权限 | 支持游客、学生译员、管理员；后台接口通过角色校验保护 |
| 国际化 | 根据 `Accept-Language` 解析中英文环境，返回对应业务文案与展示字段 |
| 景点服务 | 景点列表、详情、后台新增/编辑/删除/上下架，中英文字段展示 |
| 餐厅服务 | 餐厅列表、分类/标签筛选、详情、热度排行、后台 CRUD，中英文名称展示；热度分按贝叶斯平均 + 评论数加权计算 |
| 译员服务 | 译员资料申请、证件上传、待审核资料修改、后台审核/编辑、审核通过后联动角色升级；列表展示评分、评价数与已完成订单数 |
| 译员订单 | 预约下单（幂等）、接单、拒单、分阶段取消与取消协商、完成、线下收款确认、我的订单、收到的订单、订单详情；支持定时自动超时取消、自动开始和自动完成 |
| 译员评价 | 已完成订单支持游客评价译员，评价可修改；评分和评价数按有效评价重算，已完成订单经协商取消后历史评价失效且不计分 |
| 智慧停车 | 停车区域、车位列表、车位预约、车牌占用校验、离场结算与计费 |
| 投诉建议 | 游客提交图文反馈、我的反馈、补充回复、关闭/确认解决、后台回复处理 |
| 攻略内容 | 官方攻略、游客攻略、动态内容；支持发布、编辑、图片管理、点赞、评论与楼层回复、收藏、公开/私密、审核与下架 |
| 收藏评论 | 对景点、餐厅、译员、攻略（`travel_guide`）进行收藏；评论按目标类型评价餐厅、攻略或译员订单，攻略评论支持两级回复 |
| 文件上传 | 图片上传至 MinIO，不同业务使用不同 Bucket 进行隔离 |
| 系统工具 | 图片清理、图片 URL 刷新、默认管理员初始化、Redis 基础数据初始化 |
| 天气查询 | 和风天气（JWT 鉴权），聚合实时天气与 3 日预报；30 分钟缓存，第三方异常时回退到 24 小时内最近一次真实数据，仍失败才返回兜底数据 |

---

## 3. 技术栈

| 类别 | 技术 | 版本/说明 |
| --- | --- | --- |
| JDK | Java | 17 |
| Web 框架 | Spring Boot | 3.2.5 |
| 数据访问 | MyBatis Spring Boot Starter | 3.0.3，XML Mapper |
| 数据库 | MySQL | Connector/J Runtime |
| 缓存 | Spring Data Redis | 用于排行榜、天气缓存、审核配置、分布式锁 |
| 对象存储 | MinIO Java SDK | 8.5.9 |
| 认证 | JJWT | 0.12.5，HS256 Token；密码使用 Argon2id 哈希 |
| 工具库 | Hutool | 5.8.26 |
| 参数校验 | Hibernate Validator | Spring Boot Validation |
| 构建工具 | Maven | 使用 `spring-boot-maven-plugin` 打包 |
| 部署 | Docker / Docker Compose | 前后端镜像与 MySQL、Redis、MinIO、Nginx 网关编排在 `deploy/` |
| 辅助 | Lombok | 简化实体、DTO、构造器代码 |

---

## 4. 项目结构

```text
QinhuOasisServiceHub-backend
├── src/main/java/com/qinhu/oasis
│   ├── common                 # 通用配置、拦截器、异常、返回体、天气、初始化器
│   ├── feedback               # 投诉建议模块
│   ├── interpreter            # 译员资料与译员订单模块
│   ├── restaurant             # 餐厅与排行榜模块
│   ├── sys                    # 用户、认证、收藏、系统管理模块
│   ├── tourism                # 景点、停车模块
│   └── ugc                    # 攻略、动态、评论、文件上传模块
├── src/main/resources
│   ├── mapper                 # MyBatis XML Mapper
│   ├── i18n                   # 国际化消息资源
│   ├── application.yml        # 通用配置
│   └── application-local.yml.example
├── deploy
│   ├── mysql-init/01-init.sql     # 唯一全量初始化 SQL（部署时首次建库用）
│   ├── sql-migrations/            # 历史增量迁移与数据回填脚本
│   ├── nginx/                     # 网关 Nginx 配置
│   ├── docker-compose.yml         # 六服务容器编排
│   └── README.md                  # 部署与运维说明
├── scripts
│   ├── init-test-db.sh            # 重建 qinhu_oasis_test 测试库
│   └── MigratePasswordsToArgon2.java
```

各业务模块基本保持 `controller / service / service.impl / mapper / entity / dto / vo` 分层，业务异常通过统一异常处理器返回结构化错误信息。

---

## 5. 核心设计说明

### 5.1 JWT 与权限上下文

- 登录成功后返回 JWT，前端在请求头中携带 `Authorization: Bearer <token>`。
- 鉴权拦截器解析 Token 后写入 `ThreadLocal` 上下文，业务层按需读取用户 ID、用户名和角色。
- 请求结束后在 `afterCompletion` 中清理 `ThreadLocal`，避免线程池复用导致用户信息串号。
- 角色值：`0` 游客、`1` 译员、`2` 管理员；译员申请审核通过后角色由 `0` 升级为 `1`。
- 未登录访问不会在网关层一刀切拒绝，公开接口可匿名访问；需要登录或管理员权限的业务方法内部进行校验。

### 5.2 国际化处理

- 前端通过 `Accept-Language` 传递 `zh-CN` 或 `en-US`。
- 后端拦截器解析语言环境，并在景点、餐厅、攻略等模块中按当前语言返回展示字段。
- i18n 资源位于 `src/main/resources/i18n`。

### 5.3 Redis 使用范围

当前 Redis 用途以缓存、配置和锁为主：

| Key/模式 | 用途 |
| --- | --- |
| `restaurant:rank` | 餐厅热度排行榜 ZSet，启动时初始化，查询排行时优先使用 |
| `weather:now:{lon},{lat}` | 天气 30 分钟缓存，降低第三方 API 调用频率 |
| `weather:last:{lon},{lat}` | 最近一次成功获取的真实天气，保留 24 小时，作为外部 API 故障时的兜底 |
| `guide:review:enabled` | 游客攻略审核开关，默认开启 |
| `parking:lock:spot:{spotId}` | 停车位预约分布式锁，使用 `setIfAbsent` 防止同一车位并发预约 |
| `login:fail:user:{username}` / `login:fail:ip:{ip}` | 登录失败次数限流计数 |
| `verify:code:*` / `verify:cooldown:*` / `verify:attempt:*` | 邮箱验证码、发送冷却与校验次数限制 |
| `idem:*` | 预约等幂等接口的一次性令牌，由 `Idempotency-Key` 请求头触发 |

注意：当前智慧停车模块不是 Redis Lua 扣库存模型，而是以数据库车位状态为准，配合 Redis 分布式锁完成车位级预约保护。

### 5.4 MinIO 文件存储

系统按业务拆分 Bucket，启动时由 `MinioBucketInitializer` 自动检查并创建：

| Bucket 配置项 | 默认 Bucket | 访问策略 | 用途 |
| --- | --- | --- | --- |
| `public-static` | `qosh-public-static` | public-read | 景区地图、官方攻略配图 |
| `interpreter-certs` | `qosh-interpreter-certs` | public-read | 译员资质/证件图片 |
| `ugc-images` | `qosh-ugc-images` | public-read | 攻略、评论、反馈等 UGC 图片 |
| `sys-assets` | `qosh-sys-assets` | 私有 | 报表导出、日志备份等系统资源 |

当前上传接口返回可直接访问的对象 URL（公共读 Bucket）。早期使用预签名 URL，因过期后图片失效改为公共读策略。如果部署环境更换域名、网关或 CDN，需要同步调整 MinIO endpoint 或前端 `SafeImage` 的地址兼容逻辑。

### 5.5 智慧停车模型

停车模块以车位为粒度，不再只维护区域库存数字：

- `GET /parking/spaces` 查询停车区域及可用数量。
- `GET /parking/zones/{zoneId}/spots` 查询区域下具体车位。
- `POST /parking/spots/{spotId}/book` 预约指定车位，并校验车牌是否已有未完成停车记录。
- `POST /parking/spots/{spotId}/settle` 离场结算，仅允许当前预约用户结算。
- 计费按实际停车时长向上取整，最少 1 小时。

并发控制采用两道防线，Redis 锁只作为减少冲突的第一道，数据库条件更新是最终一致性来源：

1. **Redis `setIfAbsent` 分布式锁**（锁超时 5 秒）：同一车位的并发请求先行互斥，快速返回"车位繁忙"。
2. **数据库条件更新（乐观并发控制）**：锁在 `finally` 中释放，而事务要等方法返回后才提交，两者之间存在短暂空窗。因此车位状态写入一律带上状态前置条件并判断影响行数：
   - 预约：`UPDATE parking_spot SET status=1, ... WHERE id=? AND status=0`，影响行数为 0 表示车位已被他人抢占，抛异常回滚本次订单。
   - 结算：`UPDATE parking_spot SET status=0, ... WHERE id=? AND status=1`，影响行数为 0 表示已被并发请求抢先结算，拒绝重复计费。

这一层兜底保证即使两个请求都通过了前置状态检查，数据库也只有一个能写入成功，从根上杜绝同一车位超卖与重复结算。

### 5.6 餐厅热度排行

热度分在用户评价餐厅时同步重算并写入 `sort_score`，再更新 Redis ZSet：

```text
bayesian = (餐厅均分 × 评论数 + C × M) / (评论数 + C)
sort_score = bayesian × 20 + log10(评论数 + 1) × 10
```

其中 `M` 为预设的全局平均分，`C` 为先验评论数。评论少的餐厅得分向 `M` 靠拢，评论多的餐厅按真实评分排序，避免“一条五星评论排在几千条四星八评论之前”。

### 5.7 攻略与 UGC 内容模型

`ugc_post` 目前承载官方攻略、游客攻略和动态内容：

| 字段/状态 | 说明 |
| --- | --- |
| `post_type = 1` | 官方攻略，通常由管理员发布 |
| `post_type = 2` | 游客攻略，受审核开关影响 |
| `post_type = 3` | 动态内容 |
| `status = 0` | 草稿 |
| `status = 1` | 已发布 |
| `status = 2` | 审核中 |
| `status = 3` | 已下架 |
| `is_private = 0/1` | 公开/私密 |

当前游客端公开列表只展示 `已发布 + 公开` 的内容；作者本人和管理员可查看自己的私密、审核中或下架内容。游客攻略创建、编辑后会根据审核开关重新计算状态，审核开启时进入审核中，审核关闭时直接发布。攻略支持标题、英文标题、摘要、正文、封面图、多图、点赞、评论、收藏和公开/私密管理。

攻略评论为两级结构：`biz_comment.parent_id` 指向所属的根评论，查询时一次取出各根评论下的回复并挂载到 `replies`。用户只能删除自己的评论（软删除）；删除自己的根评论时，自己在该评论下的回复一并软删除，他人的回复不受影响。

### 5.8 译员订单生命周期与评价

译员订单的状态流转为：待接单（0）→ 待服务（1）→ 进行中（2）→ 已完成（3）；取消为 4，取消协商挂起为 7。

- 预约下单至少提前一天，金额按译员时薪 × 服务小时数计算；下单接口支持 `Idempotency-Key` 幂等令牌，避免连点或重试生成重复订单。
- `InterpreterOrderLifecycleTask` 每分钟按数据库时钟推进订单：待接单超过默认 24 小时或已到服务开始时间则自动取消；到服务开始时间自动进入进行中；超过服务结束时间自动完成。
- 待接单订单双方可直接取消；待服务订单距开始时间不少于 12 小时可直接取消；不足 12 小时或进行中订单需进入取消协商，由对方同意后取消，拒绝或撤回则恢复原状态。已完成订单不再允许新发起取消。
- 所有状态变更均使用带原状态条件的更新语句，手动完成、自动完成、接单、取消等并发操作只有实际更新成功的一方才生效；已完成订单协商同意取消时会扣减译员的已完成订单数并重算评分。
- 译员接单后才向订单双方下发联系方式。项目未接入微信支付，双方线下转账后由译员调用确认收款接口；`app.payment.mock-enabled` 默认关闭，仅演示环境可开启模拟支付。
- 订单首次完成后累加译员档案的 `total_orders`；评价提交或修改后按有效一级评价重算译员 `rating` 与 `review_count`。评分与取消协商通过锁定译员档案行串行化，避免并发覆盖。
- 历史已完成订单可通过 `deploy/sql-migrations/interpreter-total-orders-backfill.sql` 重算 `total_orders`。

---

## 6. 接口概览

所有接口均带 `/api` 前缀，下表只列业务路径。

### 6.1 用户与系统

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/auth/register` | 用户注册 |
| POST | `/auth/login` | 用户登录 |
| POST | `/auth/verify-code` | 发送邮箱验证码（找回密码/改密） |
| POST | `/auth/reset-password` | 邮箱验证码重置密码 |
| GET | `/users/me` | 当前用户信息 |
| PUT | `/users/me` | 修改当前用户信息 |
| POST | `/users/me/password` | 已登录修改密码 |
| POST | `/sys/admin/cleanup/images` | 管理员清理无效图片 |
| POST | `/sys/admin/refresh-images` | 管理员刷新图片 URL |
| GET | `/weather/now` | 查询实时天气与 3 日预报 |

### 6.2 景点、餐厅、收藏

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/scenic-spots` | 景点列表 |
| GET | `/scenic-spots/{id}` | 景点详情 |
| GET | `/scenic-spots/admin/list` | 后台景点列表 |
| POST | `/scenic-spots/admin/create` | 新增景点 |
| PUT | `/scenic-spots/admin/update` | 修改景点 |
| DELETE | `/scenic-spots/admin/{id}` | 删除景点 |
| PUT | `/scenic-spots/admin/{id}/status` | 修改景点状态 |
| GET | `/restaurants` | 餐厅列表 |
| GET | `/restaurants/rank` | 餐厅排行榜 |
| GET | `/restaurants/{id}` | 餐厅详情 |
| GET | `/restaurants/admin/list` | 后台餐厅列表 |
| POST | `/restaurants/admin/create` | 新增餐厅 |
| PUT | `/restaurants/admin/update` | 修改餐厅 |
| DELETE | `/restaurants/admin/{id}` | 删除餐厅 |
| POST | `/favorites` | 添加收藏 |
| DELETE | `/favorites/{targetType}/{targetId}` | 取消收藏 |
| GET | `/favorites/check/{targetType}/{targetId}` | 检查收藏状态 |
| GET | `/favorites/{targetType}` | 按类型查询收藏 |
| GET | `/favorites` | 查询全部收藏 |

### 6.3 译员与订单

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| POST | `/interpreter/cert-upload` | 上传译员证件图片 |
| POST | `/interpreter/apply` | 申请成为译员 |
| GET | `/interpreters` | 译员列表 |
| GET | `/interpreters/{id}` | 译员详情 |
| GET | `/interpreter/my-profile` | 我的译员资料 |
| POST | `/interpreter/my-application` | 保存/更新我的译员申请 |
| GET | `/admin/interpreter-profiles` | 后台译员资料列表 |
| POST | `/admin/interpreter-profiles/{id}` | 后台编辑译员资料 |
| POST | `/admin/interpreter-profiles/{id}/review` | 后台审核译员申请 |
| POST | `/interpreter-orders` | 创建译员预约订单（支持幂等令牌） |
| GET | `/interpreter-orders/mine` | 我的预约订单 |
| GET | `/interpreter-orders/received` | 译员收到的订单（可按状态筛选） |
| GET | `/interpreter-orders/{id}` | 订单详情 |
| POST | `/interpreter-orders/{id}/accept` | 接单 |
| POST | `/interpreter-orders/{id}/reject` | 拒单 |
| POST | `/interpreter-orders/{id}/cancel` | 取消订单或发起取消协商 |
| POST | `/interpreter-orders/{id}/cancel-request/respond` | 同意/拒绝取消申请 |
| POST | `/interpreter-orders/{id}/cancel-request/withdraw` | 撤回取消申请 |
| POST | `/interpreter-orders/{id}/complete` | 游客确认完成或译员完成服务 |
| POST | `/interpreter-orders/{id}/confirm-payment` | 译员确认已收到线下转账 |
| POST | `/interpreter-orders/{id}/mock-pay` | 模拟支付（默认关闭，仅演示） |

### 6.4 停车、反馈、攻略

| 方法 | 路径 | 说明 |
| --- | --- | --- |
| GET | `/parking/spaces` | 停车区域列表 |
| GET | `/parking/zones/{zoneId}/spots` | 区域车位列表 |
| POST | `/parking/spots/{spotId}/book` | 预约车位 |
| POST | `/parking/spots/{spotId}/settle` | 离场结算 |
| POST | `/feedback` | 提交投诉建议 |
| GET | `/feedback/me` | 我的投诉建议 |
| GET | `/feedback/{id}` | 投诉建议详情 |
| PUT | `/feedback/{id}` | 修改待处理反馈 |
| POST | `/feedback/{id}/reply` | 用户补充回复 |
| POST | `/feedback/{id}/close` | 关闭反馈 |
| POST | `/feedback/{id}/resolve` | 确认已解决 |
| GET | `/admin/feedback` | 后台反馈列表 |
| GET | `/admin/feedback/{id}` | 后台反馈详情 |
| POST | `/admin/feedback/{id}/reply` | 后台回复反馈 |
| POST | `/files/upload` | 上传 UGC 图片 |
| GET | `/posts` | 攻略/动态公开列表 |
| GET | `/posts/{id}` | 攻略/动态详情 |
| POST | `/posts` | 发布攻略/动态 |
| GET | `/posts/mine` | 我的攻略/动态 |
| PUT | `/posts/{id}` | 编辑攻略/动态 |
| POST | `/posts/{id}/set-private` | 设置公开/私密 |
| DELETE | `/posts/{id}` | 删除自己的攻略/动态 |
| POST | `/posts/{id}/like` | 点赞/取消点赞 |
| GET | `/posts/{id}/like-status` | 查询当前用户是否已点赞 |
| GET | `/comments` | 评论列表（含楼层回复） |
| POST | `/comments` | 发表评论/回复 |
| DELETE | `/comments/{id}` | 删除自己的评论 |
| GET | `/admin/posts` | 后台攻略审核列表 |
| POST | `/admin/posts/{id}/publish` | 发布/审核通过 |
| POST | `/admin/posts/{id}/take-down` | 下架 |
| DELETE | `/admin/posts/{id}` | 后台删除 |
| GET | `/admin/config/guide-review` | 查询攻略审核开关 |
| POST | `/admin/config/guide-review` | 修改攻略审核开关 |

---

## 7. 本地开发

### 7.1 环境要求

- JDK 17+
- Maven 3.8+
- MySQL 8.x
- Redis 6+
- MinIO Server

### 7.2 配置步骤

1. 创建数据库：

```sql
CREATE DATABASE qinhu_oasis DEFAULT CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci;
```

2. 复制本地配置模板：

```bash
cd QinhuOasisServiceHub-backend
cp src/main/resources/application-local.yml.example src/main/resources/application-local.yml
```

3. 修改 `application-local.yml`：

```yaml
spring:
  datasource:
    url: jdbc:mysql://localhost:3306/qinhu_oasis?useUnicode=true&characterEncoding=utf8&serverTimezone=Asia/Shanghai
    username: your_db_username
    password: your_db_password
  data:
    redis:
      host: localhost
      port: 6379
      database: 4

minio:
  access-key: your_minio_access_key
  secret-key: your_minio_secret_key

jwt:
  secret: your-jwt-secret-key-at-least-256-bits-long-for-hs256
```

4. 初始化数据库：

- 全新数据库直接导入 `deploy/mysql-init/01-init.sql`，已包含完整表结构与初始化数据。
- 已有数据库不要直接覆盖整库导出；需要升级旧版本时，按 `deploy/sql-migrations/README.md` 的顺序执行对应增量脚本。

5. 启动 Redis 与 MinIO，并确认 MinIO Bucket 已创建且访问策略符合当前部署方式。

### 7.3 启动命令

```bash
cd QinhuOasisServiceHub-backend
mvn clean package -DskipTests
java -jar target/qinhu-oasis-backend-1.0.0-SNAPSHOT.jar
```

也可以在 IDE 中直接运行主启动类。

服务启动后访问：

```text
http://localhost:8080/api
```

### 7.4 测试

测试分三层，依赖关系不同，因此拆成两条命令：

| 层级 | 命名 | 依赖 | 命令 |
| --- | --- | --- | --- |
| 单元测试 | `*Test` | 无（纯 Mockito） | `mvn test` |
| 集成测试 | `*IT` | MySQL + Redis | `mvn verify` |
| 冒烟测试 | `SmokeIT` | MySQL + Redis | `mvn verify` |

```bash
# 1. 首次或需要重置测试库时执行（重建 qinhu_oasis_test 并清空 Redis DB 15）
bash scripts/init-test-db.sh

# 2. 只跑单元测试，几十毫秒级，适合频繁反馈
mvn test

# 3. 跑全部测试（单元 + 集成 + 冒烟）
mvn verify
```

覆盖范围（当前共 38 个单元测试类、11 个集成测试类）：

- **单元测试**：覆盖 `JwtUtil` 与 Token 版本、`LoginUser` 与鉴权拦截器、注册登录与密码/邮箱验证码/登录限流、收藏与分页、停车预约结算并发与隐私、景点与攻略、评论与评分重算、译员订单生命周期/取消协商/完成计数/联系方式可见性、幂等拦截、国际化资源与环境异常处理等。
- **集成测试**：覆盖真实 MySQL/Redis 下的重复预约与并发抢车位、停车订单结算与车位隐私、译员订单生命周期与详情、译员评价并发与评分重算、已完成订单数维护、搜索分页，以及 `SmokeIT` 注册 → 登录 → 受保护接口与公开接口主链路。

> 测试库结构与开发库必须保持一致。`scripts/init-test-db.sh` 会重建 `qinhu_oasis_test` 并直接导入
> `deploy/mysql-init/01-init.sql`，该文件已包含全部最新结构和历史兼容修复，请勿绕过脚本手工建库。

### 7.5 默认管理员

启动初始化器会创建或重置默认管理员：

```text
username: admin
password: Admin@123456
```

请在生产环境中及时修改默认密码，并妥善管理 `application-local.yml` 中的密钥。

---

## 8. 开发注意事项

- 项目代码遵循现有分层风格与阿里巴巴 Java 编码规范，新模块建议继续使用 Controller、Service、Mapper、DTO、VO 分层。
- 业务错误优先抛出 `BizException`，不要直接返回零散错误结构。
- 新增需要鉴权的接口时，应明确游客、译员、管理员的访问边界。
- 新增中英文展示字段时，需要同步考虑 `Accept-Language` 下的返回效果。
- 新增图片字段时，需要同步考虑 MinIO Bucket、图片清理、图片刷新和前端 `SafeImage` 兼容逻辑。
- 全新数据库使用 `deploy/mysql-init/01-init.sql`；已有数据库升级按 `deploy/sql-migrations/README.md` 选择对应增量脚本，避免直接覆盖整库导出。
- 容器化部署、服务器配置与运维命令见 [deploy/README.md](deploy/README.md)。
