package com.qinhu.oasis.common.result;

import lombok.Getter;

/**
 * 业务响应码枚举，messageKey 对应 i18n/messages*.properties 中的消息键
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Getter
public enum ResultCode {

 // 通用
 SUCCESS(200, "common.success"),
 PARAM_ERROR(400, "common.param.error"),
 UNAUTHORIZED(401, "common.unauthorized"),
 FORBIDDEN(403, "common.forbidden"),
 NOT_FOUND(404, "common.not.found"),
 SERVER_ERROR(500, "common.server.error"),

 // 用户域
 USER_NOT_EXIST(1001, "user.not.exist"),
 USER_DISABLED(1002, "user.disabled"),
 USERNAME_DUPLICATE(1003, "user.username.duplicate"),
 PASSWORD_WRONG(1004, "user.password.wrong"),
 TOKEN_INVALID(1005, "user.token.invalid"),
 TOKEN_EXPIRED(1006, "user.token.expired"),
 PASSWORD_SAME_AS_OLD(1007, "user.password.same.as.old"),
 PHONE_DUPLICATE(1008, "user.phone.duplicate"),
 EMAIL_DUPLICATE(1009, "user.email.duplicate"),
 EMAIL_NOT_BOUND(1010, "user.email.not.bound"),
 USER_ADMIN_PROTECTED(1011, "user.admin.protected"),
 USER_HAS_ACTIVE_ORDERS(1012, "user.has.active.orders"),
 USER_ROLE_INVALID(1013, "user.role.invalid"),

 // 验证码
 VERIFY_CODE_INVALID(1101, "verify.code.invalid"),
 VERIFY_CODE_TOO_FREQUENT(1102, "verify.code.too.frequent"),

 // 译员域
 INTERPRETER_NOT_APPROVED(2001, "interpreter.not.approved"),
 INTERPRETER_PROFILE_EXISTS(2002, "interpreter.profile.exists"),
 BOOKING_TIME_INVALID(2003, "interpreter.booking.time.invalid"),
 SELF_BOOKING_NOT_ALLOWED(2004, "interpreter.self.booking"),
 SELF_REVIEW_NOT_ALLOWED(2005, "interpreter.self.review"),

 // 订单域
 ORDER_NOT_EXIST(3001, "order.not.exist"),
 ORDER_STATUS_INVALID(3002, "order.status.invalid"),
 ORDER_ALREADY_COMMENTED(3003, "order.already.commented"),
 REVIEW_ORDER_NOT_COMPLETED(3004, "review.order.not.completed"),
 REVIEW_EDIT_EXPIRED(3005, "review.edit.expired"),
 REVIEW_ORDER_REQUIRED(3006, "review.order.required"),
 REVIEW_USE_PROFILE(3007, "review.use.profile"),
 REVIEW_INTERPRETER_REPLY_ONLY(3008, "review.interpreter.reply.only"),
 REVIEW_REPLY_LIMITED(3009, "review.reply.limited"),
    REVIEW_ORDER_NOT_PAID(3010, "review.order.not.paid"),

 // 车位域
 PARKING_STOCK_EMPTY(4001, "parking.stock.empty"),
 PARKING_TIME_CONFLICT(4002, "parking.time.conflict"),
 PARKING_VEHICLE_DUPLICATE(4003, "parking.vehicle.duplicate"),
 PARKING_RATE_NOT_CONFIGURED(4004, "parking.rate.not.configured"),

 // 收藏域
 FAVORITE_TYPE_INVALID(7001, "favorite.type.invalid"),
 FAVORITE_ALREADY_EXISTS(7002, "favorite.already.exists"),

 // 内容域
 POST_NOT_EXIST(5001, "post.not.exist"),
 ALREADY_LIKED(5002, "like.already"),
 POST_STATUS_INVALID(5003, "post.status.invalid"),

 // 文件域
 FILE_UPLOAD_FAIL(6001, "file.upload.fail"),
 FILE_TYPE_NOT_ALLOWED(6002, "file.type.not.allowed"),
 FILE_TOO_LARGE(6003, "file.too.large"),

 // 幂等与并发提交
 DUPLICATE_SUBMIT(8001, "common.duplicate.submit"),
 IDEMPOTENT_KEY_INVALID(8002, "common.idempotent.key.invalid"),
 ORDER_DUPLICATE_BOOKING(8003, "order.duplicate.booking"),

 // 线下转账收款
 PAYMENT_ALREADY_CONFIRMED(9001, "payment.already.confirmed"),

 // 投诉建议
 FEEDBACK_STATUS_INVALID(9101, "feedback.status.invalid");

 private final int code;
 /** i18n 消息 key，由 I18nUtil 解析为对应语言文本 */
 private final String messageKey;

 ResultCode(int code, String messageKey) {
 this.code = code;
 this.messageKey = messageKey;
 }
}