package com.qinhu.oasis.sys.service;

import com.qinhu.oasis.common.constant.PostStatus;
import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.i18n.I18nUtil;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.dto.InterpreterVO;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import com.qinhu.oasis.restaurant.dto.RestaurantDetailVO;
import com.qinhu.oasis.restaurant.service.RestaurantService;
import com.qinhu.oasis.sys.dto.FavoriteReq;
import com.qinhu.oasis.sys.entity.UserFavorite;
import com.qinhu.oasis.sys.mapper.UserFavoriteMapper;
import com.qinhu.oasis.sys.service.impl.FavoriteServiceImpl;
import com.qinhu.oasis.tourism.dto.ScenicSpotDetailVO;
import com.qinhu.oasis.tourism.service.ScenicSpotService;
import com.qinhu.oasis.ugc.entity.UgcPost;
import com.qinhu.oasis.ugc.mapper.UgcPostMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * {@link FavoriteServiceImpl} 单元测试
 * <p>重点覆盖 targetType 白名单校验：收藏类型是字符串多态（restaurant/scenic/...），
 * 与评论模块的整型多态（1/2/3/4）是两套不同分类体系，必须显式校验，
 * 否则非法类型会被静默写库或返回空列表，问题难以排查。</p>
 *
 * @author AiKiFan
 */
@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
@DisplayName("FavoriteService 用户收藏")
class FavoriteServiceImplTest {

    private static final Long USER_ID = 10L;
    private static final Long TARGET_ID = 3L;

    @Mock
    private UserFavoriteMapper userFavoriteMapper;
    @Mock
    private RestaurantService restaurantService;
    @Mock
    private InterpreterService interpreterService;
    @Mock
    private ScenicSpotService scenicSpotService;
    @Mock
    private UgcPostMapper ugcPostMapper;
    @Mock
    private I18nUtil i18nUtil;

    @InjectMocks
    private FavoriteServiceImpl favoriteService;

    @BeforeEach
    void setUp() {
        when(i18nUtil.msg(any(ResultCode.class))).thenReturn("error");
    }

    private FavoriteReq req(String targetType, Long targetId) {
        FavoriteReq r = new FavoriteReq();
        r.setTargetType(targetType);
        r.setTargetId(targetId);
        return r;
    }

    private void stubValidTarget(String type, Long targetId) {
        switch (type) {
            case "restaurant":
                when(restaurantService.getById(targetId)).thenReturn(new RestaurantDetailVO());
                break;
            case "interpreter":
                when(interpreterService.getInterpreterDetail(targetId)).thenReturn(new InterpreterVO());
                break;
            case "scenic":
                when(scenicSpotService.getScenicSpotDetail(targetId)).thenReturn(new ScenicSpotDetailVO());
                break;
            case "travel_guide":
                UgcPost post = new UgcPost();
                post.setId(targetId);
                post.setStatus(PostStatus.PUBLISHED);
                post.setIsPrivate(0);
                when(ugcPostMapper.selectEntityById(targetId)).thenReturn(post);
                break;
            default:
                break;
        }
    }

    @Nested
    @DisplayName("添加收藏")
    class AddFavorite {

        @Test
        @DisplayName("首次收藏：无历史记录时执行插入")
        void shouldInsertWhenNoPreviousRecord() {
            stubValidTarget("restaurant", TARGET_ID);
            when(userFavoriteMapper.selectByUserAndTarget(USER_ID, "restaurant", TARGET_ID)).thenReturn(null);
            when(userFavoriteMapper.restore(anyLong(), anyString(), anyLong())).thenReturn(0);

            favoriteService.addFavorite(USER_ID, req("restaurant", TARGET_ID));

            verify(userFavoriteMapper).insert(any(UserFavorite.class));
        }

        @Test
        @DisplayName("重复收藏：已存在有效记录时抛出业务异常")
        void shouldRejectDuplicateFavorite() {
            stubValidTarget("restaurant", TARGET_ID);
            UserFavorite existing = new UserFavorite();
            existing.setId(1L);
            when(userFavoriteMapper.selectByUserAndTarget(USER_ID, "restaurant", TARGET_ID)).thenReturn(existing);

            assertThatThrownBy(() -> favoriteService.addFavorite(USER_ID, req("restaurant", TARGET_ID)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.FAVORITE_ALREADY_EXISTS);

            verify(userFavoriteMapper, never()).insert(any(UserFavorite.class));
        }

        @Test
        @DisplayName("重新收藏：存在软删除记录时执行恢复而非新增")
        void shouldRestoreSoftDeletedFavorite() {
            stubValidTarget("scenic", TARGET_ID);
            when(userFavoriteMapper.selectByUserAndTarget(USER_ID, "scenic", TARGET_ID)).thenReturn(null);
            when(userFavoriteMapper.restore(anyLong(), anyString(), anyLong())).thenReturn(1);

            favoriteService.addFavorite(USER_ID, req("scenic", TARGET_ID));

            verify(userFavoriteMapper, never()).insert(any(UserFavorite.class));
            verify(userFavoriteMapper).restore(USER_ID, "scenic", TARGET_ID);
        }

        @ParameterizedTest
        @DisplayName("非法 targetType 拒绝写库（防止脏数据进入 biz_user_favorite）")
        @ValueSource(strings = {"", "  ", "RESTAURANT", "bogus", "Hotel", "1", "餐厅"})
        void shouldRejectInvalidTargetType(String invalidType) {
            assertThatThrownBy(() -> favoriteService.addFavorite(USER_ID, req(invalidType, TARGET_ID)))
                    .isInstanceOf(BizException.class);

            verify(userFavoriteMapper, never()).insert(any(UserFavorite.class));
            verify(userFavoriteMapper, never()).restore(anyLong(), anyString(), anyLong());
        }

        @Test
        @DisplayName("targetId 为空时返回参数错误")
        void shouldRejectNullTargetId() {
            assertThatThrownBy(() -> favoriteService.addFavorite(USER_ID, req("restaurant", null)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.PARAM_ERROR);

            verify(userFavoriteMapper, never()).insert(any(UserFavorite.class));
        }

        @Test
        @DisplayName("目标不存在时拒绝收藏")
        void shouldRejectMissingTarget() {
            when(restaurantService.getById(TARGET_ID)).thenReturn(null);

            assertThatThrownBy(() -> favoriteService.addFavorite(USER_ID, req("restaurant", TARGET_ID)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.NOT_FOUND);

            verify(userFavoriteMapper, never()).insert(any(UserFavorite.class));
        }

        @Test
        @DisplayName("未发布或私密攻略不可收藏")
        void shouldRejectPrivateOrUnpublishedGuide() {
            UgcPost privatePost = new UgcPost();
            privatePost.setId(TARGET_ID);
            privatePost.setStatus(PostStatus.PUBLISHED);
            privatePost.setIsPrivate(1);
            when(ugcPostMapper.selectEntityById(TARGET_ID)).thenReturn(privatePost);

            assertThatThrownBy(() -> favoriteService.addFavorite(USER_ID, req("travel_guide", TARGET_ID)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.NOT_FOUND);

            UgcPost reviewing = new UgcPost();
            reviewing.setId(TARGET_ID);
            reviewing.setStatus(PostStatus.REVIEWING);
            reviewing.setIsPrivate(0);
            when(ugcPostMapper.selectEntityById(TARGET_ID)).thenReturn(reviewing);

            assertThatThrownBy(() -> favoriteService.addFavorite(USER_ID, req("travel_guide", TARGET_ID)))
                    .isInstanceOf(BizException.class)
                    .extracting(e -> ((BizException) e).getResultCode())
                    .isEqualTo(ResultCode.NOT_FOUND);

            verify(userFavoriteMapper, never()).insert(any(UserFavorite.class));
        }

        @ParameterizedTest
        @DisplayName("四种合法 targetType 均可正常收藏")
        @ValueSource(strings = {"restaurant", "interpreter", "scenic", "travel_guide"})
        void shouldAcceptAllSupportedTargetTypes(String type) {
            stubValidTarget(type, TARGET_ID);
            when(userFavoriteMapper.selectByUserAndTarget(USER_ID, type, TARGET_ID)).thenReturn(null);
            when(userFavoriteMapper.restore(anyLong(), anyString(), anyLong())).thenReturn(0);

            favoriteService.addFavorite(USER_ID, req(type, TARGET_ID));

            verify(userFavoriteMapper).insert(any(UserFavorite.class));
        }
    }

    @Nested
    @DisplayName("按类型查询收藏")
    class GetUserFavorites {

        @Test
        @DisplayName("按 restaurant 查询时使用 SQL 分页并把当前页 targetId 交给餐厅服务")
        void shouldReturnRestaurants() {
            when(userFavoriteMapper.countByUserAndType(USER_ID, "restaurant")).thenReturn(2L);
            when(userFavoriteMapper.selectPageByUserAndType(USER_ID, "restaurant", 0, 10))
                    .thenReturn(List.of(1L, 2L));

            Map<String, Object> result = favoriteService.getUserFavorites(USER_ID, "restaurant", 1, 10);

            assertThat(result).containsKey("list");
            assertThat(result.get("total")).isEqualTo(2L);
            assertThat(result.get("page")).isEqualTo(1);
            assertThat(result.get("size")).isEqualTo(10);
            // 收藏的当前页 targetId 应原样传给餐厅服务批量查询
            verify(restaurantService).getRestaurantsByIds(List.of(1L, 2L));
            verify(userFavoriteMapper, never()).selectTargetIdsByUserAndType(anyLong(), anyString());
        }

        @Test
        @DisplayName("未知类型不会被静默忽略：四种类型各自路由到对应服务")
        void shouldRouteEachTypeToItsOwnService() {
            when(userFavoriteMapper.countByUserAndType(USER_ID, "interpreter")).thenReturn(1L);
            when(userFavoriteMapper.countByUserAndType(USER_ID, "scenic")).thenReturn(1L);
            when(userFavoriteMapper.countByUserAndType(USER_ID, "travel_guide")).thenReturn(1L);
            when(userFavoriteMapper.selectPageByUserAndType(USER_ID, "interpreter", 0, 10))
                    .thenReturn(List.of(7L));
            when(userFavoriteMapper.selectPageByUserAndType(USER_ID, "scenic", 0, 10))
                    .thenReturn(List.of(8L));
            when(userFavoriteMapper.selectPageByUserAndType(USER_ID, "travel_guide", 0, 10))
                    .thenReturn(List.of(9L));

            favoriteService.getUserFavorites(USER_ID, "interpreter", 1, 10);
            favoriteService.getUserFavorites(USER_ID, "scenic", 1, 10);
            favoriteService.getUserFavorites(USER_ID, "travel_guide", 1, 10);

            verify(interpreterService).getInterpretersByIds(List.of(7L));
            verify(scenicSpotService).getScenicSpotsByIds(List.of(8L));
            verify(ugcPostMapper).selectByIds(List.of(9L));
        }

        @Test
        @DisplayName("非法 targetType 抛出业务异常而非静默返回空列表")
        void shouldRejectInvalidTargetType() {
            assertThatThrownBy(() -> favoriteService.getUserFavorites(USER_ID, "bogus", 1, 10))
                    .isInstanceOf(BizException.class);

            verify(userFavoriteMapper, never()).countByUserAndType(anyLong(), anyString());
            verify(userFavoriteMapper, never()).selectPageByUserAndType(anyLong(), anyString(), any(Integer.class), any(Integer.class));
        }

        @Test
        @DisplayName("无收藏记录时返回空列表而非 null，且不查询分页数据")
        void shouldReturnEmptyListWhenNoFavorites() {
            when(userFavoriteMapper.countByUserAndType(USER_ID, "scenic")).thenReturn(0L);

            Map<String, Object> result = favoriteService.getUserFavorites(USER_ID, "scenic", 1, 10);

            assertThat((List<?>) result.get("list")).isEmpty();
            assertThat(result.get("total")).isEqualTo(0L);
            verify(userFavoriteMapper, never())
                    .selectPageByUserAndType(anyLong(), anyString(), any(Integer.class), any(Integer.class));
        }

        @Test
        @DisplayName("分页参数转换为数据库 offset/limit，只返回当前页的 targetId")
        void shouldRespectPagination() {
            when(userFavoriteMapper.countByUserAndType(USER_ID, "restaurant")).thenReturn(5L);
            when(userFavoriteMapper.selectPageByUserAndType(USER_ID, "restaurant", 2, 2))
                    .thenReturn(List.of(3L, 4L));

            Map<String, Object> result = favoriteService.getUserFavorites(USER_ID, "restaurant", 2, 2);

            // 总数为全量收藏数，列表为第 2 页的 2 条（3、4 号）
            assertThat(result.get("total")).isEqualTo(5L);
            verify(restaurantService).getRestaurantsByIds(List.of(3L, 4L));
        }

        @Test
        @DisplayName("非法 page/size 被钳制：page=0 按 1 处理，size=1000 截断为 100")
        void shouldClampInvalidPagination() {
            when(userFavoriteMapper.countByUserAndType(USER_ID, "restaurant")).thenReturn(0L);

            Map<String, Object> result = favoriteService.getUserFavorites(USER_ID, "restaurant", 0, 1000);

            assertThat(result.get("page")).isEqualTo(1);
            assertThat(result.get("size")).isEqualTo(100);
        }
    }

    @Nested
    @DisplayName("查询全部收藏")
    class GetAllFavorites {

        @Test
        @DisplayName("按四类聚合返回，且各类型独立查询")
        void shouldAggregateAllTypes() {
            when(userFavoriteMapper.selectTargetIdsByUserAndType(USER_ID, "restaurant")).thenReturn(List.of());
            when(userFavoriteMapper.selectTargetIdsByUserAndType(USER_ID, "interpreter")).thenReturn(List.of());
            when(userFavoriteMapper.selectTargetIdsByUserAndType(USER_ID, "scenic")).thenReturn(List.of());
            when(userFavoriteMapper.selectTargetIdsByUserAndType(USER_ID, "travel_guide")).thenReturn(List.of());

            Map<String, Object> result = favoriteService.getAllFavorites(USER_ID);

            assertThat(result).containsKeys("restaurants", "interpreters", "scenicSpots", "travelGuides");
        }
    }
}
