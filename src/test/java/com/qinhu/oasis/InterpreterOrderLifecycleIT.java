package com.qinhu.oasis;

import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;

/** 独立的测试库订单，验证 SQL 前置条件与挂起状态的唯一索引。 */
@SpringBootTest
@ActiveProfiles("test")
class InterpreterOrderLifecycleIT {
    private static final long TOURIST = 998831L, INTERPRETER = 998832L;
    @Autowired JdbcTemplate jdbc;
    @Autowired InterpreterOrderMapper mapper;
    @Autowired InterpreterService interpreterService;

    private long add(String suffix, int status, int hoursSinceCreated, int startOffset, int endOffset) {
        jdbc.update("INSERT INTO biz_order (order_no,order_type,user_id,interpreter_id,start_time,end_time,"
                + "total_amount,paid_amount,status,create_time,update_time,deleted) "
                + "VALUES (?,1,?,?,?,?,0,0,?,?,NOW(),0)",
                "IT-LIFE-" + suffix, TOURIST, INTERPRETER,
                LocalDateTime.now().plusHours(startOffset).plusMinutes(suffix.hashCode() & 31),
                LocalDateTime.now().plusHours(endOffset).plusMinutes(suffix.hashCode() & 31),
                status, LocalDateTime.now().minusHours(hoursSinceCreated));
        return jdbc.queryForObject("SELECT id FROM biz_order WHERE order_no=?", Long.class, "IT-LIFE-" + suffix);
    }

    private int status(long id) {
        return jdbc.queryForObject("SELECT status FROM biz_order WHERE id=?", Integer.class, id);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE order_no LIKE 'IT-LIFE-%'")
    void automaticTransitionsAndPendingCancellationIsolation() {
        long stale = add("stale", 0, 25, 10, 12);
        long due = add("due", 0, 1, -1, 1);
        long start = add("start", 1, 1, -1, 1);
        long complete = add("complete", 1, 1, -2, -1);
        long parked = add("parked", 3, 7, -2, -1);
        // 已完成订单已不允许新发起取消协商；此处模拟切换前已存在的存量取消待确认订单
        jdbc.update("UPDATE biz_order SET status=7, prev_status=3, cancel_request_by='user', "
                + "cancel_request_time=NOW() WHERE id=?", parked);
        assertThat(mapper.requestCancelConditionally(parked, 3, "user", "plan changed")).isZero();
        assertThat(status(parked)).isEqualTo(OrderStatus.CANCEL_PENDING);
        assertThat(mapper.autoCancelStalePendingOrders(24)).isGreaterThanOrEqualTo(2);
        assertThat(mapper.autoStartDueOrders()).isGreaterThanOrEqualTo(1);
        assertThat(interpreterService.autoCompleteOrders()).isGreaterThanOrEqualTo(1);
        assertThat(status(stale)).isEqualTo(4);
        assertThat(status(due)).isEqualTo(4);
        assertThat(status(start)).isEqualTo(2);
        assertThat(status(complete)).isEqualTo(3);
        assertThat(status(parked)).isEqualTo(7);
        assertThat(jdbc.queryForObject("SELECT cancelled_by FROM biz_order WHERE id=?", String.class, stale)).isEqualTo("system");
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE order_no LIKE 'IT-LIFE-%'")
    void receivedStatusFilterCountsBeforePagination() {
        long pending = add("filter-pending", 0, 1, 14, 16);
        long requested = add("filter-requested", 7, 7, 15, 17);
        assertThat(mapper.countByInterpreterIdAndStatus(INTERPRETER, 7)).isGreaterThanOrEqualTo(1);
        var rows = mapper.selectByInterpreterIdAndStatus(INTERPRETER, 7, 0, 1);
        assertThat(rows).hasSize(1);
        assertThat(rows.get(0).getId()).isEqualTo(requested);
        assertThat(rows.get(0).getStatus()).isEqualTo(7);
        assertThat(mapper.selectByInterpreterIdAndStatus(INTERPRETER, 7, 1, 1)).isEmpty();
        assertThat(status(pending)).isEqualTo(0);
    }

    @Test
    @Sql(statements = "DELETE FROM biz_order WHERE order_no LIKE 'IT-LIFE-%'")
    void twelveHourBoundaryRequestAndWithdrawPreserveBookingSlot() {
        long far = add("far", 1, 1, 13, 15);
        long near = add("near", 1, 1, 6, 8);
        long old = add("old", 2, 7, 11, 13);
        long done = add("done", 3, 7, -3, -2);
        // 已完成订单不再允许发起取消协商
        assertThat(mapper.requestCancelConditionally(done, 3, "user", "x")).isZero();
        assertThat(status(done)).isEqualTo(OrderStatus.COMPLETED);
        // 待服务：距开始不少于 12 小时可直接取消，进入 12 小时内只能发起协商
        assertThat(mapper.requestCancelConditionally(far, 1, "user", "x")).isZero();
        assertThat(mapper.cancelOrderConditionally(far, 4, "user", "x", 1)).isEqualTo(1);
        assertThat(mapper.cancelOrderConditionally(near, 4, "user", "x", 1)).isZero();
        assertThat(mapper.requestCancelConditionally(near, 1, "user", "near")).isEqualTo(1);
        assertThat(status(near)).isEqualTo(OrderStatus.CANCEL_PENDING);
        assertThat(mapper.withdrawCancelRequestConditionally(near, "user")).isEqualTo(1);
        assertThat(status(near)).isEqualTo(OrderStatus.ACCEPTED);
        // 服务中订单无论距开始多久都只能协商
        assertThat(mapper.cancelOrderConditionally(old, 4, "user", "x", 2)).isZero();
        assertThat(mapper.requestCancelConditionally(old, 2, "user", "late")).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT active_flag FROM biz_order WHERE id=?", Integer.class, old)).isEqualTo(1);
        assertThat(mapper.completeOrderConditionally(old, 3)).isZero();
        assertThat(mapper.markPaidConditionally(old, java.math.BigDecimal.ONE)).isZero();
        assertThat(mapper.respondCancelRequestConditionally(old, "interpreter", true)).isZero();
        assertThat(mapper.withdrawCancelRequestConditionally(old, "user")).isEqualTo(1);
        assertThat(status(old)).isEqualTo(2);
        assertThat(mapper.requestCancelConditionally(old, 2, "interpreter", "late")).isEqualTo(1);
        assertThat(mapper.respondCancelRequestConditionally(old, "interpreter", false)).isEqualTo(1);
        assertThat(status(old)).isEqualTo(2);
        assertThat(mapper.requestCancelConditionally(old, 2, "interpreter", "late")).isEqualTo(1);
        assertThat(mapper.respondCancelRequestConditionally(old, "interpreter", true)).isEqualTo(1);
        assertThat(status(old)).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT cancel_reason FROM biz_order WHERE id=?", String.class, old)).isEqualTo("late");
    }
}
