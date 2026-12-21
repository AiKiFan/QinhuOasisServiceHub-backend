package com.qinhu.oasis.interpreter.dto;

import jakarta.validation.constraints.NotNull;
import lombok.Data;

/** 对方处理译员订单取消申请。 */
@Data
public class RespondCancelRequestReq {
    @NotNull(message = "{validation.approve.notNull}")
    private Boolean approve;
}
