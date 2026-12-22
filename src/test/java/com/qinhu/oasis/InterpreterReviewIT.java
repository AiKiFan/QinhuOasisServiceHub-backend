package com.qinhu.oasis;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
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

import static org.assertj.core.api.Assertions.*;

/** 连接测试库，核对资格、每单唯一、评分回写与两级回复的完整链路。 */
@SpringBootTest
@ActiveProfiles("test")
@Sql(statements = {
        "DELETE FROM biz_comment WHERE target_id IN (998831, 998999) OR order_id IN (998841,998842)",
        "DELETE FROM biz_order WHERE id IN (998841,998842)",
        "DELETE FROM interpreter_profile WHERE id = 998831"
})
@Sql(statements = {
        "DELETE FROM biz_comment WHERE target_id IN (998831, 998999) OR order_id IN (998841,998842)",
        "DELETE FROM biz_order WHERE id IN (998841,998842)",
        "DELETE FROM interpreter_profile WHERE id = 998831"
}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class InterpreterReviewIT {
    private static final long PROFILE = 998831L, INTERPRETER = 998832L, TOURIST = 998833L;
    @Autowired JdbcTemplate jdbc;
    @Autowired BizCommentService service;
    @Autowired InterpreterOrderMapper orders;
    @Autowired InterpreterService interpreterService;
    @Autowired InterpreterScoreService scoreService;
    @Autowired PlatformTransactionManager txManager;

    /** 模拟存量已处于取消待确认（prev_status=3）的订单，并按生产加锁顺序重算评分。 */
    private void legacyCompletedCancelRequest(long orderId) {
        new TransactionTemplate(txManager).executeWithoutResult(status -> {
            Long profileId = scoreService.lockByInterpreterUserId(INTERPRETER);
            jdbc.update("UPDATE biz_order SET status=7, prev_status=3, cancel_request_by='user', "
                    + "cancel_request_time=NOW() WHERE id=?", orderId);
            scoreService.recalculateLocked(profileId);
        });
    }

    private void fixture() {
        jdbc.update("INSERT INTO interpreter_profile (id,user_id,real_name,student_id,contact_phone,"
                + "rating,review_count,status) VALUES (?,?, 'IT Reviewer','IT-998831','00000000000',0,0,1)",
                PROFILE, INTERPRETER);
        for (int i = 0; i < 2; i++) {
            jdbc.update("INSERT INTO biz_order (id,order_no,order_type,user_id,interpreter_id,"
                    + "start_time,end_time,status,total_amount,paid_amount) "
                    + "VALUES (?, ?,1,?,?, ?,?,3,100,100)",
                    998841L + i, "IT-REVIEW-" + i, TOURIST, INTERPRETER,
                    LocalDateTime.of(2032,1,1 + i,9,0), LocalDateTime.of(2032,1,1 + i,10,0));
        }
    }

    private CreateCommentReq req(long order, int rating) {
        CreateCommentReq r = new CreateCommentReq();
        r.setTargetId(PROFILE); r.setTargetType(5); r.setOrderId(order);
        r.setRating(rating); r.setContent("真实服务评价");
        r.setImages(List.of("/qosh-ugc-images/20261222/test.jpg"));
        return r;
    }

    @Test void completedOrderReviewEditAndInterpreterReply() {
        fixture();
        assertThatThrownBy(() -> service.createComment(req(998841L, 5), 888L)).isInstanceOf(BizException.class);
        CommentVO first = service.createComment(req(998841L, 5), TOURIST);
        CommentVO second = service.createComment(req(998842L, 4), TOURIST);
        assertThat(first.getOrderId()).isEqualTo(998841L);
        assertThat(second.getOrderId()).isEqualTo(998842L);
        assertThat(orders.selectById(998841L).getIsCommented()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("4.50");
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isEqualTo(2);
        assertThat(service.listComments(PROFILE,5,1,10).getList()).hasSize(2);
        CreateCommentReq edit = req(998841L, 3);
        service.createComment(edit, TOURIST);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("3.50");
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isEqualTo(2);
        CreateCommentReq reply = req(998841L, 5);
        reply.setOrderId(null); reply.setRating(null); reply.setImages(null); reply.setParentId(first.getId());
        assertThatThrownBy(() -> service.createComment(reply, TOURIST)).isInstanceOf(BizException.class);
        service.createComment(reply, INTERPRETER);
        var roots = service.listComments(PROFILE,5,1,10).getList();
        assertThat(roots.stream().filter(c -> c.getId().equals(first.getId())).findFirst().orElseThrow().getReplies())
                .hasSize(1);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("3.50");
        jdbc.update("UPDATE biz_comment SET create_time = DATE_SUB(NOW(), INTERVAL 8 DAY) WHERE id=?", first.getId());
        assertThatThrownBy(() -> service.createComment(edit, TOURIST)).isInstanceOf(BizException.class);
        jdbc.update("UPDATE biz_order SET status=7 WHERE id=998842");
        assertThatThrownBy(() -> service.createComment(req(998842L, 5), TOURIST)).isInstanceOf(BizException.class);
    }

    @Test void unpaidOrderCannotBeReviewedUntilInterpreterConfirmsPayment() {
        fixture();
        jdbc.update("UPDATE biz_order SET paid_amount=0 WHERE id=998841");
        assertThatThrownBy(() -> service.createComment(req(998841L, 5), TOURIST))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.REVIEW_ORDER_NOT_PAID);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM biz_comment WHERE order_id=998841", Integer.class)).isZero();
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isZero();

        // 译员确认收款后游客可正常评价
        interpreterService.confirmPaymentReceived(998841L, INTERPRETER);
        assertThat(jdbc.queryForObject("SELECT paid_amount FROM biz_order WHERE id=998841", BigDecimal.class))
                .isPositive();
        CommentVO review = service.createComment(req(998841L, 5), TOURIST);
        assertThat(review.getOrderId()).isEqualTo(998841L);

        // 历史已有评价不受新前置条件影响，有效期内仍可编辑
        jdbc.update("UPDATE biz_order SET paid_amount=0 WHERE id=998841");
        service.createComment(req(998841L, 4), TOURIST);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("4.00");
    }

    @Test void cancelAfterReviewExcludesHistoryFromPublicScoreButPreservesRows() {
        fixture();
        CommentVO first = service.createComment(req(998841L, 5), TOURIST);
        CommentVO second = service.createComment(req(998842L, 3), TOURIST);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("4.00");
        assertThat(service.listComments(PROFILE,5,1,10).getTotal()).isEqualTo(2);

        legacyCompletedCancelRequest(998841L); // 模拟存量已完成订单已进入取消待确认
        assertThat(orders.selectById(998841L).getStatus()).isEqualTo(7);
        assertThat(service.listComments(PROFILE,5,1,10).getTotal()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("3.00");
        interpreterService.respondCancelRequest(998841L, INTERPRETER, false); // 拒绝后恢复评价
        assertThat(service.listComments(PROFILE,5,1,10).getTotal()).isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isEqualTo(2);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("4.00");

        legacyCompletedCancelRequest(998841L);
        interpreterService.respondCancelRequest(998841L, INTERPRETER, true); // 同意后永久取消
        assertThat(orders.selectById(998841L).getStatus()).isEqualTo(4);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM biz_comment WHERE id IN (?,?)", Integer.class,
                first.getId(), second.getId())).isEqualTo(2);
        assertThat(service.listComments(PROFILE,5,1,10).getTotal()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("3.00");
    }

    @Test void withdrawnRequestRestoresPublicReviewAndScore() {
        fixture();
        CommentVO review = service.createComment(req(998841L, 4), TOURIST);
        legacyCompletedCancelRequest(998841L);
        assertThat(service.listComments(PROFILE, 5, 1, 10).getTotal()).isZero();
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isZero();
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("0.00");
        interpreterService.withdrawCancelRequest(998841L, TOURIST);
        assertThat(orders.selectById(998841L).getStatus()).isEqualTo(3);
        assertThat(service.listComments(PROFILE, 5, 1, 10).getTotal()).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("4.00");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM biz_comment WHERE id=?", Integer.class, review.getId()))
                .isEqualTo(1);
    }

    @Test void nonInterpreterCommentCannotSquatOrderIdAndBlockReview() {
        fixture();
        // 其他类型评论恶意带上该订单 ID，期望不占用 order_id
        CreateCommentReq squat = new CreateCommentReq();
        squat.setTargetId(998999L);
        squat.setTargetType(2);
        squat.setContent("带订单号的攻略评论");
        squat.setOrderId(998841L);
        service.createComment(squat, 999001L);

        assertThat(jdbc.queryForObject(
                "SELECT COUNT(*) FROM biz_comment WHERE target_type=2 AND target_id=998999 AND order_id IS NOT NULL",
                Integer.class)).isZero();

        // 该订单的真实评价不受影响，可正常提交并回写评分
        CommentVO review = service.createComment(req(998841L, 5), TOURIST);
        assertThat(review.getOrderId()).isEqualTo(998841L);
        assertThat(jdbc.queryForObject("SELECT review_count FROM interpreter_profile WHERE id=?", Integer.class, PROFILE))
                .isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("5.00");
    }

    @Test void interpreterReplyIsLimitedToOnePerReviewAndImagesMustComeFromSiteStorage() {
        fixture();
        CommentVO review = service.createComment(req(998841L, 5), TOURIST);

        // 第一次回复成功，第二次回复被拒且不落库
        CreateCommentReq reply = req(998841L, 5);
        reply.setOrderId(null); reply.setRating(null); reply.setImages(null); reply.setParentId(review.getId());
        reply.setContent("感谢认可");
        service.createComment(reply, INTERPRETER);
        reply.setContent("再次感谢");
        assertThatThrownBy(() -> service.createComment(reply, INTERPRETER))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(com.qinhu.oasis.common.result.ResultCode.REVIEW_REPLY_LIMITED);
        assertThat(service.listComments(PROFILE, 5, 1, 10).getList().get(0).getReplies()).hasSize(1);

        // 评价配图只接受本站 UGC 存储地址（含历史绝对地址），其余一律参数错误
        for (String bad : List.of("https://evil.example.com/x.jpg", "javascript:alert(1)", "data:image/png;base64,AAAA",
                "/qosh-ugc-images/../other.jpg")) {
            CreateCommentReq invalid = req(998841L, 5);
            invalid.setImages(List.of(bad));
            assertThatThrownBy(() -> service.createComment(invalid, TOURIST))
                    .as("非法图片地址应被拒绝: %s", bad).isInstanceOf(BizException.class);
        }
        CreateCommentReq edit = req(998841L, 4);
        edit.setImages(List.of("http://localhost:9000/qosh-ugc-images/20260524/legacy.jpg"));
        service.createComment(edit, TOURIST);
        edit.setImages(List.of());
        service.createComment(edit, TOURIST);
        assertThat(jdbc.queryForObject("SELECT rating FROM interpreter_profile WHERE id=?", BigDecimal.class, PROFILE))
                .isEqualByComparingTo("4.00");
    }
}
