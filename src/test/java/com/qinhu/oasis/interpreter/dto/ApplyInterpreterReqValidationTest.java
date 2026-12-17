package com.qinhu.oasis.interpreter.dto;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.Set;
import java.util.stream.Collectors;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 译员申请参数校验测试
 *
 * <p>联系方式是线下转账方案的前提，因此申请时必须填写。
 * 这里直接跑 Bean Validation，不经过 Spring 上下文。</p>
 *
 * @author AiKiFan
 */
@DisplayName("译员申请参数校验")
class ApplyInterpreterReqValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void init() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void close() {
        if (factory != null) {
            factory.close();
        }
    }

    /** 构造一份除联系方式外都合法的请求 */
    private ApplyInterpreterReq validReq() {
        ApplyInterpreterReq req = new ApplyInterpreterReq();
        req.setRealName("张三");
        req.setStudentId("2021001");
        req.setSchool("测试大学");
        req.setEnglishLevel(1);
        req.setServiceTypes(1);
        req.setHourlyRate(new BigDecimal("50.00"));
        req.setContactPhone("13800138000");
        return req;
    }

    private Set<String> violatedProps(ApplyInterpreterReq req) {
        return validator.validate(req).stream()
                .map(v -> v.getPropertyPath().toString())
                .collect(Collectors.toSet());
    }

    @Test
    @DisplayName("联系方式缺失时校验失败")
    void contactPhoneIsRequired() {
        ApplyInterpreterReq req = validReq();
        req.setContactPhone(null);

        assertThat(violatedProps(req)).contains("contactPhone");
    }

    @Test
    @DisplayName("联系方式为空字符串时校验失败")
    void blankContactPhoneRejected() {
        ApplyInterpreterReq req = validReq();
        req.setContactPhone("   ");

        assertThat(violatedProps(req)).contains("contactPhone");
    }

    @Test
    @DisplayName("联系方式超长时校验失败")
    void overlongContactPhoneRejected() {
        ApplyInterpreterReq req = validReq();
        req.setContactPhone("1".repeat(21));

        assertThat(violatedProps(req)).contains("contactPhone");
    }

    @Test
    @DisplayName("微信号超长时校验失败")
    void overlongWechatRejected() {
        ApplyInterpreterReq req = validReq();
        req.setContactWechat("w".repeat(51));

        assertThat(violatedProps(req)).contains("contactWechat");
    }

    @Test
    @DisplayName("完整合法请求无校验错误")
    void validRequestPasses() {
        ApplyInterpreterReq req = validReq();
        req.setContactWechat("wx_test_001");

        assertThat(validator.validate(req)).isEmpty();
    }

    @Test
    @DisplayName("微信号为选填，不填也能通过")
    void wechatIsOptional() {
        ApplyInterpreterReq req = validReq();
        req.setContactWechat(null);

        assertThat(violatedProps(req)).doesNotContain("contactWechat");
    }
}