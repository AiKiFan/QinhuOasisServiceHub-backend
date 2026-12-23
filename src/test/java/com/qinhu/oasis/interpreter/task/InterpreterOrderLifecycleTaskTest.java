package com.qinhu.oasis.interpreter.task;

import com.qinhu.oasis.interpreter.service.InterpreterService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@DisplayName("译员订单生命周期定时任务单步容错")
class InterpreterOrderLifecycleTaskTest {

    @Mock
    private InterpreterService interpreterService;

    private InterpreterOrderLifecycleTask task;

    @BeforeEach
    void setUp() {
        task = new InterpreterOrderLifecycleTask(interpreterService);
        ReflectionTestUtils.setField(task, "pendingTimeoutHours", 24);
    }

    @Test
    @DisplayName("第一步自动取消异常时，不影响自动开始与自动完成")
    void shouldContinueWhenAutoCancelFails() {
        when(interpreterService.autoCancelStalePendingOrders(24))
                .thenThrow(new RuntimeException("cancel failed"));
        when(interpreterService.autoStartOrders()).thenReturn(2);
        when(interpreterService.autoCompleteOrders()).thenReturn(1);

        assertThatCode(task::advanceOrders).doesNotThrowAnyException();

        verify(interpreterService).autoCancelStalePendingOrders(24);
        verify(interpreterService).autoStartOrders();
        verify(interpreterService).autoCompleteOrders();
    }

    @Test
    @DisplayName("第二步自动开始异常时，仍执行自动完成")
    void shouldContinueWhenAutoStartFails() {
        when(interpreterService.autoCancelStalePendingOrders(24)).thenReturn(1);
        when(interpreterService.autoStartOrders()).thenThrow(new RuntimeException("start failed"));
        when(interpreterService.autoCompleteOrders()).thenReturn(3);

        assertThatCode(task::advanceOrders).doesNotThrowAnyException();

        verify(interpreterService).autoCancelStalePendingOrders(24);
        verify(interpreterService).autoStartOrders();
        verify(interpreterService).autoCompleteOrders();
    }
}