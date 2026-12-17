package com.qinhu.oasis;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import cn.hutool.crypto.digest.BCrypt;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 车位列表接口的隐私字段过滤 — 集成测试（回归防护）
 *
 * <p>背景：{@code GET /parking/zones/{zoneId}/spots} 允许匿名访问，此前响应体里
 * 直接包含完整车牌号、车主用户 ID 与入场时间。前端的车牌脱敏 {@code maskPlate()}
 * 在客户端执行，只挡显示层，直接调用接口即可拿到明文——任何人遍历 zoneId
 * 就能拉走整个停车场的车牌与车主信息。</p>
 *
 * <p>现按<b>归属</b>过滤：只有该车位属于当前请求者时才下发这些字段。
 * 匿名请求没有任何车位归属自己，因此全部剔除。</p>
 *
 * @author AiKiFan
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DisplayName("车位列表隐私过滤：匿名下发字段必须被剔除")
class ParkingSpotPrivacyIT {

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private static final Long ZONE_ID = 994L;
    private static final Long SPOT_ID = 994001L;
    private static final Long OWNER_ID = 994002L;
    private static final String PLATE = "鄂A77777";

    private JsonNode getSpots(String token) throws Exception {
        jdbcTemplate.update("DELETE FROM parking_spot WHERE id = ?", SPOT_ID);
        jdbcTemplate.update(
                "INSERT INTO parking_spot (id, zone_id, spot_code, status, charger_type, vehicle_no, "
                        + "user_id, order_id, start_time, create_time, update_time) "
                        + "VALUES (?, ?, 'PRIV-01', 1, 0, ?, ?, NULL, NOW(), NOW(), NOW())",
                SPOT_ID, ZONE_ID, PLATE, OWNER_ID);

        var req = get("/parking/zones/" + ZONE_ID + "/spots");
        if (token != null) {
            req = req.header("Authorization", "Bearer " + token);
        }
        MvcResult result = mockMvc.perform(req).andExpect(status().isOk()).andReturn();
        return objectMapper.readTree(result.getResponse().getContentAsString());
    }

    private JsonNode firstSpot(JsonNode body) {
        assertThat(body.get("code").asInt()).isEqualTo(200);
        JsonNode list = body.get("data");
        assertThat(list).isNotNull();
        assertThat(list.size()).isEqualTo(1);
        return list.get(0);
    }

    @Test
    @DisplayName("匿名请求：车牌号、车主ID、入场时间全部不返回")
    void anonymousRequestGetsNoSensitiveFields() throws Exception {
        JsonNode spot = firstSpot(getSpots(null));

        assertThat(spot.get("vehicleNo"))
                .as("车牌号不得下发给匿名请求")
                .isNull();
        assertThat(spot.get("userId"))
                .as("车主用户ID不得下发给匿名请求")
                .isNull();
        assertThat(spot.get("startTime"))
                .as("入场时间不得下发给匿名请求")
                .isNull();
    }

    @Test
    @DisplayName("匿名请求仍能拿到渲染网格所需的非隐私字段")
    void anonymousRequestStillGetsRenderingFields() throws Exception {
        JsonNode spot = firstSpot(getSpots(null));

        assertThat(spot.get("spotCode").asText()).isEqualTo("PRIV-01");
        assertThat(spot.get("status").asInt()).isEqualTo(1);
        assertThat(spot.get("id").asLong()).isEqualTo(SPOT_ID);
    }

    @Test
    @DisplayName("已登录但非车主的请求：他人车位字段同样不下发")
    void otherUserGetsNoSensitiveFields() throws Exception {
        String token = loginAsTourist();

        JsonNode spot = firstSpot(getSpots(token));

        assertThat(spot.get("vehicleNo")).isNull();
        assertThat(spot.get("userId")).isNull();
        assertThat(spot.get("startTime")).isNull();
    }

    @Test
    @DisplayName("车主本人请求：保留自己的车牌与入场时间（结算流程依赖）")
    void ownerStillGetsOwnFields() throws Exception {
        // 让车主账号就是 OWNER_ID，登录后校验自己的车位字段完整
        String username = "priv_owner";
        String rawPassword = "PrivOwner@12345";
        jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", OWNER_ID);
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, nickname, role, status, locale, deleted, create_time) "
                        + "VALUES (?, ?, ?, '车主', 0, 1, 'zh_CN', 0, NOW())",
                OWNER_ID, username, BCrypt.hashpw(rawPassword, BCrypt.gensalt()));

        MvcResult login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"%s"}
                                """.formatted(username, rawPassword)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        String token = objectMapper.readTree(login.getResponse().getContentAsString())
                .get("data").get("token").asText();

        JsonNode spot = firstSpot(getSpots(token));

        assertThat(spot.get("vehicleNo").asText())
                .as("车主需要看到自己的车牌才能完成结算")
                .isEqualTo(PLATE);
        assertThat(spot.get("userId").asLong())
                .as("前端靠 userId 判断车位是否属于自己")
                .isEqualTo(OWNER_ID);
        assertThat(spot.get("startTime").asText())
                .as("前端靠 startTime 计算停车时长与费用")
                .isNotBlank();
    }

    private String loginAsTourist() throws Exception {
        String username = "priv_" + System.currentTimeMillis();
        String rawPassword = "Priv@12345";
        Long uid = 994100L;
        jdbcTemplate.update("DELETE FROM sys_user WHERE id = ?", uid);
        jdbcTemplate.update(
                "INSERT INTO sys_user (id, username, password, nickname, role, status, locale, deleted, create_time) "
                        + "VALUES (?, ?, ?, '路人', 0, 1, 'zh_CN', 0, NOW())",
                uid, username, BCrypt.hashpw(rawPassword, BCrypt.gensalt()));

        MvcResult login = mockMvc.perform(post("/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"username":"%s","password":"%s"}
                                """.formatted(username, rawPassword)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200))
                .andReturn();
        return objectMapper.readTree(login.getResponse().getContentAsString())
                .get("data").get("token").asText();
    }
}
