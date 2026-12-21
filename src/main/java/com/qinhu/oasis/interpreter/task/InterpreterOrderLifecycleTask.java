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
        int cancelled = interpreterService.autoCancelStalePendingOrders(pendingTimeoutHours);
        int started = interpreterService.autoStartOrders();
        int completed = interpreterService.autoCompleteOrders();
        if (cancelled + started + completed > 0) {
            log.info("Interpreter order lifecycle: cancelled={}, started={}, completed={}",
                    cancelled, started, completed);
        }
    }
}
