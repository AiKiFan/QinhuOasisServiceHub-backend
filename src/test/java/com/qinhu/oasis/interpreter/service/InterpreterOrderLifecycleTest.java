package com.qinhu.oasis.interpreter.service;

import com.qinhu.oasis.common.constant.OrderStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.mapper.InterpreterOrderMapper;
import com.qinhu.oasis.interpreter.mapper.InterpreterProfileMapper;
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

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InterpreterOrderLifecycleTest {
    private static final long ORDER = 9001L, TOURIST = 100L, INTERPRETER = 200L;
    @Mock InterpreterOrderMapper orderMapper;
    @Mock InterpreterProfileMapper profileMapper;
    @Mock SysUserMapper userMapper;
    @Mock I18nUtil i18n;
    @InjectMocks InterpreterServiceImpl service;

    @BeforeEach void setup() { when(i18n.msg(any(ResultCode.class))).thenReturn("error"); }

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

    @Test void directCancellationOnlyWithinSixHoursWhenAccepted() {
        BizOrder recent = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusHours(1));
        when(orderMapper.selectById(ORDER)).thenReturn(recent);
        when(orderMapper.cancelOrderConditionally(anyLong(), anyInt(), anyString(), anyString(), anyInt())).thenReturn(1);
        service.cancelOrder(ORDER, TOURIST, "reason");
        verify(orderMapper).cancelOrderConditionally(ORDER, OrderStatus.CANCELLED, "user", "reason", OrderStatus.ACCEPTED);
        verify(orderMapper, never()).requestCancelConditionally(anyLong(), anyInt(), anyString(), any());
    }

    @Test void lateCancellationRequiresAgreementAndOnlyCounterpartyCanRespond() {
        BizOrder old = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusHours(7));
        when(orderMapper.selectById(ORDER)).thenReturn(old);
        when(orderMapper.requestCancelConditionally(anyLong(), anyInt(), anyString(), any())).thenReturn(1);
        service.cancelOrder(ORDER, TOURIST, "reason");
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
    }

    @Test void completingOrderAllowsTouristButNotStrangerOrPendingCancel() {
        BizOrder accepted = order(OrderStatus.ACCEPTED, LocalDateTime.now().minusHours(1));
        when(orderMapper.selectById(ORDER)).thenReturn(accepted);
        when(orderMapper.completeOrderConditionally(ORDER, OrderStatus.COMPLETED)).thenReturn(1);
        service.completeOrder(ORDER, TOURIST);
        assertThatThrownBy(() -> service.completeOrder(ORDER, 999L)).isInstanceOf(BizException.class);
        accepted.setStatus(OrderStatus.CANCEL_PENDING);
        assertThatThrownBy(() -> service.completeOrder(ORDER, TOURIST)).isInstanceOf(BizException.class);
    }

    @Test void scheduledTransitionsHaveSeparateStatusPredicates() {
        when(orderMapper.autoCancelStalePendingOrders(24)).thenReturn(2);
        when(orderMapper.autoStartDueOrders()).thenReturn(3);
        when(orderMapper.autoCompleteExpiredOrders()).thenReturn(1);
        service.autoCancelStalePendingOrders(24);
        service.autoStartOrders();
        service.autoCompleteOrders();
        verify(orderMapper).autoCancelStalePendingOrders(24);
        verify(orderMapper).autoStartDueOrders();
        verify(orderMapper).autoCompleteExpiredOrders();
    }
}
