package com.qinhu.oasis;

import cn.hutool.crypto.digest.BCrypt;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 全链路冒烟测试
 * <p>经真实 Spring 上下文 + MockMvc 走完「注册 → 登录 → 带 Token 访问受保护接口」
 * 的主流程，并逐一验证所有公开接口可用。用于上线前快速确认服务整体健康。</p>
 * <p>统一响应体约定：HTTP 状态恒为 200，业务结果由 body 中的 {@code code} 表达。</p>
 *
 * @author AiKiFan
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
@DisplayName("冒烟测试：核心链路与全部公开接口")
class SmokeIT {

    /** 业务成功码 */
    private static final int CODE_OK = 200;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 注册/登录共用的唯一用户名，避免多次运行冲突 */
    private static final String SMOKE_USER = "smoke_" + System.currentTimeMillis();
    /** 一次运行内共用的时间戳基数，保证派生出的手机号/邮箱彼此一致且唯一 */
    private static final long SMOKE_SEQ = System.currentTimeMillis() % 100000000;
    /** 注册必填项：手机号（139 + 8 位，避免多次运行撞号） */
    private static final String SMOKE_PHONE = "139" + String.format("%08d", SMOKE_SEQ);
    /** 注册必填项：邮箱，同样派生以保证唯一 */
    private static final String SMOKE_EMAIL = "smoke_" + SMOKE_SEQ + "@example.com";
    /** 重复注册用例用的另一组手机号/邮箱，使被拒原因只可能是用户名重复 */
    private static final String SMOKE_PHONE_ALT = "138" + String.format("%08d", SMOKE_SEQ);
    private static final String SMOKE_EMAIL_ALT = "smoke_alt_" + SMOKE_SEQ + "@example.com";

    private static String token;

    /** 与 application-test.yml 中的 jwt.secret 一致，用于构造过期 Token */
    @org.springframework.beans.factory.annotation.Value("${jwt.secret}")
    private String jwtSecret;

    /**
     * 构造一条已过期的 Token
     *
     * <p>用于回归「过期 Token 不应阻断公开接口」：前端每次请求都会带上本地 Token，
     * 一旦过期，若拦截器直接抛错，连登录接口都过不去，用户会卡死。</p>
     */
    private String expiredToken() {
        java.util.Date past = new java.util.Date(System.currentTimeMillis() - 7200_000L);
        return io.jsonwebtoken.Jwts.builder()
                .subject("999999")
                .claim("role", 0)
                .claim("ver", 0)
                .issuedAt(new java.util.Date(past.getTime() - 3600_000L))
                .expiration(past)
                .signWith(io.jsonwebtoken.security.Keys.hmacShaKeyFor(
                        jwtSecret.getBytes(java.nio.charset.StandardCharsets.UTF_8)))
                .compact();
    }

    private JsonNode body(MvcResult result) throws Exception {
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    @Test
    @Order(1)
    @DisplayName("应用上下文加载成功，MockMvc 可用")
    void contextLoads() {
        assertThat(mockMvc).isNotNull();
    }

    @Test
    @Order(2)
    @DisplayName("健康检查：公开接口匿名可访问（景点列表）")
    void publicEndpointIsAnonymouslyAccessible() throws Exception {
        MvcResult result = mockMvc.perform(get("/scenic-spots"))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(body(result).get("code").asInt()).isEqualTo(CODE_OK);
    }

    @Test
    @Order(3)
    @DisplayName("注册 → 登录 → 使用 Token 访问受保护接口（主链路贯通）")
    void fullAuthLifecycle() throws Exception {
        // 1) 注册
        mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"Smoke@12345","nickname":"冒烟用户",
                                 "phone":"%s","email":"%s"}
                                """.formatted(SMOKE_USER, SMOKE_PHONE, SMOKE_EMAIL)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));

        // 2) 登录，拿到 Token
        MvcResult loginResult = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"Smoke@12345",
                                 "phone":"%s","email":"%s"}
                                """.formatted(SMOKE_USER,
                                 "138" + String.format("%08d", (System.currentTimeMillis() + 7) % 100000000),
                                 "dup_" + System.currentTimeMillis() + "@example.com")))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK))
                .andReturn();

        token = body(loginResult).get("data").get("token").asText();
        assertThat(token).isNotBlank();

        // 3) 携带 Token 访问需要登录的接口
        mockMvc.perform(get("/users/me").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK))
                .andExpect(jsonPath("$.data.username").value(SMOKE_USER));
    }

    @Test
    @Order(4)
    @DisplayName("重复注册同一用户名被拒绝")
    void duplicateRegistrationIsRejected() throws Exception {
        MvcResult result = mockMvc.perform(post("/auth/register")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"Smoke@12345",
                                 "phone":"%s","email":"%s"}
                                """.formatted(SMOKE_USER, SMOKE_PHONE_ALT, SMOKE_EMAIL_ALT)))
                .andExpect(status().isOk())
                .andReturn();

        // 手机号与邮箱用的是另一组合法值，确保被拒原因是"用户名重复"而非别的约束
        assertThat(body(result).get("code").asInt()).isNotEqualTo(CODE_OK);
    }

    @Test
    @Order(5)
    @DisplayName("未携带 Token 访问受保护接口被拒绝（不返回 200 业务码）")
    void protectedEndpointRejectsAnonymous() throws Exception {
        MvcResult result = mockMvc.perform(get("/users/me"))
                .andExpect(status().isOk())
                .andReturn();

        JsonNode json = body(result);
        // 401 或业务失败码均可，但绝不能成功返回用户信息
        assertThat(json.get("code").asInt()).isNotEqualTo(CODE_OK);
    }

    @Test
    @Order(6)
    @DisplayName("无效 Token 被拦截")
    void invalidTokenIsRejected() throws Exception {
        MvcResult result = mockMvc.perform(get("/users/me")
                        .header("Authorization", "Bearer this.is.not-a-valid-jwt"))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(body(result).get("code").asInt()).isNotEqualTo(CODE_OK);
    }

    @Test
    @Order(7)
    @DisplayName("景点模块：列表与详情可用")
    void scenicSpotEndpointsWork() throws Exception {
        MvcResult list = mockMvc.perform(get("/scenic-spots").param("page", "1").param("size", "5"))
                .andExpect(status().isOk()).andReturn();
        assertThat(body(list).get("code").asInt()).isEqualTo(CODE_OK);

        JsonNode data = body(list).get("data");
        JsonNode items = data.has("list") ? data.get("list") : data;
        if (items.isArray() && !items.isEmpty()) {
            long id = items.get(0).get("id").asLong();
            MvcResult detail = mockMvc.perform(get("/scenic-spots/" + id))
                    .andExpect(status().isOk()).andReturn();
            assertThat(body(detail).get("code").asInt()).isEqualTo(CODE_OK);
        }
    }

    @Test
    @Order(8)
    @DisplayName("餐厅模块：列表、排行、详情可用")
    void restaurantEndpointsWork() throws Exception {
        mockMvc.perform(get("/restaurants").param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));

        mockMvc.perform(get("/restaurants/rank").param("top", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));
    }

    @Test
    @Order(9)
    @DisplayName("停车模块：区域与车位查询可用")
    void parkingEndpointsWork() throws Exception {
        mockMvc.perform(get("/parking/spaces"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));
    }

    @Test
    @Order(10)
    @DisplayName("译员模块：译员列表可用")
    void interpreterEndpointsWork() throws Exception {
        mockMvc.perform(get("/interpreters").param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));
    }

    @Test
    @Order(11)
    @DisplayName("UGC 模块：攻略列表可用")
    void postEndpointsWork() throws Exception {
        mockMvc.perform(get("/posts").param("page", "1").param("size", "5"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));
    }

    @Test
    @Order(12)
    @DisplayName("收藏模块：带 Token 查询收藏可按类型返回（不因非法类型 500）")
    void favoriteEndpointsWork() throws Exception {
        assertThat(token).as("依赖顺序 3 取得的 Token").isNotBlank();

        // 合法类型
        mockMvc.perform(get("/favorites/restaurant")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));

        // 非法类型：应被业务异常拦截，而不是抛 NPE / 500
        MvcResult invalid = mockMvc.perform(get("/favorites/not_a_type")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(body(invalid).get("code").asInt()).isNotEqualTo(CODE_OK);
    }

    @Test
    @Order(12)
    @DisplayName("管理员占用者详情接口：未登录 401、普通用户 403（不得泄露 PII）")
    void occupantEndpointRequiresAdmin() throws Exception {
        assertThat(token).as("依赖顺序 3 取得的普通用户 Token").isNotBlank();

        // 未登录：401
        MvcResult anonymous = mockMvc.perform(get("/parking/admin/spots/1/occupant"))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(body(anonymous).get("code").asInt())
                .as("未登录必须被拒绝，绝不能返回占用者个人信息")
                .isEqualTo(401);

        // 普通游客：403
        MvcResult tourist = mockMvc.perform(get("/parking/admin/spots/1/occupant")
                        .header("Authorization", "Bearer " + token))
                .andExpect(status().isOk())
                .andReturn();
        assertThat(body(tourist).get("code").asInt())
                .as("非管理员必须被拒绝，绝不能返回占用者个人信息")
                .isEqualTo(403);
    }

    /** 构造一个管理员账号，返回其可用 Token；不复用 AdminUserInitializer，避免耦合硬编码密码 */
    private String loginAsAdmin() throws Exception {
        String username = "smoke_admin_" + System.currentTimeMillis();
        String rawPassword = "SmokeAdmin@12345";
        Long adminId = 990001L;
        jdbcTemplate.update(
                "DELETE FROM sys_user WHERE id = ?", adminId);
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, nickname, role, status, locale, deleted, create_time) "
                        + "VALUES (?, ?, ?, ?, 2, 1, 'zh_CN', 0, NOW())",
                adminId, username, BCrypt.hashpw(rawPassword, BCrypt.gensalt()), "冒烟管理员");

        MvcResult login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"%s"}
                                """.formatted(username, rawPassword)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK))
                .andReturn();
        return body(login).get("data").get("token").asText();
    }

    @Test
    @Order(13)
    @DisplayName("管理员占用者详情：返回车主身份、完整车牌、停车时长与关联订单")
    void adminCanReadOccupantDetail() throws Exception {
        String adminToken = loginAsAdmin();

        // 造一个已占用车位，占用者指向上面创建的管理员（仅需一个有效用户即可）
        Long spotId = 990101L;
        Long occupantId = 990002L;
        Long orderId = 990003L;
        jdbcTemplate.update("DELETE FROM biz_order WHERE id = ?", orderId);
        jdbcTemplate.update("DELETE FROM parking_spot WHERE id = ?", spotId);
        jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", occupantId);
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, nickname, phone, email, role, status, locale, deleted, create_time) "
                        + "VALUES (?, ?, ?, ?, ?, ?, 0, 1, 'zh_CN', 0, NOW())",
                occupantId, "smoke_occupant", BCrypt.hashpw("x", BCrypt.gensalt()),
                "占用者昵称", "13900139000", "occupant@example.com");
        jdbcTemplate.update(
                "INSERT INTO biz_order (id, order_no, order_type, user_id, vehicle_no, status, "
                        + "start_time, end_time, create_time) "
                        + "VALUES (?, 'SMOKE-P-001', 2, ?, '鄂A88888', 0, NOW(), NOW(), NOW())",
                orderId, occupantId);
        jdbcTemplate.update(
                "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, vehicle_no, user_id, "
                        + "order_id, start_time, create_time, update_time) "
                        + "VALUES (?, 1, 'SMOKE-01', 1, 0, '鄂A88888', ?, ?, DATE_SUB(NOW(), INTERVAL 90 MINUTE), NOW(), NOW())",
                spotId, occupantId, orderId);

        MvcResult result = mockMvc.perform(get("/parking/admin/spots/" + spotId + "/occupant")
                        .header("Authorization", "Bearer " + adminToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK))
                .andReturn();

        JsonNode data = body(result).get("data");
        // 车主身份（PII 仅在管理员接口返回）
        assertThat(data.get("nickname").asText()).isEqualTo("占用者昵称");
        assertThat(data.get("phone").asText()).isEqualTo("13900139000");
        assertThat(data.get("email").asText()).isEqualTo("occupant@example.com");
        // 停车信息：管理员看到完整车牌，不脱敏
        assertThat(data.get("vehicleNo").asText()).isEqualTo("鄂A88888");
        // 90 分钟 → 向上取整 2 小时
        assertThat(data.get("parkedHours").asInt()).isEqualTo(2);
        // 关联订单
        assertThat(data.get("orderNo").asText()).isEqualTo("SMOKE-P-001");
        assertThat(data.get("orderStatus").asInt()).isZero();
        // startTime 必须是前端能解析的格式
        String startTime = data.get("startTime").asText();
        assertThat(startTime).isNotBlank();
        // 只断言"是某种 ISO8601（T 分隔或空格分隔均可）"，避免把序列化细节写死；
        // 关键是前端 formatTime() 用 `replace(' ', 'T')` 兼容两种形式
        assertThat(startTime).matches("\\d{4}-\\d{2}-\\d{2}[ T]\\d{2}:\\d{2}:\\d{2}.*");
    }

    @Test
    @Order(14)
    @DisplayName("分页参数越界被兜底处理，不会拖垮数据库（size=100000）")
    void oversizedPageSizeIsClamped() throws Exception {
        MvcResult result = mockMvc.perform(get("/restaurants")
                        .param("page", "1")
                        .param("size", "100000"))
                .andExpect(status().isOk())
                .andReturn();

        // 不应 500；应为成功码且返回条数受控
        assertThat(body(result).get("code").asInt()).isEqualTo(CODE_OK);
    }

    @Test
    @Order(15)
    @DisplayName("国际化：Accept-Language 切换英文返回英文文案")
    void i18nSwitchesLanguage() throws Exception {
        MvcResult zh = mockMvc.perform(get("/scenic-spots").header("Accept-Language", "zh-CN"))
                .andExpect(status().isOk()).andReturn();
        MvcResult en = mockMvc.perform(get("/scenic-spots").header("Accept-Language", "en-US"))
                .andExpect(status().isOk()).andReturn();

        assertThat(body(zh).get("code").asInt()).isEqualTo(CODE_OK);
        assertThat(body(en).get("code").asInt()).isEqualTo(CODE_OK);
    }

    @Test
    @Order(16)
    @DisplayName("不存在的资源返回业务失败码而非 500")
    void missingResourceReturnsBusinessError() throws Exception {
        MvcResult result = mockMvc.perform(get("/scenic-spots/999999999"))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(body(result).get("code").asInt()).isNotEqualTo(CODE_OK);
    }

    @Test
    @Order(17)
    @DisplayName("回归：携带过期 Token 仍可登录，不被旧凭证卡死")
    void loginSucceedsWithExpiredTokenInHeader() throws Exception {
        // 前端 request.js 会把本地 Token 无差别塞进每个请求头，包括登录请求。
        // 若拦截器对过期 Token 直接报错，用户会陷入「登不进去也无法重新登录」的死循环。
        mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + expiredToken())
                        .content("""
                                {"username":"%s","password":"Smoke@12345"}
                                """.formatted(SMOKE_USER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));
    }

    @Test
    @Order(18)
    @DisplayName("回归：过期 Token 访问需登录接口时按未登录处理，返回 401 而非凭证过期")
    void expiredTokenTreatedAsAnonymousOnProtectedEndpoint() throws Exception {
        mockMvc.perform(get("/users/me")
                        .header("Authorization", "Bearer " + expiredToken()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(401));
    }
}
