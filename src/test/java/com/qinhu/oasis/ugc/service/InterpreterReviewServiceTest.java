package com.qinhu.oasis.ugc.service;

import com.qinhu.oasis.common.constant.CommentTargetType;
import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.impl.InterpreterScoreService;
import com.qinhu.oasis.restaurant.mapper.RestaurantMapper;
import com.qinhu.oasis.restaurant.service.RestaurantService;
import com.qinhu.oasis.tourism.entity.BizOrder;
import com.qinhu.oasis.ugc.dto.CreateCommentReq;
import com.qinhu.oasis.ugc.entity.BizComment;
import com.qinhu.oasis.ugc.mapper.BizCommentMapper;
import com.qinhu.oasis.ugc.mapper.UgcPostMapper;
import com.qinhu.oasis.ugc.service.impl.BizCommentServiceImpl;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InterpreterReviewServiceTest {
    @Mock BizCommentMapper comments;
    @Mock UgcPostMapper posts;
    @Mock InterpreterProfileMapper profiles;
    @Mock InterpreterScoreService scoreService;
    @Mock InterpreterOrderMapper orders;
    @Mock RestaurantMapper restaurants;
    @Mock RestaurantService restaurantService;
    @Mock I18nUtil i18n;
    @InjectMocks BizCommentServiceImpl service;
    final long user = 10L, interpreter = 20L, profileId = 30L, orderId = 40L;

    @BeforeEach void setup() {
        when(i18n.msg(any(ResultCode.class))).thenReturn("error");
        InterpreterProfile profile = new InterpreterProfile();
        profile.setId(profileId); profile.setUserId(interpreter);
        when(profiles.selectById(profileId)).thenReturn(profile);
        BizOrder order = new BizOrder();
        order.setId(orderId); order.setOrderType(1); order.setUserId(user);
        order.setInterpreterId(interpreter); order.setStatus(OrderStatus.COMPLETED);
        order.setPaidAmount(new BigDecimal("100.00"));
        when(orders.selectById(orderId)).thenReturn(order);
        when(orders.markCommentedConditionally(orderId)).thenReturn(1);
        when(scoreService.lockByProfileId(profileId)).thenReturn(profileId);
        when(comments.selectByTarget(eq(profileId), eq(CommentTargetType.INTERPRETER), anyInt(), anyInt())).thenReturn(List.of());
    }

    CreateCommentReq request() {
        CreateCommentReq req = new CreateCommentReq();
        req.setTargetType(CommentTargetType.INTERPRETER); req.setTargetId(profileId);
        req.setOrderId(orderId); req.setRating(4); req.setContent("服务可靠");
        req.setImages(List.of("/qosh-ugc-images/20261222/one.jpg"));
        return req;
    }

    @Test void orderMustBeCompletedOwnedAndBoundToProfile() {
        CreateCommentReq req = request();
        BizOrder order = orders.selectById(orderId);
        order.setStatus(OrderStatus.CANCEL_PENDING);
        assertThatThrownBy(() -> service.createComment(req, user)).isInstanceOf(BizException.class);
        order.setStatus(OrderStatus.COMPLETED);
        assertThatThrownBy(() -> service.createComment(req, 99L)).isInstanceOf(BizException.class);
        order.setInterpreterId(99L);
        assertThatThrownBy(() -> service.createComment(req, user)).isInstanceOf(BizException.class);
        verify(comments, never()).insert(any());
    }

    @Test void newReviewRequiresInterpreterConfirmedPayment() {
        BizOrder order = orders.selectById(orderId);
        order.setPaidAmount(null);
        assertThatThrownBy(() -> service.createComment(request(), user))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.REVIEW_ORDER_NOT_PAID);
        order.setPaidAmount(BigDecimal.ZERO);
        assertThatThrownBy(() -> service.createComment(request(), user))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.REVIEW_ORDER_NOT_PAID);
        verify(scoreService, never()).lockByProfileId(anyLong());
        verify(orders, never()).markCommentedConditionally(anyLong());
        verify(comments, never()).insert(any());

        // 译员确认收款后即可正常评价
        order.setPaidAmount(BigDecimal.ONE);
        service.createComment(request(), user);
        verify(comments).insert(any());
    }

    @Test void legacyExistingReviewStillEditableWhenPaymentNotRecorded() {
        BizOrder order = orders.selectById(orderId);
        order.setPaidAmount(BigDecimal.ZERO);
        BizComment existing = new BizComment();
        existing.setId(77L); existing.setOrderId(orderId); existing.setUserId(user);
        existing.setTargetId(profileId); existing.setTargetType(5);
        existing.setCreateTime(LocalDateTime.now().minusDays(1));
        when(comments.selectByOrderId(orderId)).thenReturn(existing);
        when(comments.updateById(any())).thenReturn(1);
        service.createComment(request(), user);
        verify(comments).updateById(any());
        verify(orders, never()).markCommentedConditionally(anyLong());
    }

    @Test void oldTargetTypeAndFreeReviewAreRejected() {
        CreateCommentReq req = request();
        req.setOrderId(null);
        assertThatThrownBy(() -> service.createComment(req, user)).isInstanceOf(BizException.class);
        req.setOrderId(orderId); req.setTargetType(CommentTargetType.INTERPRETER_ORDER);
        assertThatThrownBy(() -> service.createComment(req, user)).isInstanceOf(BizException.class);
    }

    @Test void newReviewLocksProfileMarksOrderPersistsAndRecalculates() {
        service.createComment(request(), user);
        verify(comments).insert(argThat(c -> c.getOrderId().equals(orderId) && c.getTargetId().equals(profileId)
                && c.getTargetType() == 5 && c.getImages().contains("one.jpg")));
        verify(orders).markCommentedConditionally(orderId);
        verify(comments, never()).selectByUserAndTarget(anyLong(), anyLong(), eq(5));

        // 顺序约束：先锁档案行 → 标记订单已评 → 写入评价 → 当前读重算，避免并发评价互相覆盖
        org.mockito.InOrder inOrder = inOrder(scoreService, orders, comments);
        inOrder.verify(scoreService).lockByProfileId(profileId);
        inOrder.verify(orders).markCommentedConditionally(orderId);
        inOrder.verify(comments).insert(any());
        inOrder.verify(scoreService).recalculateLocked(profileId);
    }

    @Test void existingReviewEditableSevenDaysButNotAfter() {
        BizComment existing = new BizComment();
        existing.setId(77L); existing.setOrderId(orderId); existing.setUserId(user);
        existing.setTargetId(profileId); existing.setTargetType(5);
        existing.setCreateTime(LocalDateTime.now().minusDays(6));
        when(comments.selectByOrderId(orderId)).thenReturn(existing);
        when(comments.updateById(any())).thenReturn(1);
        service.createComment(request(), user);
        verify(comments).updateById(argThat(c -> c.getId().equals(77L)));
        verify(orders, never()).markCommentedConditionally(anyLong());
        verify(scoreService).lockByProfileId(profileId);
        verify(scoreService).recalculateLocked(profileId);
        existing.setCreateTime(LocalDateTime.now().minusDays(8));
        assertThatThrownBy(() -> service.createComment(request(), user)).isInstanceOf(BizException.class);
        verify(scoreService, times(1)).recalculateLocked(profileId);
        verify(profiles, never()).updateRatingAndCount(anyLong(), any(), anyInt());
    }

    @Test void onlyProfileOwnerRepliesToExistingRootReview() {
        BizComment root = new BizComment();
        root.setId(77L); root.setTargetType(5); root.setTargetId(profileId);
        root.setOrderId(orderId); root.setUserId(user);
        when(comments.selectCommentByIdForUpdate(77L, 5)).thenReturn(root);
        CreateCommentReq req = request();
        req.setParentId(77L); req.setOrderId(null); req.setRating(null); req.setImages(null);
        assertThatThrownBy(() -> service.createComment(req, user)).isInstanceOf(BizException.class);
        when(comments.countInterpreterReplies(77L)).thenReturn(0);
        service.createComment(req, interpreter);
        verify(comments).insert(argThat(c -> c.getParentId().equals(77L)
                && c.getReplyToUserId().equals(user) && c.getRating() == null && c.getOrderId() == null));
        verify(scoreService, never()).lockByProfileId(anyLong());
        verify(scoreService, never()).recalculateLocked(anyLong());
        verify(profiles, never()).updateRatingAndCount(anyLong(), any(), anyInt());
    }

    @Test void secondInterpreterReplyOnSameReviewIsRejected() {
        BizComment root = new BizComment();
        root.setId(77L); root.setTargetType(5); root.setTargetId(profileId);
        root.setOrderId(orderId); root.setUserId(user);
        when(comments.selectCommentByIdForUpdate(77L, 5)).thenReturn(root);
        when(comments.countInterpreterReplies(77L)).thenReturn(1);
        CreateCommentReq req = request();
        req.setParentId(77L); req.setOrderId(null); req.setRating(null); req.setImages(null);

        assertThatThrownBy(() -> service.createComment(req, interpreter))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.REVIEW_REPLY_LIMITED);
        verify(comments, never()).insert(any());
    }

    @Test void reviewImagesMustUseSiteUgcStorage() {
        org.springframework.test.util.ReflectionTestUtils.setField(service, "minioEndpoint", "http://localhost:9000");
        // 外链、脚本伪协议、数据协议、路径穿越与超量图片均拒绝
        for (String bad : List.of("https://evil.example.com/a.jpg", "javascript:alert(1)", "data:image/png;base64,AAAA",
                "/qosh-ugc-images/../secret.jpg", "/other-bucket/a.jpg", " /qosh-ugc-images/a.jpg", "")) {
            CreateCommentReq req = request();
            req.setImages(List.of(bad));
            assertThatThrownBy(() -> service.createComment(req, user))
                    .as("非法图片地址应被拒绝: %s", bad)
                    .isInstanceOf(BizException.class);
        }
        CreateCommentReq tooMany = request();
        tooMany.setImages(List.of("/qosh-ugc-images/a.jpg", "/qosh-ugc-images/b.jpg",
                "/qosh-ugc-images/c.jpg", "/qosh-ugc-images/d.jpg"));
        assertThatThrownBy(() -> service.createComment(tooMany, user)).isInstanceOf(BizException.class);
        verify(comments, never()).insert(any());

        // 历史绝对地址（与配置的 minio.endpoint 一致）与清空图片允许通过
        CreateCommentReq legacy = request();
        legacy.setImages(List.of("http://localhost:9000/qosh-ugc-images/20260524/old.jpg"));
        service.createComment(legacy, user);
        verify(comments).insert(argThat(c -> c.getImages().contains("old.jpg")));
        CreateCommentReq cleared = request();
        cleared.setImages(List.of());
        service.createComment(cleared, user);
        verify(comments, times(2)).insert(any());
    }

    @Test void nonInterpreterCommentIgnoresIncomingOrderId() {
        CreateCommentReq req = new CreateCommentReq();
        req.setTargetType(CommentTargetType.POST);
        req.setTargetId(1L);
        req.setContent("攻略评论");
        req.setOrderId(orderId);

        service.createComment(req, user);

        verify(comments).insert(argThat(c -> c.getTargetType() == CommentTargetType.POST
                && c.getTargetId().equals(1L) && c.getOrderId() == null));
        verify(posts).incrementCommentCount(1L);
    }
}
