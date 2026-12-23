package com.qinhu.oasis;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 验证 interpreter_profile.total_orders 在手动完成、定时自动完成、已完成协商取消及排行排序中的维护。 */
@SpringBootTest
@ActiveProfiles("test")
@Sql(statements = {
        "DELETE FROM biz_comment WHERE order_id IN (986201,986202,986203,986204,986205)",
        "DELETE FROM biz_order WHERE id IN (986201,986202,986203,986204,986205)",
        "DELETE FROM interpreter_profile WHERE id IN (986101,986111,986113)"
})
@Sql(statements = {
        "DELETE FROM biz_comment WHERE order_id IN (986201,986202,986203,986204,986205)",
        "DELETE FROM biz_order WHERE id IN (986201,986202,986203,986204,986205)",
        "DELETE FROM interpreter_profile WHERE id IN (986101,986111,986113)"
}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class InterpreterTotalOrdersIT {
    private static final long PROFILE_A = 986101L, INTERP_A = 986102L, TOURIST = 986103L;
    private static final long PROFILE_HIGH = 986111L, USER_HIGH = 986112L;
    private static final long PROFILE_LOW = 986113L, USER_LOW = 986114L;

    @Autowired JdbcTemplate jdbc;
    @Autowired InterpreterService interpreterService;

    private void profile(long id, long userId, int totalOrders, String rating, int reviewCount) {
        jdbc.update("INSERT INTO interpreter_profile (id,user_id,real_name,student_id,contact_phone,"
                + "rating,review_count,total_orders,status) VALUES (?,?, ?,?, '00000000000', ?,?,?,1)",
                id, userId, "IT Totals-" + id, "IT-" + id, new java.math.BigDecimal(rating), reviewCount, totalOrders);
    }

    private void order(long id, long userId, long interpreterId, int status, int startOffsetDays, int endOffsetMinutes) {
        jdbc.update("INSERT INTO biz_order (id,order_no,order_type,user_id,interpreter_id,start_time,end_time,"
                        + "status,total_amount,paid_amount,deleted) VALUES (?,?,1,?,?,?,?,?,0,0,0)",
                id, "IT-TOTAL-" + id, userId, interpreterId,
                LocalDateTime.now().plusDays(startOffsetDays),
                LocalDateTime.now().plusMinutes(endOffsetMinutes), status);
    }

    private int totalOrders(long profileId) {
        return jdbc.queryForObject("SELECT total_orders FROM interpreter_profile WHERE id=?", Integer.class, profileId);
    }

    private int orderStatus(long orderId) {
        return jdbc.queryForObject("SELECT status FROM biz_order WHERE id=?", Integer.class, orderId);
    }

    @Test void manualCompletionIncrementsTotalOrdersOnlyOnce() {
        profile(PROFILE_A, INTERP_A, 0, "0.00", 0);
        order(986201L, TOURIST, INTERP_A, 1, 2, 2 * 24 * 60 + 120);

        interpreterService.completeOrder(986201L, TOURIST);
        assertThat(orderStatus(986201L)).isEqualTo(3);
        assertThat(totalOrders(PROFILE_A)).isEqualTo(1);

        // 重复完成（或并发后手）被条件更新拦下，不重复累加
        assertThatThrownBy(() -> interpreterService.completeOrder(986201L, INTERP_A)).isInstanceOf(BizException.class);
        assertThat(totalOrders(PROFILE_A)).isEqualTo(1);
    }

    @Test void autoCompleteIncrementsTotalOrdersPerCompletedOrder() {
        profile(PROFILE_A, INTERP_A, 0, "0.00", 0);
        order(986202L, TOURIST, INTERP_A, 2, -1, -60);
        order(986203L, TOURIST, INTERP_A, 1, -2, -120);

        int completed = interpreterService.autoCompleteOrders();
        assertThat(completed).isGreaterThanOrEqualTo(2);
        assertThat(orderStatus(986202L)).isEqualTo(3);
        assertThat(orderStatus(986203L)).isEqualTo(3);
        assertThat(totalOrders(PROFILE_A)).isEqualTo(2);

        // 再次执行定时任务不会重复累加
        interpreterService.autoCompleteOrders();
        assertThat(totalOrders(PROFILE_A)).isEqualTo(2);
    }

    @Test void legacyCompletedCancelApprovalDecrementsWithFloorAtZero() {
        profile(PROFILE_A, INTERP_A, 1, "0.00", 0);
        order(986204L, TOURIST, INTERP_A, 3, -2, -(2 * 24 * 60 - 120));
        order(986205L, TOURIST, INTERP_A, 3, -3, -(3 * 24 * 60 - 120));

        // 新规则：已完成订单不允许再发起取消协商，订单状态与已完成数不变
        assertThatThrownBy(() -> interpreterService.cancelOrder(986204L, TOURIST, "协商取消"))
                .isInstanceOf(BizException.class);
        assertThat(orderStatus(986204L)).isEqualTo(3);
        assertThat(totalOrders(PROFILE_A)).isEqualTo(1);

        // 存量已处于取消待确认（prev_status 3）的订单：对方拒绝恢复已完成也不扣减
        markLegacyCancelPending(986204L);
        assertThat(orderStatus(986204L)).isEqualTo(7);
        interpreterService.respondCancelRequest(986204L, INTERP_A, false);
        assertThat(orderStatus(986204L)).isEqualTo(3);
        assertThat(totalOrders(PROFILE_A)).isEqualTo(1);

        // 存量订单同意取消后变为已取消，扣减 1
        markLegacyCancelPending(986204L);
        interpreterService.respondCancelRequest(986204L, INTERP_A, true);
        assertThat(orderStatus(986204L)).isEqualTo(4);
        assertThat(totalOrders(PROFILE_A)).isZero();

        // 已是 0 时继续取消另一笔存量已完成订单，结果保持 0 不下溢
        markLegacyCancelPending(986205L);
        interpreterService.respondCancelRequest(986205L, INTERP_A, true);
        assertThat(orderStatus(986205L)).isEqualTo(4);
        assertThat(totalOrders(PROFILE_A)).isZero();
    }

    private void markLegacyCancelPending(long orderId) {
        jdbc.update("UPDATE biz_order SET status=7, prev_status=3, cancel_request_by='user', "
                + "cancel_request_reason='协商取消', cancel_request_time=NOW() WHERE id=?", orderId);
    }

    @Test void totalOrdersBreaksTieBetweenSameRatingAndReviewCount() {
        profile(PROFILE_HIGH, USER_HIGH, 5, "4.00", 1);
        profile(PROFILE_LOW, USER_LOW, 1, "4.00", 1);

        List<Long> ids = new ArrayList<>();
        for (int page = 1; page <= 50; page++) {
            var result = interpreterService.listInterpreters(null, page, 50);
            result.getList().forEach(vo -> ids.add(vo.getId()));
            if (result.getList().size() < 50 || ids.size() >= result.getTotal()) break;
        }
        assertThat(ids).contains(PROFILE_HIGH, PROFILE_LOW);
        assertThat(ids.indexOf(PROFILE_HIGH)).as("评分与评价数相同时 total_orders 更高者应排在前面")
                .isLessThan(ids.indexOf(PROFILE_LOW));
    }
}