package com.qinhu.oasis;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 重复下单防护集成测试（真实数据库）
 *
 * <p>治理「连点/网络重试产生重复预约」问题。分两层验证：</p>
 * <ol>
 *   <li>条件唯一索引 {@code uk_order_active_booking} 确实拦住重复的活跃订单</li>
 *   <li>已取消/已完成的历史订单不参与唯一性，用户可重新预约同一时段</li>
 * </ol>
 *
 * <p>不用 Web 层，仅连本机 qinhu_oasis_test 库。</p>
 *
 * @author AiKiFan
 */
@SpringBootTest
@ActiveProfiles("test")
@DisplayName("重复下单防护集成测试（真实数据库）")
class DuplicateBookingIT {

    /** 测试用业务键，与其他数据隔离 */
    private static final long USER_ID = 980001L;
    private static final long INTERPRETER_ID = 980002L;
    private static final LocalDateTime START = LocalDateTime.of(2030, 6, 1, 9, 0);
    private static final LocalDateTime END = LocalDateTime.of(2030, 6, 1, 18, 0);

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Test
    @DisplayName("Spring 上下文与唯一索引就位")
    void indexExists() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM information_schema.STATISTICS "
                        + "WHERE TABLE_SCHEMA = DATABASE() AND TABLE_NAME = 'biz_order' "
                        + "AND INDEX_NAME = 'uk_order_active_booking'",
                Integer.class);
        assertThat(count).as("条件唯一索引应已建立").isNotNull().isPositive();
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id = 980001")
    @DisplayName("同一用户+译员+时段插入第二条活跃订单被数据库拒绝")
    void secondActiveOrderRejected() {
        insertOrder("IT-DUP-1", 0);

        assertThatThrownBy(() -> insertOrder("IT-DUP-2", 0))
                .as("重复的待接单订单应被唯一索引拒绝")
                .isInstanceOf(DuplicateKeyException.class);

        assertThat(countOrders()).isEqualTo(1);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id = 980001")
    @DisplayName("取消后可重新预约同一时段（历史订单不参与唯一性）")
    void canRebookAfterCancellation() {
        insertOrder("IT-CANCEL-1", 4);

        // 已取消的订单 active_flag 为 NULL，不参与唯一性比较，因此可以再下一条
        insertOrder("IT-DUP-3", 0);

        assertThat(countOrders()).isEqualTo(2);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id = 980001")
    @DisplayName("同一时段可以存在多条历史状态订单")
    void multipleHistoricalOrdersAllowed() {
        insertOrder("IT-HIST-1", 4);
        insertOrder("IT-HIST-2", 4);
        insertOrder("IT-HIST-3", 3);

        assertThat(countOrders()).isEqualTo(3);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id = 980001")
    @DisplayName("软删除后该订单不再占用唯一的活跃名额")
    void softDeletedOrderFreesTheSlot() {
        insertOrder("IT-DEL-1", 0);
        jdbcTemplate.update("UPDATE biz_order SET deleted = 1 WHERE order_no = 'IT-DEL-1'");

        // 原订单已软删，active_flag 变为 NULL，同一时段应可重新下单
        insertOrder("IT-DEL-2", 0);

        assertThat(countOrders()).isEqualTo(2);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id IN (980001, 981001)")
    @DisplayName("不同用户预约同一译员同一时段互不影响")
    void differentUsersDoNotConflict() {
        insertOrder("IT-U1", 0);

        jdbcTemplate.update(
                "INSERT INTO biz_order (order_no, order_type, user_id, interpreter_id, start_time, end_time, "
                        + "total_amount, paid_amount, status, create_time, update_time, deleted) "
                        + "VALUES (?, 1, ?, ?, ?, ?, 0, 0, 0, NOW(), NOW(), 0)",
                "IT-U2", USER_ID + 1000, INTERPRETER_ID,
                Timestamp.valueOf(START), Timestamp.valueOf(END));

        List<Map<String, Object>> rows = jdbcTemplate.queryForList(
                "SELECT order_no FROM biz_order WHERE interpreter_id = ? "
                        + "AND start_time = ? AND deleted = 0 AND status IN (0,1,2)",
                INTERPRETER_ID, Timestamp.valueOf(START));
        assertThat(rows).hasSize(2);
    }

    // ───────────── 辅助方法 ─────────────

    private void insertOrder(String orderNo, int status) {
        jdbcTemplate.update(
                "INSERT INTO biz_order (order_no, order_type, user_id, interpreter_id, start_time, end_time, "
                        + "total_amount, paid_amount, status, create_time, update_time, deleted) "
                        + "VALUES (?, 1, ?, ?, ?, ?, 0, 0, ?, NOW(), NOW(), 0)",
                orderNo, USER_ID, INTERPRETER_ID,
                Timestamp.valueOf(START), Timestamp.valueOf(END), status);
    }

    private int countOrders() {
        Integer count = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM biz_order WHERE user_id = ?", Integer.class, USER_ID);
        return count == null ? 0 : count;
    }
}