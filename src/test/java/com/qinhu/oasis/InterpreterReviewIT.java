package com.qinhu.oasis;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.ugc.dto.CommentVO;
import com.qinhu.oasis.ugc.dto.CreateCommentReq;
import com.qinhu.oasis.ugc.service.BizCommentService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.jdbc.Sql;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.*;

/** 连接测试库，核对资格、每单唯一、评分回写与两级回复的完整链路。 */
@SpringBootTest
@ActiveProfiles("test")
@Sql(statements = {
        "DELETE FROM biz_comment WHERE target_id = 998831 OR order_id IN (998841,998842)",
        "DELETE FROM biz_order WHERE id IN (998841,998842)",
        "DELETE FROM interpreter_profile WHERE id = 998831"
})
@Sql(statements = {
        "DELETE FROM biz_comment WHERE target_id = 998831 OR order_id IN (998841,998842)",
        "DELETE FROM biz_order WHERE id IN (998841,998842)",
        "DELETE FROM interpreter_profile WHERE id = 998831"
}, executionPhase = Sql.ExecutionPhase.AFTER_TEST_METHOD)
class InterpreterReviewIT {
    private static final long PROFILE = 998831L, INTERPRETER = 998832L, TOURIST = 998833L;
    @Autowired JdbcTemplate jdbc;
    @Autowired BizCommentService service;
    @Autowired InterpreterOrderMapper orders;

    private void fixture() {
        jdbc.update("INSERT INTO interpreter_profile (id,user_id,real_name,student_id,contact_phone,"
                + "rating,review_count,status) VALUES (?,?, 'IT Reviewer','IT-998831','00000000000',0,0,1)",
                PROFILE, INTERPRETER);
        for (int i = 0; i < 2; i++) {
            jdbc.update("INSERT INTO biz_order (id,order_no,order_type,user_id,interpreter_id,"
                    + "start_time,end_time,status,total_amount,paid_amount) "
                    + "VALUES (?, ?,1,?,?, ?,?,3,0,0)",
                    998841L + i, "IT-REVIEW-" + i, TOURIST, INTERPRETER,
                    LocalDateTime.of(2032,1,1 + i,9,0), LocalDateTime.of(2032,1,1 + i,10,0));
        }
    }

    private CreateCommentReq req(long order, int rating) {
        CreateCommentReq r = new CreateCommentReq();
        r.setTargetId(PROFILE); r.setTargetType(5); r.setOrderId(order);
        r.setRating(rating); r.setContent("真实服务评价");
        r.setImages(List.of("/ugc-images/test.jpg"));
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
}
