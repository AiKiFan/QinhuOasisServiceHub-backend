package com.qinhu.oasis.sys.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import lombok.Data;

/**
 * 收藏操作请求DTO
 *
 * @author AiKiFan
 * @date 2026-05-06
 */
@Data
public class FavoriteReq {

    /** 收藏对象类型：restaurant/interpreter/scenic/travel_guide */
    @NotBlank
    private String targetType;
    /** 收藏对象ID */
    @NotNull
    private Long targetId;
}