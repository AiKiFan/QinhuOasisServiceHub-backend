package com.qinhu.oasis.interpreter.service;

import com.qinhu.oasis.common.constant.InterpreterStatus;
import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.interpreter.entity.InterpreterProfile;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
import com.qinhu.oasis.interpreter.service.impl.InterpreterScoreService;
import com.qinhu.oasis.interpreter.service.impl.InterpreterServiceImpl;
import com.qinhu.oasis.sys.mapper.SysUserMapper;
import com.qinhu.oasis.tourism.entity.BizOrder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.time.LocalDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InterpreterOrderLifecycleTest {
    private static final long ORDER = 9001L, TOURIST = 100L, INTERPRETER = 200L;
    @Mock InterpreterOrderMapper orderMapper;
    @Mock InterpreterProfileMapper profileMapper;
    @Mock InterpreterScoreService scoreService;
    @Mock SysUserMapper userMapper;
    @Mock I18nUtil i18n;
    @InjectMocks InterpreterServiceImpl service;

    private static final long PROFILE_ID = 55L;

    @BeforeEach void setup() {
        when(i18n.msg(any(ResultCode.class))).thenReturn("error");
        when(scoreService.lockByInterpreterUserId(INTERPRETER)).thenReturn(PROFILE_ID);
    }

    private BizOrder order(int status, LocalDateTime created) {
        BizOrder o = new BizOrder();
        o.setId(ORDER);
        o.setOrderType(1);
        o.setStatus(status);
        o.setUserId(TOURIST);
        o.setInterpreterId(INTERPRETER);
        o.setCreateTime(created);
        o.setStartTime(LocalDateTime.now().plusDays(2));
        o.setEndTime(LocalDateTime.now().plusDays(3));
        return o;
    }

    @Test void acceptAfterStartEntersInProgressAndExpiredCannotAccept() {
        BizOrder started = order(OrderStatus.PENDING, LocalDateTime.now().minusHours(1));
        started.setStartTime(LocalDateTime.now().minusMinutes(10));
        started.setEndTime(LocalDateTime.now().plusHours(1));
        when(orderMapper.selectById(ORDER)).thenReturn(started);
        when(orderMapper.acceptOrderConditionally(anyLong(), anyLong(), anyInt(), anyInt())).thenReturn(1);
        service.acceptOrder(ORDER, INTERPRETER);
        verify(orderMapper).acceptOrderConditionally(ORDER, INTERPRETER, OrderStatus.IN_PROGRESS, OrderStatus.PENDING);
        started.setEndTime(LocalDateTime.now().minusMinutes(1));
        assertThatThrownBy(() -> service.acceptOrder(ORDER, INTERPRETER)).isInstanceOf(BizException.class);
    }

    @Test void directCancellationWhenStartAtLeastTwelveHoursAway() {
        BizOrder upcoming = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusHours(1));
        when(orderMapper.selectById(ORDER)).thenReturn(upcoming);
        when(orderMapper.cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(1);
        assertThat(service.cancelOrder(ORDER, TOURIST, "reason")).isEqualTo("cancelled");
        verify(orderMapper).cancelOrderConditionally(ORDER, OrderStatus.CANCELLED, "user", "reason", OrderStatus.ACCEPTED);
        verify(orderMapper, never()).requestCancelConditionally(anyLong(), anyInt(), anyString(), any());
        // 待服务订单直接取消不改动评分口径，但仍先锁档案行（统一加锁顺序），且不重算评分
        verify(scoreService).lockByInterpreterUserId(INTERPRETER);
        verify(scoreService, never()).recalculateLocked(anyLong());
    }

    @Test void lateCancellationRequiresAgreementAndOnlyCounterpartyCanRespond() {
        BizOrder old = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusHours(7));
        old.setStartTime(LocalDateTime.now().plusHours(6));
        when(orderMapper.selectById(ORDER)).thenReturn(old);
        // SQL 条件未命中直接取消（距开始不足 12 小时）时才转为发起取消申请
        when(orderMapper.cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(0);
        when(orderMapper.requestCancelConditionally(anyLong(), anyInt(), anyString(), any())).thenReturn(1);
        assertThat(service.cancelOrder(ORDER, TOURIST, "reason")).isEqualTo("cancelRequested");
        verify(orderMapper).requestCancelConditionally(ORDER, OrderStatus.ACCEPTED, "user", "reason");
        old.setStatus(OrderStatus.CANCEL_PENDING);
        old.setPrevStatus(OrderStatus.ACCEPTED);
        old.setCancelRequestBy("user");
        assertThatThrownBy(() -> service.respondCancelRequest(ORDER, TOURIST, true))
                .isInstanceOf(BizException.class);
        when(orderMapper.respondCancelRequestConditionally(anyLong(), anyString(), anyBoolean())).thenReturn(1);
        service.respondCancelRequest(ORDER, INTERPRETER, false);
        verify(orderMapper).respondCancelRequestConditionally(ORDER, "user", false);
        when(orderMapper.withdrawCancelRequestConditionally(anyLong(), anyString())).thenReturn(1);
        service.withdrawCancelRequest(ORDER, TOURIST);
        verify(orderMapper).withdrawCancelRequestConditionally(ORDER, "user");
        // 待服务发起的协商不改变评价可见性，不重算评分
        verify(scoreService, never()).recalculateLocked(anyLong());
    }

    @Test void completedOrderCannotInitiateCancellationButLegacyRequestStillProcessed() {
        BizOrder completed = order(OrderStatus.COMPLETED, LocalDateTime.now().minusDays(2));
        when(orderMapper.selectById(ORDER)).thenReturn(completed);

        // 新规则：已完成订单拒绝发起取消/协商，不改订单、不改评分
        assertThatThrownBy(() -> service.cancelOrder(ORDER, TOURIST, "reason"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.ORDER_STATUS_INVALID);
        verify(orderMapper, never()).cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt());
        verify(orderMapper, never()).requestCancelConditionally(anyLong(), anyInt(), anyString(), any());
        verify(scoreService, never()).recalculateLocked(anyLong());

        // 存量已处于取消待确认（prev_status=3）的订单：对方拒绝与申请人撤回仍继续用当前读重算评分
        when(orderMapper.respondCancelRequestConditionally(anyLong(), anyString(), anyBoolean())).thenReturn(1);
        when(orderMapper.withdrawCancelRequestConditionally(anyLong(), anyString())).thenReturn(1);
        completed.setStatus(OrderStatus.CANCEL_PENDING);
        completed.setPrevStatus(OrderStatus.COMPLETED);
        completed.setCancelRequestBy("user");
        service.respondCancelRequest(ORDER, INTERPRETER, false);
        org.mockito.InOrder respond = inOrder(scoreService, orderMapper);
        respond.verify(scoreService).lockByInterpreterUserId(INTERPRETER);
        respond.verify(orderMapper).respondCancelRequestConditionally(ORDER, "user", false);
        respond.verify(scoreService).recalculateLocked(PROFILE_ID);

        service.withdrawCancelRequest(ORDER, TOURIST);
        org.mockito.InOrder withdraw = inOrder(scoreService, orderMapper);
        withdraw.verify(scoreService).lockByInterpreterUserId(INTERPRETER);
        withdraw.verify(orderMapper).withdrawCancelRequestConditionally(ORDER, "user");
        withdraw.verify(scoreService).recalculateLocked(PROFILE_ID);
        verify(scoreService, times(2)).recalculateLocked(PROFILE_ID);
    }

    @Test void inProgressCancellationAlwaysRequestsAgreementWithoutDirectCancelAttempt() {
        BizOrder started = order(OrderStatus.IN_PROGRESS, LocalDateTime.now().minusHours(1));
        when(orderMapper.selectById(ORDER)).thenReturn(started);
        when(orderMapper.requestCancelConditionally(anyLong(), anyInt(), anyString(), any())).thenReturn(1);
        assertThat(service.cancelOrder(ORDER, INTERPRETER, "reason")).isEqualTo("cancelRequested");
        verify(orderMapper, never()).cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt());
        verify(orderMapper).requestCancelConditionally(ORDER, OrderStatus.IN_PROGRESS, "interpreter", "reason");
        verify(scoreService, never()).recalculateLocked(anyLong());
    }

    @Test void receivedOrdersRequireApprovedOrPausedInterpreterProfile() {
        when(orderMapper.selectByInterpreterId(anyLong(), anyInt(), anyInt())).thenReturn(java.util.List.of());
        when(orderMapper.countByInterpreterId(anyLong())).thenReturn(0L);
        // 无译员档案（普通游客/管理员）拒绝访问接单列表
        assertThatThrownBy(() -> service.listReceivedOrders(INTERPRETER, null, 1, 10))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.FORBIDDEN);
        verify(orderMapper, never()).selectByInterpreterId(anyLong(), anyInt(), anyInt());

        InterpreterProfile profile = new InterpreterProfile();
        profile.setUserId(INTERPRETER);
        when(profileMapper.selectByUserId(INTERPRETER)).thenReturn(profile);
        for (int blocked : new int[]{InterpreterStatus.PENDING, InterpreterStatus.REJECTED}) {
            profile.setStatus(blocked);
            assertThatThrownBy(() -> service.listReceivedOrders(INTERPRETER, null, 1, 10))
                    .isInstanceOf(BizException.class);
        }
        // 已通过审核与暂停接单（仍可查看历史订单）允许访问
        profile.setStatus(InterpreterStatus.APPROVED);
        assertThat(service.listReceivedOrders(INTERPRETER, null, 1, 10).getTotal()).isZero();
        profile.setStatus(InterpreterStatus.PAUSED);
        assertThat(service.listReceivedOrders(INTERPRETER, null, 1, 10).getTotal()).isZero();
        verify(orderMapper, times(2)).selectByInterpreterId(eq(INTERPRETER), eq(0), eq(10));
    }

    @Test void completingOrderAllowsTouristButNotStrangerOrPendingCancel() {
        BizOrder accepted = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusHours(1));
        when(orderMapper.selectById(ORDER)).thenReturn(accepted);
        when(orderMapper.completeOrderConditionally(ORDER, OrderStatus.COMPLETED)).thenReturn(1);
        service.completeOrder(ORDER, TOURIST);
        verify(profileMapper).incrementTotalOrders(INTERPRETER, 1);
        assertThatThrownBy(() -> service.completeOrder(ORDER, 999L)).isInstanceOf(BizException.class);
        accepted.setStatus(OrderStatus.CANCEL_PENDING);
        assertThatThrownBy(() -> service.completeOrder(ORDER, TOURIST)).isInstanceOf(BizException.class);
        verify(profileMapper, times(1)).incrementTotalOrders(INTERPRETER, 1);
    }

    @Test void completionIncrementsTotalOrdersOnlyWhenConditionalUpdateSucceeds() {
        BizOrder accepted = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusHours(1));
        when(orderMapper.selectById(ORDER)).thenReturn(accepted);
        when(orderMapper.completeOrderConditionally(ORDER, OrderStatus.COMPLETED)).thenReturn(0);
        assertThatThrownBy(() -> service.completeOrder(ORDER, TOURIST)).isInstanceOf(BizException.class);
        verify(profileMapper, never()).incrementTotalOrders(anyLong(), anyInt());

        when(orderMapper.completeOrderConditionally(ORDER, OrderStatus.COMPLETED)).thenReturn(1);
        service.completeOrder(ORDER, TOURIST);
        verify(profileMapper, times(1)).incrementTotalOrders(INTERPRETER, 1);
    }

    @Test void approvedCancelOfCompletedOrderDecrementsTotalOrders() {
        BizOrder pending = order(OrderStatus.CANCEL_PENDING, LocalDateTime.now().minusDays(2));
        pending.setPrevStatus(OrderStatus.COMPLETED);
        pending.setCancelRequestBy("user");
        when(orderMapper.selectById(ORDER)).thenReturn(pending);
        when(orderMapper.respondCancelRequestConditionally(anyLong(), anyString(), anyBoolean())).thenReturn(1);

        // 拒绝：订单恢复已完成，不扣减
        service.respondCancelRequest(ORDER, INTERPRETER, false);
        verify(profileMapper, never()).incrementTotalOrders(anyLong(), anyInt());

        // 同意且原状态为已完成：订单变为已取消，扣减 1
        service.respondCancelRequest(ORDER, INTERPRETER, true);
        org.mockito.InOrder inOrder = inOrder(orderMapper, profileMapper, scoreService);
        inOrder.verify(orderMapper).respondCancelRequestConditionally(ORDER, "user", true);
        inOrder.verify(profileMapper).incrementTotalOrders(INTERPRETER, -1);
        inOrder.verify(scoreService).recalculateLocked(PROFILE_ID);
        verify(profileMapper, times(1)).incrementTotalOrders(anyLong(), anyInt());

        // 原状态为待服务/服务中的协商同意不影响已完成订单数
        pending.setPrevStatus(OrderStatus.WAITING_SERVICE);
        service.respondCancelRequest(ORDER, INTERPRETER, true);
        verify(profileMapper, times(1)).incrementTotalOrders(anyLong(), anyInt());
    }

    @Test void completedOrderCancelRequestRejectedWithoutChangingTotalOrders() {
        BizOrder completed = order(OrderStatus.COMPLETED, LocalDateTime.now().minusDays(2));
        when(orderMapper.selectById(ORDER)).thenReturn(completed);
        when(orderMapper.requestCancelConditionally(anyLong(), anyInt(), anyString(), any())).thenReturn(1);
        assertThatThrownBy(() -> service.cancelOrder(ORDER, TOURIST, "reason"))
                .isInstanceOf(BizException.class)
                .extracting(e -> ((BizException) e).getResultCode())
                .isEqualTo(ResultCode.ORDER_STATUS_INVALID);
        verify(profileMapper, never()).incrementTotalOrders(anyLong(), anyInt());
        verify(orderMapper, never()).requestCancelConditionally(anyLong(), anyInt(), anyString(), any());
    }

    @Test void scheduledTransitionsHaveSeparateStatusPredicates() {
        when(orderMapper.autoCancelStalePendingOrders(24)).thenReturn(2);
        when(orderMapper.autoStartDueOrders()).thenReturn(3);
        BizOrder auto1 = order(OrderStatus.IN_PROGRESS, LocalDateTime.now().minusDays(1)); auto1.setId(7001L);
        BizOrder auto2 = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusDays(1)); auto2.setId(7002L);
        auto2.setInterpreterId(201L);
        when(orderMapper.selectAutoCompletableOrders()).thenReturn(java.util.List.of(auto1, auto2));
        when(orderMapper.completeOrderConditionally(7001L, OrderStatus.COMPLETED)).thenReturn(1);
        when(orderMapper.completeOrderConditionally(7002L, OrderStatus.COMPLETED)).thenReturn(0);
        service.autoCancelStalePendingOrders(24);
        service.autoStartOrders();
        assertThat(service.autoCompleteOrders()).isEqualTo(1);
        verify(orderMapper).autoCancelStalePendingOrders(24);
        verify(orderMapper).autoStartDueOrders();
        verify(orderMapper).selectAutoCompletableOrders();
        // 仅对条件完成成功的订单累加译员已完成订单数
        verify(profileMapper, times(1)).incrementTotalOrders(INTERPRETER, 1);
        verify(profileMapper, never()).incrementTotalOrders(201L, 1);
    }
}
