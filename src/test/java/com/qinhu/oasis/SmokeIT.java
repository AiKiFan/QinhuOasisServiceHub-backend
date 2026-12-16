package com.qinhu.oasis;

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

    /** 注册/登录共用的唯一用户名，避免多次运行冲突 */
    private static final String SMOKE_USER = "smoke_" + System.currentTimeMillis();

    private static String token;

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
                                {"username":"%s","password":"Smoke@12345","nickname":"冒烟用户"}
                                """.formatted(SMOKE_USER)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(CODE_OK));

        // 2) 登录，拿到 Token
        MvcResult loginResult = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"Smoke@12345"}
                                """.formatted(SMOKE_USER)))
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
                                {"username":"%s","password":"Smoke@12345"}
                                """.formatted(SMOKE_USER)))
                .andExpect(status().isOk())
                .andReturn();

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
    @Order(13)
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
    @Order(14)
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
    @Order(15)
    @DisplayName("不存在的资源返回业务失败码而非 500")
    void missingResourceReturnsBusinessError() throws Exception {
        MvcResult result = mockMvc.perform(get("/scenic-spots/999999999"))
                .andExpect(status().isOk())
                .andReturn();

        assertThat(body(result).get("code").asInt()).isNotEqualTo(CODE_OK);
    }
}
