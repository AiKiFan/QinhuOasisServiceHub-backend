package com.qinhu.oasis;

import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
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

    @Autowired
    private InterpreterOrderMapper orderMapper;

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

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id = 980001")
    @DisplayName("已完成订单不再允许新发起取消，存量取消待确认不占用原时段、不与同时段新订单冲突")
    void completedOrderCancelRequestAfterRebookDoesNotCollide() {
        insertOrder("IT-DONE-1", 3);
        long oldId = orderId("IT-DONE-1");
        assertThat(activeFlag(oldId)).isNull();

        // 已完成订单不占时段；同一用户+译员+时段可重新下单
        insertOrder("IT-REBOOK-1", 0);
        assertThat(activeFlag(orderId("IT-REBOOK-1"))).isEqualTo(1);

        // 新规则下已完成订单不能再发起取消协商
        assertThat(orderMapper.requestCancelConditionally(oldId, OrderStatus.COMPLETED, "user", "行程变更"))
                .isZero();
        // 模拟存量已处于取消待确认（prev_status 3）的订单：active_flag 仍为 NULL，不撞唯一索引
        jdbcTemplate.update("UPDATE biz_order SET status=?, prev_status=?, cancel_request_by='user', "
                        + "cancel_request_time=NOW() WHERE id=?",
                OrderStatus.CANCEL_PENDING, OrderStatus.COMPLETED, oldId);
        assertThat(jdbcTemplate.queryForObject("SELECT status FROM biz_order WHERE id=?", Integer.class, oldId))
                .isEqualTo(OrderStatus.CANCEL_PENDING);
        assertThat(jdbcTemplate.queryForObject("SELECT prev_status FROM biz_order WHERE id=?", Integer.class, oldId))
                .isEqualTo(OrderStatus.COMPLETED);
        assertThat(activeFlag(oldId)).isNull();
        assertThat(countOrders()).isEqualTo(2);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id = 980001")
    @DisplayName("待服务发起的取消协商仍占用时段，重复预约继续被拦截")
    void cancelPendingFromWaitingServiceStillOccupiesSlot() {
        insertOrder("IT-WAIT-1", OrderStatus.WAITING_SERVICE);
        long id = orderId("IT-WAIT-1");
        jdbcTemplate.update("UPDATE biz_order SET start_time = DATE_ADD(NOW(), INTERVAL 6 HOUR), "
                + "end_time = DATE_ADD(NOW(), INTERVAL 8 HOUR) WHERE id = ?", id);

        assertThat(orderMapper.requestCancelConditionally(id, OrderStatus.WAITING_SERVICE, "user", "临时有事"))
                .isEqualTo(1);
        assertThat(activeFlag(id)).isEqualTo(1);
        assertThatThrownBy(() -> jdbcTemplate.update(
                "INSERT INTO biz_order (order_no, order_type, user_id, interpreter_id, start_time, end_time, "
                        + "total_amount, paid_amount, status, create_time, update_time, deleted) "
                        + "SELECT 'IT-WAIT-2', 1, user_id, interpreter_id, start_time, end_time, 0, 0, 0, NOW(), NOW(), 0 "
                        + "FROM biz_order WHERE id = ?", id))
                .as("待服务发起的取消待确认仍占用时段，应被唯一索引拒绝")
                .isInstanceOf(DuplicateKeyException.class);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE user_id = 980001")
    @DisplayName("服务中发起的取消协商同样占用时段，重复预约继续被拦截")
    void cancelPendingFromInProgressStillOccupiesSlot() {
        insertOrder("IT-PROG-1", OrderStatus.IN_PROGRESS);
        long id = orderId("IT-PROG-1");
        jdbcTemplate.update("UPDATE biz_order SET status = ?, prev_status = ? WHERE id = ?",
                OrderStatus.CANCEL_PENDING, OrderStatus.IN_PROGRESS, id);

        assertThat(activeFlag(id)).isEqualTo(1);
        assertThatThrownBy(() -> insertOrder("IT-PROG-2", OrderStatus.PENDING))
                .as("服务中发起的取消待确认仍占用时段，应被唯一索引拒绝")
                .isInstanceOf(DuplicateKeyException.class);
    }

    // ───────────── 辅助方法 ─────────────

    private long orderId(String orderNo) {
        Long id = jdbcTemplate.queryForObject(
                "SELECT id FROM biz_order WHERE order_no = ?", Long.class, orderNo);
        return id == null ? 0L : id;
    }

    private Integer activeFlag(long id) {
        return jdbcTemplate.queryForObject(
                "SELECT active_flag FROM biz_order WHERE id = ?", Integer.class, id);
    }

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