package com.qinhu.oasis;

import com.qinhu.oasis.tourism.mapper.BizOrderMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("停车订单条件结算集成测试（真实数据库）")
class ParkingOrderSettlementIT {

    private static final long ORDER_ID = 980001L;
    private static final long INTERPRETER_ORDER_ID = 980002L;

    @Autowired
    private BizOrderMapper bizOrderMapper;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @BeforeEach
    void setUp() {
        jdbcTemplate.update("DELETE FROM biz_order WHERE id IN (?, ?)", ORDER_ID, INTERPRETER_ORDER_ID);
        jdbcTemplate.update("INSERT INTO biz_order (id, order_no, order_type, user_id, start_time, end_time, "
                        + "total_amount, paid_amount, status, deleted) VALUES (?, ?, 2, 100, NOW(), NOW(), 0, 0, 0, 0)",
                ORDER_ID, "IT-PARK-" + ORDER_ID);
        jdbcTemplate.update("INSERT INTO biz_order (id, order_no, order_type, user_id, start_time, end_time, "
                        + "total_amount, paid_amount, status, deleted) VALUES (?, ?, 1, 100, NOW(), NOW(), 0, 0, 0, 0)",
                INTERPRETER_ORDER_ID, "IT-INT-" + INTERPRETER_ORDER_ID);
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM biz_order WHERE id IN (?, ?)", ORDER_ID, INTERPRETER_ORDER_ID);
    }

    @Test
    @DisplayName("待支付停车订单结算后写回结束时间、应付/实付金额和完成状态，重复结算不再更新")
    void settleParkingOrderShouldWriteBackFieldsAndBeIdempotent() {
        LocalDateTime endTime = LocalDateTime.now().withNano(0);

        int updated = bizOrderMapper.settleParkingOrder(ORDER_ID, endTime,
                new BigDecimal("15.00"), new BigDecimal("15.00"));

        assertThat(updated).isEqualTo(1);
        Integer status = jdbcTemplate.queryForObject(
                "SELECT status FROM biz_order WHERE id = ?", Integer.class, ORDER_ID);
        LocalDateTime endTimeInDb = jdbcTemplate.queryForObject(
                "SELECT end_time FROM biz_order WHERE id = ?", LocalDateTime.class, ORDER_ID);
        BigDecimal totalAmount = jdbcTemplate.queryForObject(
                "SELECT total_amount FROM biz_order WHERE id = ?", BigDecimal.class, ORDER_ID);
        BigDecimal paidAmount = jdbcTemplate.queryForObject(
                "SELECT paid_amount FROM biz_order WHERE id = ?", BigDecimal.class, ORDER_ID);
        assertThat(status).isEqualTo(3);
        assertThat(endTimeInDb).isNotNull();
        assertThat(totalAmount).isEqualByComparingTo("15.00");
        assertThat(paidAmount).isEqualByComparingTo("15.00");

        int again = bizOrderMapper.settleParkingOrder(ORDER_ID, endTime,
                new BigDecimal("20.00"), new BigDecimal("20.00"));
        assertThat(again).isZero();
    }

    @Test
    @DisplayName("结算方法只作用于停车订单，不误改译员订单")
    void settleParkingOrderShouldIgnoreNonParkingOrder() {
        int updated = bizOrderMapper.settleParkingOrder(INTERPRETER_ORDER_ID, LocalDateTime.now(),
                new BigDecimal("10.00"), new BigDecimal("10.00"));

        assertThat(updated).isZero();
    }
}