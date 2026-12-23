package com.qinhu.oasis.common.validation;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.qinhu.oasis.common.exception.GlobalExceptionHandler;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.security.LoginUser;
import com.qinhu.oasis.sys.dto.UpdateUserReq;
import com.qinhu.oasis.tourism.controller.ParkingController;
import com.qinhu.oasis.tourism.dto.BookSpotReq;
import com.qinhu.oasis.tourism.service.ParkingService;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@DisplayName("L9 请求参数校验生效性测试")
class RequestValidationTest {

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

    @AfterEach
    void tearDown() {
        LoginUser.clear();
    }

    private I18nUtil realI18n() {
        ResourceBundleMessageSource messageSource = new ResourceBundleMessageSource();
        messageSource.setBasename("i18n/messages");
        messageSource.setDefaultEncoding("UTF-8");
        return new I18nUtil(messageSource);
    }

    @Test
    @DisplayName("空车牌被 Bean Validation 拦截，且 ParkingController 的 @Valid 实际生效返回 PARAM_ERROR")
    void blankPlateRejectedAtController() throws Exception {
        BookSpotReq req = new BookSpotReq();
        req.setVehicleNo("   ");
        Set<ConstraintViolation<BookSpotReq>> violations = validator.validate(req);
        assertThat(violations).extracting(v -> v.getPropertyPath().toString()).contains("vehicleNo");

        ParkingService parkingService = mock(ParkingService.class);
        ParkingController controller = new ParkingController(parkingService, realI18n());
        MockMvc mockMvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler(realI18n()))
                .setMessageConverters(new org.springframework.http.converter.json.MappingJackson2HttpMessageConverter(new ObjectMapper()))
                .build();
        LoginUser.set(100L, 0);

        mockMvc.perform(post("/parking/spots/1/book")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"vehicleNo\":\"   \"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(400));
        verifyNoInteractions(parkingService);
    }

    @Test
    @DisplayName("UpdateUserReq 校验昵称必填与长度、邮箱格式")
    void updateUserReqValidation() {
        UpdateUserReq blank = new UpdateUserReq();
        assertThat(validator.validate(blank)).extracting(v -> v.getPropertyPath().toString()).contains("nickname");

        UpdateUserReq badEmail = new UpdateUserReq();
        badEmail.setNickname("正常昵称");
        badEmail.setEmail("not-an-email");
        assertThat(validator.validate(badEmail)).extracting(v -> v.getPropertyPath().toString()).contains("email");

        UpdateUserReq valid = new UpdateUserReq();
        valid.setNickname("正常昵称");
        valid.setEmail("user@example.com");
        assertThat(validator.validate(valid)).isEmpty();
    }
}