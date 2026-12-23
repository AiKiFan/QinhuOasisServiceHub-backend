package com.qinhu.oasis.sys.controller;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.Result;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.security.LoginUser;
import com.qinhu.oasis.sys.dto.FavoriteReq;
import com.qinhu.oasis.sys.service.FavoriteService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/favorites")
@RequiredArgsConstructor
public class FavoriteController {

    private final FavoriteService favoriteService;
    private final I18nUtil i18nUtil;

    @PostMapping
    public Result<Void> addFavorite(@Valid @RequestBody FavoriteReq req) {
        Long userId = requireUserId();
        favoriteService.addFavorite(userId, req);
        return Result.ok();
    }

    @DeleteMapping("/{targetType}/{targetId}")
    public Result<Void> removeFavorite(@PathVariable String targetType, @PathVariable Long targetId) {
        Long userId = requireUserId();
        favoriteService.removeFavorite(userId, targetType, targetId);
        return Result.ok();
    }

    @GetMapping("/check/{targetType}/{targetId}")
    public Result<Boolean> checkFavorite(@PathVariable String targetType, @PathVariable Long targetId) {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            return Result.ok(false);
        }
        boolean isFavorited = favoriteService.isFavorited(userId, targetType, targetId);
        return Result.ok(isFavorited);
    }

    @GetMapping("/{targetType}")
    public Result<Map<String, Object>> getFavoritesByType(@PathVariable String targetType,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "10") int size) {
        Long userId = requireUserId();
        Map<String, Object> result = favoriteService.getUserFavorites(userId, targetType, page, size);
        return Result.ok(result);
    }

    /**
     * 兼容保留的全量收藏接口，按类型返回全部收藏；前端收藏列表已改为按类型分页查询。
     */
    @GetMapping
    public Result<Map<String, Object>> getAllFavorites() {
        Long userId = requireUserId();
        Map<String, Object> result = favoriteService.getAllFavorites(userId);
        return Result.ok(result);
    }

    private Long requireUserId() {
        Long userId = LoginUser.getUserId();
        if (userId == null) {
            throw new BizException(ResultCode.UNAUTHORIZED, i18nUtil.msg(ResultCode.UNAUTHORIZED));
        }
        return userId;
    }
}