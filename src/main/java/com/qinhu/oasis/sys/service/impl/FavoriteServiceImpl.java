package com.qinhu.oasis.sys.service.impl;

import com.qinhu.oasis.common.constant.FavoriteTargetType;
import com.qinhu.oasis.common.constant.PostStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.dto.InterpreterVO;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import com.qinhu.oasis.restaurant.dto.RestaurantListVO;
import com.qinhu.oasis.restaurant.service.RestaurantService;
import com.qinhu.oasis.sys.dto.FavoriteReq;
import com.qinhu.oasis.sys.entity.UserFavorite;
import com.qinhu.oasis.sys.mapper.UserFavoriteMapper;
import com.qinhu.oasis.sys.service.FavoriteService;
import com.qinhu.oasis.tourism.dto.ScenicSpotListVO;
import com.qinhu.oasis.tourism.service.ScenicSpotService;
import com.qinhu.oasis.ugc.dto.PostListVO;
import com.qinhu.oasis.ugc.entity.UgcPost;
import com.qinhu.oasis.ugc.mapper.UgcPostMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 用户收藏服务实现类
 *
 * @author AiKiFan
 * @date 2026-05-06
 */
@Service
@RequiredArgsConstructor
public class FavoriteServiceImpl implements FavoriteService {

    /** 分页单页最大条数，防止超大 size 造成数据库压力 */
    private static final int MAX_PAGE_SIZE = 100;

    private final UserFavoriteMapper userFavoriteMapper;
    private final RestaurantService restaurantService;
    private final InterpreterService interpreterService;
    private final ScenicSpotService scenicSpotService;
    private final UgcPostMapper ugcPostMapper;
    private final I18nUtil i18nUtil;

    @Override
    public void addFavorite(Long userId, FavoriteReq req) {
        if (req == null || req.getTargetId() == null) {
            throw new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
        }
        requireSupportedType(req.getTargetType());
        requireTargetExists(req.getTargetType(), req.getTargetId());
        // 已收藏（deleted=0）→抛异常
        if (userFavoriteMapper.selectByUserAndTarget(userId, req.getTargetType(), req.getTargetId()) != null) {
            throw new BizException(ResultCode.FAVORITE_ALREADY_EXISTS,
                    i18nUtil.msg(ResultCode.FAVORITE_ALREADY_EXISTS));
        }
        // 有软删除记录（deleted=1）→恢复收藏
        int affected = userFavoriteMapper.restore(userId, req.getTargetType(), req.getTargetId());
        if (affected > 0) {
            return;
        }
        // 无记录→新增
        UserFavorite favorite = new UserFavorite();
        favorite.setUserId(userId);
        favorite.setTargetType(req.getTargetType());
        favorite.setTargetId(req.getTargetId());
        favorite.setFolderId(null);
        userFavoriteMapper.insert(favorite);
    }

    @Override
    public void removeFavorite(Long userId, String targetType, Long targetId) {
        requireSupportedType(targetType);
        userFavoriteMapper.deleteByUserAndTarget(userId, targetType, targetId);
    }

    @Override
    public boolean isFavorited(Long userId, String targetType, Long targetId) {
        requireSupportedType(targetType);
        return userFavoriteMapper.selectByUserAndTarget(userId, targetType, targetId) != null;
    }

    @Override
    public Map<String, Object> getUserFavorites(Long userId, String targetType, int page, int size) {
        requireSupportedType(targetType);

        List<Long> allTargetIds = userFavoriteMapper.selectTargetIdsByUserAndType(userId, targetType);

        // 分页兜底：page 从 1 开始，size 限制在 1..100，防止超大 size 拖垮数据库
        int safePage = Math.max(page, 1);
        int safeSize = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);

        // total 为全量收藏数，list 仅取当前页的 targetId 对应的实体
        int from = Math.min((safePage - 1) * safeSize, allTargetIds.size());
        int to = Math.min(from + safeSize, allTargetIds.size());
        List<Long> pageTargetIds = allTargetIds.subList(from, to);

        Map<String, Object> result = new HashMap<>();
        result.put("total", allTargetIds.size());
        result.put("page", safePage);
        result.put("size", safeSize);

        List<Object> items = new ArrayList<>();
        if (!pageTargetIds.isEmpty()) {
            switch (targetType) {
                case FavoriteTargetType.RESTAURANT:
                    List<RestaurantListVO> restaurants = restaurantService.getRestaurantsByIds(pageTargetIds);
                    items.addAll(restaurants);
                    break;
                case FavoriteTargetType.INTERPRETER:
                    List<InterpreterVO> interpreters = interpreterService.getInterpretersByIds(pageTargetIds);
                    items.addAll(interpreters);
                    break;
                case FavoriteTargetType.SCENIC:
                    List<ScenicSpotListVO> spots = scenicSpotService.getScenicSpotsByIds(pageTargetIds);
                    items.addAll(spots);
                    break;
                case FavoriteTargetType.TRAVEL_GUIDE:
                    List<PostListVO> guides = ugcPostMapper.selectByIds(pageTargetIds);
                    items.addAll(guides);
                    break;
                default:
                    // requireSupportedType 已拦截，此处不可达
                    break;
            }
        }
        result.put("list", items);

        return result;
    }

    /**
     * 校验收藏目标类型是否为受支持的白名单值
     * <p>此前实现直接用裸字符串 switch，非法类型会被静默忽略并返回空列表，
     * 问题难以定位；此处统一前置拦截。</p>
     *
     * @param targetType 待校验的收藏类型
     * @throws BizException 类型不合法时抛出
     */
    private void requireSupportedType(String targetType) {
        if (!FavoriteTargetType.isSupported(targetType)) {
            throw new BizException(ResultCode.FAVORITE_TYPE_INVALID,
                    i18nUtil.msg(ResultCode.FAVORITE_TYPE_INVALID));
        }
    }

    /**
     * 校验收藏目标存在且处于公开可见状态，避免收藏已删除、未通过审核或私密内容。
     */
    private void requireTargetExists(String targetType, Long targetId) {
        switch (targetType) {
            case FavoriteTargetType.RESTAURANT:
                if (restaurantService.getById(targetId) == null) {
                    throw notFound();
                }
                break;
            case FavoriteTargetType.INTERPRETER:
                if (interpreterService.getInterpreterDetail(targetId) == null) {
                    throw notFound();
                }
                break;
            case FavoriteTargetType.SCENIC:
                if (scenicSpotService.getScenicSpotDetail(targetId) == null) {
                    throw notFound();
                }
                break;
            case FavoriteTargetType.TRAVEL_GUIDE:
                UgcPost post = ugcPostMapper.selectEntityById(targetId);
                if (post == null
                        || post.getStatus() == null
                        || post.getStatus() != PostStatus.PUBLISHED
                        || post.getIsPrivate() == null
                        || post.getIsPrivate() != 0) {
                    throw notFound();
                }
                break;
            default:
                throw new BizException(ResultCode.FAVORITE_TYPE_INVALID,
                        i18nUtil.msg(ResultCode.FAVORITE_TYPE_INVALID));
        }
    }

    private BizException notFound() {
        return new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
    }

    @Override
    public Map<String, Object> getAllFavorites(Long userId) {
        Map<String, Object> result = new HashMap<>();

        // 餐厅收藏
        List<Long> restaurantIds = userFavoriteMapper.selectTargetIdsByUserAndType(userId, FavoriteTargetType.RESTAURANT);
        List<RestaurantListVO> restaurants = restaurantIds.isEmpty() ? List.of() : restaurantService.getRestaurantsByIds(restaurantIds);
        result.put("restaurants", restaurants);

        // 译员收藏
        List<Long> interpreterIds = userFavoriteMapper.selectTargetIdsByUserAndType(userId, FavoriteTargetType.INTERPRETER);
        List<InterpreterVO> interpreters = interpreterIds.isEmpty() ? List.of() : interpreterService.getInterpretersByIds(interpreterIds);
        result.put("interpreters", interpreters);

        // 景点收藏
        List<Long> scenicIds = userFavoriteMapper.selectTargetIdsByUserAndType(userId, FavoriteTargetType.SCENIC);
        List<ScenicSpotListVO> spots = scenicIds.isEmpty() ? List.of() : scenicSpotService.getScenicSpotsByIds(scenicIds);
        result.put("scenicSpots", spots);

        // 攻略收藏
        List<Long> guideIds = userFavoriteMapper.selectTargetIdsByUserAndType(userId, FavoriteTargetType.TRAVEL_GUIDE);
        List<PostListVO> guides = guideIds.isEmpty() ? List.of() : ugcPostMapper.selectByIds(guideIds);
        result.put("travelGuides", guides);

        return result;
    }
}
