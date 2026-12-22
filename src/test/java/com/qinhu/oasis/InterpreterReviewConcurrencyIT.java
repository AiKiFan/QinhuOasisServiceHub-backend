package com.qinhu.oasis;

import com.qinhu.oasis.interpreter.service.InterpreterService;
import com.qinhu.oasis.interpreter.service.impl.InterpreterScoreService;
import com.qinhu.oasis.ugc.dto.CommentVO;
import com.qinhu.oasis.ugc.dto.CreateCommentReq;
import com.qinhu.oasis.ugc.service.BizCommentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 同一译员并发评价的串行化验证（D3）。
 *
 * <p>使用真实事务复现「先写入评价的事务尚未提交，后一个评价事务已开始并持有旧快照」的场景：
 * 第二个评价必须阻塞在译员档案行锁上，待第一个事务提交后通过当前读（FOR SHARE）拿到全部有效评价，
 * 最终评分与评价数完整包含两笔评价，不发生旧快照覆盖。</p>
 */
@SpringBootTest
@ActiveProfiles("test")
@Sql(statements = {
        "DELETE FROM biz_comment WHERE target_id = 985101 OR order_id IN (985111,985112,985113)",
        "DELETE FROM biz_order WHERE id IN (985111,985112,985113)",
        "DELETE FROM interpreter_profile WHERE id = 985101"
})
@Sql(statements = {
        "DELETE FROM biz_comment WHERE target_id = 985101 OR order_id IN (985111,985112,985113)",
        "DELETE FROM biz_order WHERE id IN (985111,985112,985113)",
        "DELETE FROM interpreter_profile WHERE id = 985101"
}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class InterpreterReviewConcurrencyIT {
    private static final long PROFILE = 985101L, INTERPRETER = 985102L, TOURIST = 985103L;
    private static final long ORDER_A = 985111L, ORDER_B = 985112L, ORDER_C = 985113L;

    @Autowired JdbcTemplate jdbc;
    @Autowired BizCommentService service;
    @Autowired InterpreterService interpreterService;
    @Autowired PlatformTransactionManager txManager;
    @Autowired InterpreterScoreService scoreService;

    private void fixture() {
        jdbc.update("INSERT INTO interpreter_profile (id,user_id,real_name,student_id,contact_phone,"
                + "rating,review_count,status) VALUES (?,?, 'IT Concurrency','IT-985101','00000000000',0,0,1)",
                PROFILE, INTERPRETER);
        long[] orderIds = {ORDER_A, ORDER_B, ORDER_C};
        for (int i = 0; i < orderIds.length; i++) {
            jdbc.update("INSERT INTO biz_order (id,order_no,order_type,user_id,interpreter_id,"
                            + "start_time,end_time,status,total_amount,paid_amount) "
                            + "VALUES (?, ?,1,?,?, ?,?,3,100,100)",
                    orderIds[i], "IT-CONC-" + i, TOURIST, INTERPRETER,
                    LocalDateTime.of(2032, 2, 1 + i, 9, 0), LocalDateTime.of(2032, 2, 1 + i, 10, 0));
        }
    }

    private CreateCommentReq req(long order, int rating) {
        CreateCommentReq r = new CreateCommentReq();
        r.setTargetId(PROFILE);
        r.setTargetType(5);
        r.setOrderId(order);
        r.setRating(rating);
        r.setContent("并发表述验证");
        r.setImages(List.of("/qosh-ugc-images/20261222/test.jpg"));
        return r;
    }

    private void assertScore(String rating, int count) {
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo(rating);
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isEqualTo(count);
    }

    @Test void concurrentFirstReviewsBothCounted() throws Exception {
        fixture();
        TransactionTemplate tx = new TransactionTemplate(txManager);
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> firstError = new AtomicReference<>();
        AtomicReference<CommentVO> secondResult = new AtomicReference<>();
        AtomicReference<Throwable> secondError = new AtomicReference<>();

        // 事务一：写入 5 分评价并完成首次重算，但在提交前停住，此时持有译员档案行锁且评价尚未提交
        Thread t1 = new Thread(() -> {
            try {
                tx.executeWithoutResult(status -> {
                    service.createComment(req(ORDER_A, 5), TOURIST);
                    written.countDown();
                    await(release);
                });
            } catch (Throwable e) {
                firstError.set(e);
            }
        }, "review-tx-1");
        t1.start();
        assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();

        // 事务二：并发提交另一笔 4 分评价，应先阻塞在档案行锁上，而不是立刻用旧快照统计并提交
        Thread t2 = new Thread(() -> {
            try {
                secondResult.set(service.createComment(req(ORDER_B, 4), TOURIST));
            } catch (Throwable e) {
                secondError.set(e);
            }
        }, "review-tx-2");
        t2.start();
        t2.join(500);
        assertThat(t2.isAlive()).as("第二个评价事务应阻塞在译员档案行锁上").isTrue();
        assertThat(secondResult.get()).isNull();

        release.countDown();
        t1.join(15_000);
        t2.join(15_000);
        assertThat(t1.isAlive()).isFalse();
        assertThat(t2.isAlive()).isFalse();
        assertThat(firstError.get()).isNull();
        assertThat(secondError.get()).isNull();
        assertThat(secondResult.get()).isNotNull();

        // 两笔评价都被统计：平均 (5+4)/2 = 4.50，评价数 2；而不是后提交者用旧快照覆盖成 1 条 4.00
        assertScore("4.50", 2);
        assertThat(service.listComments(PROFILE, 5, 1, 10).getTotal()).isEqualTo(2);
    }

    @Test void concurrentEditAndNewReviewBothCounted() throws Exception {
        fixture();
        // 预置一条已提交评价：5 分
        service.createComment(req(ORDER_A, 5), TOURIST);
        assertScore("5.00", 1);

        TransactionTemplate tx = new TransactionTemplate(txManager);
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> editError = new AtomicReference<>();
        AtomicReference<CommentVO> newResult = new AtomicReference<>();
        AtomicReference<Throwable> newError = new AtomicReference<>();

        // 事务一：把已有评价改为 3 分并重算（3.00/1），提交前停住并持有档案行锁
        Thread t1 = new Thread(() -> {
            try {
                tx.executeWithoutResult(status -> {
                    service.createComment(req(ORDER_A, 3), TOURIST);
                    written.countDown();
                    await(release);
                });
            } catch (Throwable e) {
                editError.set(e);
            }
        }, "review-edit-tx");
        t1.start();
        assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();

        // 事务二：并发新增另一笔 5 分评价，必须等改评事务提交后基于最新数据重算
        Thread t2 = new Thread(() -> {
            try {
                newResult.set(service.createComment(req(ORDER_B, 5), TOURIST));
            } catch (Throwable e) {
                newError.set(e);
            }
        }, "review-new-tx");
        t2.start();
        t2.join(500);
        assertThat(t2.isAlive()).as("改评持锁期间，新评价事务应被阻塞").isTrue();

        release.countDown();
        t1.join(15_000);
        t2.join(15_000);
        assertThat(t1.isAlive()).isFalse();
        assertThat(t2.isAlive()).isFalse();
        assertThat(editError.get()).isNull();
        assertThat(newError.get()).isNull();
        assertThat(newResult.get()).isNotNull();

        // 改后 3 分 + 新增 5 分 = 4.00 / 2 条，不会停留在改评时的 3.00/1 或新评的 5.00/1
        assertScore("4.00", 2);
        assertThat(service.listComments(PROFILE, 5, 1, 10).getTotal()).isEqualTo(2);
    }

    @Test void legacyCompletedCancelPendingSerializesWithNewReview() throws Exception {
        fixture();
        // 预置一条已完成订单的评价：5 分
        service.createComment(req(ORDER_A, 5), TOURIST);
        assertScore("5.00", 1);

        TransactionTemplate tx = new TransactionTemplate(txManager);
        CountDownLatch written = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicReference<Throwable> cancelError = new AtomicReference<>();
        AtomicReference<CommentVO> reviewResult = new AtomicReference<>();
        AtomicReference<Throwable> reviewError = new AtomicReference<>();

        // 事务一：模拟存量已完成订单转为取消待确认（评价转为不公开，重算后 0 条 0.00），提交前停住并持有档案行锁
        Thread t1 = new Thread(() -> {
            try {
                tx.executeWithoutResult(status -> {
                    Long profileId = scoreService.lockByInterpreterUserId(INTERPRETER);
                    jdbc.update("UPDATE biz_order SET status=7, prev_status=3, cancel_request_by='user', "
                            + "cancel_request_time=NOW() WHERE id=?", ORDER_A);
                    scoreService.recalculateLocked(profileId);
                    written.countDown();
                    await(release);
                });
            } catch (Throwable e) {
                cancelError.set(e);
            }
        }, "cancel-request-tx");
        t1.start();
        assertThat(written.await(10, TimeUnit.SECONDS)).isTrue();

        // 事务二：同时提交另一笔 4 分评价，必须等取消协商事务提交后再统计（该评价本身仍有效，计入 4.00/1）
        Thread t2 = new Thread(() -> {
            try {
                reviewResult.set(service.createComment(req(ORDER_B, 4), TOURIST));
            } catch (Throwable e) {
                reviewError.set(e);
            }
        }, "review-after-cancel-tx");
        t2.start();
        t2.join(500);
        assertThat(t2.isAlive()).as("取消协商持锁期间，新评价事务应被阻塞").isTrue();

        release.countDown();
        t1.join(15_000);
        t2.join(15_000);
        assertThat(t1.isAlive()).isFalse();
        assertThat(t2.isAlive()).isFalse();
        assertThat(cancelError.get()).isNull();
        assertThat(reviewError.get()).isNull();
        assertThat(reviewResult.get()).isNotNull();

        // 已完成订单已进入取消待确认，其评价不公开；只剩新提交的 4 分评价计入：4.00 / 1 条
        assertThat(jdbc.queryForObject("SELECT status FROM biz_order WHERE id=?", Integer.class, ORDER_A))
                .isEqualTo(7);
        assertScore("4.00", 1);
        assertThat(service.listComments(PROFILE, 5, 1, 10).getTotal()).isEqualTo(1);
    }

    private static void await(CountDownLatch latch) {
        try {
            if (!latch.await(15, TimeUnit.SECONDS)) {
                throw new IllegalStateException("等待测试放行超时");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        }
    }
}