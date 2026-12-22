package com.qinhu.oasis;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.dto.InterpreterOrderVO;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * 订单详情按 ID 单条查询：超过 100 单后最老订单仍可打开，且列表分页有稳定的 id 倒序兜底。
 */
@SpringBootTest
@ActiveProfiles("test")
@Sql(statements = {
        "DELETE FROM biz_order WHERE id BETWEEN 980101 AND 980399",
        "DELETE FROM interpreter_profile WHERE id = 980000"
})
@Sql(statements = {
        "DELETE FROM biz_order WHERE id BETWEEN 980101 AND 980399",
        "DELETE FROM interpreter_profile WHERE id = 980000"
}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class InterpreterOrderDetailIT {

    private static final long PROFILE = 980000L;
    private static final long TOURIST = 980010L;
    private static final long INTERPRETER = 980020L;
    private static final long STRANGER = 980030L;
    private static final long OLDEST_ORDER = 980101L;

    @Autowired JdbcTemplate jdbc;
    @Autowired InterpreterService interpreterService;
    @Autowired InterpreterOrderMapper orderMapper;

    private void insertProfile() {
        jdbc.update("INSERT INTO interpreter_profile (id,user_id,real_name,student_id,contact_phone,"
                        + "rating,review_count,status) VALUES (?,?, 'IT Detail','IT-980000','13800138000',0,0,1)",
                PROFILE, INTERPRETER);
    }

    private void insertOrder(long id, String orderNo, LocalDateTime createTime) {
        jdbc.update("INSERT INTO biz_order (id,order_no,order_type,user_id,interpreter_id,"
                        + "start_time,end_time,status,total_amount,paid_amount,create_time) "
                        + "VALUES (?, ?,1,?,?, ?,?,3,0,0, ?)",
                id, orderNo, TOURIST, INTERPRETER,
                LocalDateTime.of(2032, 3, 1, 9, 0), LocalDateTime.of(2032, 3, 1, 10, 0), createTime);
    }

    private void fixture101Orders() {
        insertProfile();
        LocalDateTime base = LocalDateTime.of(2026, 1, 1, 0, 0);
        for (int i = 0; i <= 100; i++) {
            // create_time 随 id 递增：按创建时间倒序取前 100 条时，最老的一笔恰好被截断
            insertOrder(980101L + i, "IT-DETAIL-" + i, base.plusMinutes(i));
        }
    }

    @Test
    void oldestOrderBeyondLatestHundredIsStillReadable() {
        fixture101Orders();
        Integer total = jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_order WHERE user_id=? AND order_type=1 AND deleted=0",
                Integer.class, TOURIST);
        assertThat(total).isEqualTo(101);

        InterpreterOrderVO asTourist = interpreterService.getOrderDetail(OLDEST_ORDER, TOURIST);
        assertThat(asTourist.getId()).isEqualTo(OLDEST_ORDER);
        assertThat(asTourist.getProfileId()).isEqualTo(PROFILE);
        assertThat(asTourist.getStatus()).isEqualTo(3);

        InterpreterOrderVO asInterpreter = interpreterService.getOrderDetail(OLDEST_ORDER, INTERPRETER);
        assertThat(asInterpreter.getId()).isEqualTo(OLDEST_ORDER);

        assertThatThrownBy(() -> interpreterService.getOrderDetail(OLDEST_ORDER, STRANGER))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FORBIDDEN);
    }

    @Test
    void sameSecondOrdersAreOrderedByIdDesc() {
        insertProfile();
        LocalDateTime sameSecond = LocalDateTime.of(2026, 6, 1, 0, 0);
        for (int i = 0; i < 3; i++) {
            insertOrder(980301L + i, "IT-DETAIL-TIE-" + i, sameSecond);
        }

        List<InterpreterOrderVO> page = orderMapper.selectByUserId(TOURIST, 0, 3);

        assertThat(page).extracting(InterpreterOrderVO::getId)
                .containsExactly(980303L, 980302L, 980301L);
    }
}