package com.qinhu.oasis.restaurant.service.impl;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.i18n.LocaleContextHolder;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.common.util.PageUtils;
import com.qinhu.oasis.restaurant.dto.RankListVO;
import com.qinhu.oasis.restaurant.dto.RestaurantDetailVO;
import com.qinhu.oasis.restaurant.dto.RestaurantListVO;
import com.qinhu.oasis.restaurant.entity.Restaurant;
import com.qinhu.oasis.restaurant.mapper.RestaurantMapper;
import com.qinhu.oasis.restaurant.service.RestaurantService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.DefaultTypedTuple;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.ZSetOperations;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * 餐厅业务服务实现，排行榜由 Redis ZSet（key: restaurant:rank）驱动
 *
 * @author AiKiFan
 * @date 2026-04-28
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RestaurantServiceImpl implements RestaurantService {

    private static final String RANK_KEY = "restaurant:rank";

    /** 分类中英文关键词到数据库中文分类的映射 */
    private static final Map<String, String> CATEGORY_ALIASES = Map.ofEntries(
            Map.entry("chinese food", "中餐"), Map.entry("chinese", "中餐"), Map.entry("chinese cuisine", "中餐"),
            Map.entry("western food", "西餐"), Map.entry("western", "西餐"), Map.entry("western cuisine", "西餐"),
            Map.entry("coffee", "咖啡"), Map.entry("cafe", "咖啡"),
            Map.entry("dessert", "甜品"), Map.entry("desserts", "甜品"), Map.entry("sweets", "甜品"),
            Map.entry("hotpot", "火锅"), Map.entry("hot pot", "火锅"),
            Map.entry("bbq", "烧烤"), Map.entry("barbecue", "烧烤"),
            Map.entry("noodles", "面馆"), Map.entry("noodle", "面馆"),
            Map.entry("seafood", "海鲜"), Map.entry("vegetarian", "素食"),
            Map.entry("fast food", "快餐"),
            Map.entry("japanese", "日料"), Map.entry("japanese food", "日料"),
            Map.entry("korean", "韩餐"), Map.entry("korean food", "韩餐"),
            Map.entry("buffet", "自助餐"),
            Map.entry("snack", "小吃"), Map.entry("snacks", "小吃")
    );

    private final RestaurantMapper restaurantMapper;
    private final StringRedisTemplate stringRedisTemplate;
    private final I18nUtil i18nUtil;

    @Override
    public PageResult<RestaurantListVO> listRestaurants(String category, String keyword, int page, int size) {
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        String kw = (keyword != null && !keyword.isBlank()) ? keyword.trim() : null;
        String categoryKeyword = resolveCategoryKeyword(kw);
        List<Restaurant> list = restaurantMapper.selectPage(category, kw, categoryKeyword, offset, safeSize);
        long total = restaurantMapper.countByCategory(category, kw, categoryKeyword);
        return PageResult.of(total, list.stream().map(this::toListVO).collect(Collectors.toList()));
    }

    /** 将中英文分类关键词统一映射到数据库存储的中文分类，未命中时返回原关键词 */
    private String resolveCategoryKeyword(String keyword) {
        if (keyword == null) {
            return null;
        }
        return CATEGORY_ALIASES.getOrDefault(keyword.toLowerCase(Locale.ROOT), keyword);
    }

    @Override
    public List<RankListVO> getTopRank(int top) {
        Set<ZSetOperations.TypedTuple<String>> tuples =
                stringRedisTemplate.opsForZSet().reverseRangeWithScores(RANK_KEY, 0, top - 1);

        // Redis 为空时降级查 DB
        if (tuples == null || tuples.isEmpty()) {
            List<Restaurant> all = restaurantMapper.selectTopByScore(top);
            return IntStream.range(0, all.size())
                    .mapToObj(i -> toRankVO(all.get(i), i + 1))
                    .collect(Collectors.toList());
        }

        List<Long> ids = tuples.stream()
                .map(t -> Long.valueOf(Objects.requireNonNull(t.getValue())))
                .collect(Collectors.toList());

        List<Restaurant> restaurants = restaurantMapper.selectByIds(ids);
        Map<Long, Restaurant> map = restaurants.stream()
                .collect(Collectors.toMap(Restaurant::getId, r -> r));

        List<RankListVO> result = new ArrayList<>();
        int rank = 1;
        for (ZSetOperations.TypedTuple<String> tuple : tuples) {
            Long id = Long.valueOf(Objects.requireNonNull(tuple.getValue()));
            Restaurant r = map.get(id);
            if (r != null) {
                result.add(toRankVO(r, rank++));
            }
        }
        return result;
    }

    @Override
    public RestaurantDetailVO getById(Long id) {
        Restaurant r = restaurantMapper.selectById(id);
        if (r == null || r.getDeleted() == 1) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        return toDetailVO(r);
    }

    @Override
    public void initRankToRedis() {
        stringRedisTemplate.delete(RANK_KEY);
        List<Restaurant> all = restaurantMapper.selectAll();
        if (all.isEmpty()) {
            return;
        }
        Set<ZSetOperations.TypedTuple<String>> tuples = all.stream()
                .map(r -> (ZSetOperations.TypedTuple<String>)
                        new DefaultTypedTuple<>(String.valueOf(r.getId()), r.getSortScore()))
                .collect(Collectors.toSet());
        stringRedisTemplate.opsForZSet().add(RANK_KEY, tuples);
        log.info("Initialized restaurant rank ZSet with {} entries", all.size());
    }

    @Override
    public void refreshRankScore(Long id) {
        Restaurant r = restaurantMapper.selectById(id);
        if (r != null) {
            stringRedisTemplate.opsForZSet().add(RANK_KEY, String.valueOf(id), r.getSortScore());
            log.info("Refreshed rank score for restaurant {}: {}", id, r.getSortScore());
        }
    }

    @Override
    public List<RestaurantListVO> getRestaurantsByIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) {
            return List.of();
        }
        List<Restaurant> restaurants = restaurantMapper.selectByIds(ids);
        return restaurants.stream().map(this::toListVO).collect(Collectors.toList());
    }

    @Override
    public PageResult<Restaurant> adminList(String keyword, int page, int size) {
        int safeSize = PageUtils.normalizeSize(size);
        int offset = PageUtils.offset(page, safeSize);
        long total = restaurantMapper.countAdminPage(keyword);
        List<Restaurant> list = restaurantMapper.selectAdminPage(keyword, offset, safeSize);
        return PageResult.of(total, list);
    }

    @Override
    public Restaurant adminCreate(Restaurant restaurant) {
        validateRestaurant(restaurant);
        // 新增时默认正常营业，rating/reviewCount/sortScore 为 0
        if (restaurant.getStatus() == null) {
            restaurant.setStatus(1);
        }
        if (restaurant.getAvgPrice() == null) {
            restaurant.setAvgPrice(java.math.BigDecimal.ZERO);
        }
        if (restaurant.getRating() == null) {
            restaurant.setRating(java.math.BigDecimal.ZERO);
        }
        if (restaurant.getReviewCount() == null) {
            restaurant.setReviewCount(0);
        }
        if (restaurant.getSortScore() == null) {
            restaurant.setSortScore(0.0);
        }
        restaurantMapper.insert(restaurant);
        log.info("Admin created restaurant: id={}, name={}", restaurant.getId(), restaurant.getName());
        return restaurant;
    }

    @Override
    public Restaurant adminUpdate(Restaurant incoming) {
        if (incoming == null || incoming.getId() == null) {
            throw paramError();
        }
        Restaurant existing = restaurantMapper.selectById(incoming.getId());
        if (existing == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        validateRestaurant(incoming);
        // 合并数据：前端不传 rating/reviewCount/sortScore，沿用数据库现有值
        incoming.setRating(existing.getRating());
        incoming.setReviewCount(existing.getReviewCount());
        incoming.setSortScore(existing.getSortScore());
        restaurantMapper.updateById(incoming);
        log.info("Admin updated restaurant: id={}, name={}", incoming.getId(), incoming.getName());
        return restaurantMapper.selectById(incoming.getId());
    }

    @Override
    public void adminDelete(Long id) {
        Restaurant existing = restaurantMapper.selectById(id);
        if (existing == null) {
            throw new BizException(ResultCode.NOT_FOUND, i18nUtil.msg(ResultCode.NOT_FOUND));
        }
        restaurantMapper.deleteById(id);
        log.info("Admin deleted restaurant: id={}, name={}", id, existing.getName());
    }

    // ───────────── 私有转换方法 ─────────────

    private void validateRestaurant(Restaurant r) {
        if (r == null || isBlank(r.getName()) || isBlank(r.getAddress()) || isBlank(r.getCategory())) {
            throw paramError();
        }
        if (r.getStatus() != null && r.getStatus() != 0 && r.getStatus() != 1) {
            throw paramError();
        }
        if (r.getAvgPrice() != null && r.getAvgPrice().compareTo(java.math.BigDecimal.ZERO) < 0) {
            throw paramError();
        }
        if ((r.getLat() != null && r.getLat().abs().compareTo(java.math.BigDecimal.valueOf(90)) > 0)
                || (r.getLng() != null && r.getLng().abs().compareTo(java.math.BigDecimal.valueOf(180)) > 0)) {
            throw paramError();
        }
    }

    private boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private BizException paramError() {
        return new BizException(ResultCode.PARAM_ERROR, i18nUtil.msg(ResultCode.PARAM_ERROR));
    }

    private boolean isEnglish() {
        return Locale.ENGLISH.getLanguage().equals(LocaleContextHolder.get().getLanguage());
    }

    private String resolveDisplayName(String name, String nameEn) {
        return (isEnglish() && nameEn != null && !nameEn.isBlank()) ? nameEn : name;
    }

    private RestaurantListVO toListVO(Restaurant r) {
        RestaurantListVO vo = new RestaurantListVO();
        vo.setId(r.getId());
        vo.setDisplayName(resolveDisplayName(r.getName(), r.getNameEn()));
        vo.setCategory(r.getCategory());
        vo.setCoverImg(r.getCoverImg());
        vo.setAvgPrice(r.getAvgPrice());
        vo.setRating(r.getRating());
        vo.setReviewCount(r.getReviewCount());
        vo.setBusinessHours(r.getBusinessHours());
        return vo;
    }

    private RankListVO toRankVO(Restaurant r, int rank) {
        RankListVO vo = new RankListVO();
        vo.setRank(rank);
        vo.setId(r.getId());
        vo.setDisplayName(resolveDisplayName(r.getName(), r.getNameEn()));
        vo.setCategory(r.getCategory());
        vo.setCoverImg(r.getCoverImg());
        vo.setRating(r.getRating());
        vo.setReviewCount(r.getReviewCount());
        vo.setSortScore(r.getSortScore());
        return vo;
    }

    private RestaurantDetailVO toDetailVO(Restaurant r) {
        RestaurantDetailVO vo = new RestaurantDetailVO();
        vo.setId(r.getId());
        vo.setDisplayName(resolveDisplayName(r.getName(), r.getNameEn()));
        vo.setCategory(r.getCategory());
        vo.setCoverImg(r.getCoverImg());
        vo.setAvgPrice(r.getAvgPrice());
        vo.setRating(r.getRating());
        vo.setReviewCount(r.getReviewCount());
        vo.setBusinessHours(r.getBusinessHours());
        vo.setAddress(r.getAddress());
        vo.setLat(r.getLat());
        vo.setLng(r.getLng());
        vo.setPhone(r.getPhone());
        vo.setImages(r.getImages());
        vo.setTags(r.getTags());
        return vo;
    }
}
