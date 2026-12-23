package com.qinhu.oasis.interpreter.task;

import com.qinhu.oasis.interpreter.service.InterpreterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

/** 译员订单按数据库时钟自动流转。SQL 仅更新译员订单且带状态前置条件。 */
@Slf4j
@Component
@Profile("!test")
@RequiredArgsConstructor
public class InterpreterOrderLifecycleTask {
    private final InterpreterService interpreterService;

    @Value("${app.order.pending-timeout-hours:24}")
    private int pendingTimeoutHours;

    @Scheduled(cron = "${app.order.lifecycle-cron:0 */1 * * * *}")
    public void advanceOrders() {
        if (pendingTimeoutHours <= 0) {
            log.error("Invalid app.order.pending-timeout-hours: must be positive");
            return;
        }
        int cancelled = 0;
        try {
            cancelled = interpreterService.autoCancelStalePendingOrders(pendingTimeoutHours);
        } catch (Exception e) {
            log.error("[OrderLifecycle] autoCancelStalePendingOrders failed", e);
        }
        int started = 0;
        try {
            started = interpreterService.autoStartOrders();
        } catch (Exception e) {
            log.error("[OrderLifecycle] autoStartOrders failed", e);
        }
        int completed = 0;
        try {
            completed = interpreterService.autoCompleteOrders();
        } catch (Exception e) {
            log.error("[OrderLifecycle] autoCompleteOrders failed", e);
        }
        if (cancelled + started + completed > 0) {
            log.info("Interpreter order lifecycle: cancelled={}, started={}, completed={}",
                    cancelled, started, completed);
        }
    }
}
