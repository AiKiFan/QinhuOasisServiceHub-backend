package com.qinhu.oasis;

import com.qinhu.oasis.common.exception.BizException;
import com.qinhu.oasis.common.result.PageResult;
import com.qinhu.oasis.common.result.ResultCode;
import com.qinhu.oasis.interpreter.dto.InterpreterVO;
import com.qinhu.oasis.interpreter.service.InterpreterService;
import com.qinhu.oasis.restaurant.dto.RestaurantListVO;
import com.qinhu.oasis.restaurant.entity.Restaurant;
import com.qinhu.oasis.restaurant.service.RestaurantService;
import com.qinhu.oasis.sys.mapper.UserFavoriteMapper;
import com.qinhu.oasis.sys.service.FavoriteService;
import com.qinhu.oasis.tourism.dto.ScenicSpotListVO;
import com.qinhu.oasis.tourism.entity.ScenicSpot;
import com.qinhu.oasis.tourism.service.ScenicSpotService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@SpringBootTest
@ActiveProfiles("test")
@DisplayName("公开列表关键词搜索、统一分页与参数校验集成测试")
class SearchAndPaginationIT {

    private static final long RESTAURANT_1 = 990101L;
    private static final long RESTAURANT_2 = 990102L;
    private static final long RESTAURANT_3 = 990103L;
    private static final long SCENIC_1 = 990201L;
    private static final long USER_1 = 990301L;
    private static final long PROFILE_1 = 990401L;
    private static final long PROFILE_2 = 990402L;
    private static final long FAVORITE_USER = 990501L;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RestaurantService restaurantService;

    @Autowired
    private InterpreterService interpreterService;

    @Autowired
    private ScenicSpotService scenicSpotService;

    @Autowired
    private FavoriteService favoriteService;

    @Autowired
    private UserFavoriteMapper userFavoriteMapper;

    @BeforeEach
    void setUp() {
        cleanUp();
        jdbc.update("INSERT INTO biz_restaurant (id,name,name_en,category,address,status,deleted,sort_score) "
                + "VALUES (?,?,?,?,?,1,0,10)", RESTAURANT_1, "IT川味小馆", "IT Chinese Bistro", "中餐", "ITRestAddr");
        jdbc.update("INSERT INTO biz_restaurant (id,name,name_en,category,address,status,deleted,sort_score) "
                + "VALUES (?,?,?,?,?,1,0,9)", RESTAURANT_2, "IT西餐厅", "IT Western Cafe", "西餐", "ITWestAddr");
        jdbc.update("INSERT INTO biz_restaurant (id,name,name_en,category,address,status,deleted,sort_score) "
                + "VALUES (?,?,?,?,?,1,0,8)", RESTAURANT_3, "IT夜色餐吧", "IT Night Bistro", "其他", "ITNightAddr");

        jdbc.update("INSERT INTO sys_user (id,username,password,nickname,role,status,deleted) "
                + "VALUES (?,?,?,?,0,1,0)", USER_1, "it_search_user_990301", "it_pass", "ITNickUnique");
        jdbc.update("INSERT INTO interpreter_profile (id,user_id,real_name,student_id,school,contact_phone,"
                        + "rating,review_count,total_orders,status,introduction) VALUES (?,?,?,?,?,?,4.50,1,1,1,?)",
                PROFILE_1, USER_1, "ITInterpUnique", "IT2026001", "ITSchoolUnique", "13800000001", "ITIntroUnique");
        jdbc.update("INSERT INTO sys_user (id,username,password,nickname,role,status,deleted) "
                + "VALUES (?,?,?,?,0,1,0)", USER_1 + 1, "it_search_user_990302", "it_pass", "ITOtherNick");
        jdbc.update("INSERT INTO interpreter_profile (id,user_id,real_name,student_id,school,contact_phone,"
                        + "rating,review_count,total_orders,status,introduction) VALUES (?,?,?,?,?,?,4.00,0,0,1,?)",
                PROFILE_2, USER_1 + 1, "ITOtherInterp", "IT2026002", "ITOtherSchool", "13800000002", "其他简介");

        jdbc.update("INSERT INTO biz_scenic_spot (id,name,name_en,address,description,description_en,status,deleted,sort_score) "
                + "VALUES (?,?,?,?,?,?,1,0,10)", SCENIC_1, "IT景点Unique", "ITScenicUniqueEn", "ITScenicAddr",
                "ITScenicDesc", "ITScenicDescEn");
    }

    @AfterEach
    void cleanUp() {
        jdbc.update("DELETE FROM biz_user_favorite WHERE user_id = ?", FAVORITE_USER);
        jdbc.update("DELETE FROM interpreter_profile WHERE id IN (?,?)", PROFILE_1, PROFILE_2);
        jdbc.update("DELETE FROM sys_user WHERE id IN (?,?)", USER_1, USER_1 + 1);
        jdbc.update("DELETE FROM biz_restaurant WHERE id IN (?,?,?)", RESTAURANT_1, RESTAURANT_2, RESTAURANT_3);
        jdbc.update("DELETE FROM biz_scenic_spot WHERE id = ?", SCENIC_1);
    }

    @Test
    @DisplayName("P1 餐厅：中英文分类、名称、地址关键词均可命中，空关键词与非法分页正常兜底")
    void restaurantSearchAndPagination() {
        PageResult<RestaurantListVO> byEnglishCategory = restaurantService.listRestaurants(null, "Chinese Food", 1, 10);
        assertThat(byEnglishCategory.getTotal()).isGreaterThanOrEqualTo(1);
        assertThat(byEnglishCategory.getList()).extracting(RestaurantListVO::getId).contains(RESTAURANT_1);

        PageResult<RestaurantListVO> byChineseCategory = restaurantService.listRestaurants(null, "中餐", 1, 10);
        assertThat(byChineseCategory.getList()).extracting(RestaurantListVO::getId).contains(RESTAURANT_1);

        PageResult<RestaurantListVO> byAddress = restaurantService.listRestaurants(null, "ITRestAddr", 1, 10);
        assertThat(byAddress.getTotal()).isEqualTo(1);
        assertThat(byAddress.getList().get(0).getId()).isEqualTo(RESTAURANT_1);

        PageResult<RestaurantListVO> miss = restaurantService.listRestaurants(null, "ITNoSuchRestaurantKeyword", 1, 10);
        assertThat(miss.getTotal()).isZero();
        assertThat(miss.getList()).isEmpty();

        PageResult<RestaurantListVO> clamped = restaurantService.listRestaurants(null, "", 0, 1000);
        assertThat(clamped.getTotal()).isGreaterThanOrEqualTo(3);
        assertThat(clamped.getList().size()).isLessThanOrEqualTo(100);
    }

    @Test
    @DisplayName("P2 译员：姓名、学校、昵称、简介关键词可命中，count 与列表一致")
    void interpreterSearchAndPagination() {
        PageResult<InterpreterVO> byName = interpreterService.listInterpreters("ITInterpUnique", 1, 10);
        assertThat(byName.getTotal()).isEqualTo(1);
        assertThat(byName.getList().get(0).getId()).isEqualTo(PROFILE_1);

        assertThat(interpreterService.listInterpreters("ITSchoolUnique", 1, 10).getTotal()).isEqualTo(1);
        assertThat(interpreterService.listInterpreters("ITNickUnique", 1, 10).getTotal()).isEqualTo(1);
        assertThat(interpreterService.listInterpreters("ITIntroUnique", 1, 10).getTotal()).isEqualTo(1);
        assertThat(interpreterService.listInterpreters("ITNoSuchInterpKeyword", 1, 10).getTotal()).isZero();

        PageResult<InterpreterVO> clamped = interpreterService.listInterpreters(null, 0, 1000);
        assertThat(clamped.getTotal()).isGreaterThanOrEqualTo(1);
        assertThat(clamped.getList().size()).isLessThanOrEqualTo(100);
    }

    @Test
    @DisplayName("P3 景点：名称/英文名/地址/描述关键词可命中，返回 PageResult 且 total 正确")
    void scenicSearchAndPagination() {
        PageResult<ScenicSpotListVO> byName = scenicSpotService.getScenicSpotList("IT景点Unique", 1, 10);
        assertThat(byName.getTotal()).isEqualTo(1);
        assertThat(byName.getList().get(0).getId()).isEqualTo(SCENIC_1);

        assertThat(scenicSpotService.getScenicSpotList("ITScenicUniqueEn", 1, 10).getTotal()).isEqualTo(1);
        assertThat(scenicSpotService.getScenicSpotList("ITScenicAddr", 1, 10).getTotal()).isEqualTo(1);
        assertThat(scenicSpotService.getScenicSpotList("ITScenicDesc", 1, 10).getTotal()).isEqualTo(1);
        assertThat(scenicSpotService.getScenicSpotList("ITNoSuchScenicKeyword", 1, 10).getTotal()).isZero();

        PageResult<ScenicSpotListVO> clamped = scenicSpotService.getScenicSpotList(null, 0, 1000);
        assertThat(clamped.getTotal()).isGreaterThanOrEqualTo(1);
        assertThat(clamped.getList().size()).isLessThanOrEqualTo(100);
    }

    @Test
    @DisplayName("P4 收藏：SQL 分页按收藏时间倒序返回，total/page/size/list 结构保持兼容")
    void favoriteSqlPagination() {
        jdbc.update("INSERT INTO biz_user_favorite (user_id,target_type,target_id,create_time,deleted) "
                + "VALUES (?,?,?,?,0)", FAVORITE_USER, "restaurant", RESTAURANT_1, "2026-01-01 10:00:00");
        jdbc.update("INSERT INTO biz_user_favorite (user_id,target_type,target_id,create_time,deleted) "
                + "VALUES (?,?,?,?,0)", FAVORITE_USER, "restaurant", RESTAURANT_2, "2026-01-02 10:00:00");
        jdbc.update("INSERT INTO biz_user_favorite (user_id,target_type,target_id,create_time,deleted) "
                + "VALUES (?,?,?,?,0)", FAVORITE_USER, "restaurant", RESTAURANT_3, "2026-01-03 10:00:00");

        assertThat(userFavoriteMapper.countByUserAndType(FAVORITE_USER, "restaurant")).isEqualTo(3);
        assertThat(userFavoriteMapper.selectPageByUserAndType(FAVORITE_USER, "restaurant", 0, 2))
                .containsExactly(RESTAURANT_3, RESTAURANT_2);

        Map<String, Object> page1 = favoriteService.getUserFavorites(FAVORITE_USER, "restaurant", 1, 2);
        assertThat(page1.get("total")).isEqualTo(3L);
        assertThat(page1.get("page")).isEqualTo(1);
        assertThat(page1.get("size")).isEqualTo(2);
        assertThat((List<?>) page1.get("list")).hasSize(2);

        Map<String, Object> page2 = favoriteService.getUserFavorites(FAVORITE_USER, "restaurant", 2, 2);
        assertThat((List<?>) page2.get("list")).hasSize(1);

        Map<String, Object> clamped = favoriteService.getUserFavorites(FAVORITE_USER, "restaurant", 0, 1000);
        assertThat(clamped.get("page")).isEqualTo(1);
        assertThat(clamped.get("size")).isEqualTo(100);
        assertThat((List<?>) clamped.get("list")).hasSize(3);
    }

    @Test
    @DisplayName("L9 管理端实体校验：空名称、负票价、非法状态、空 ID 与不存在 ID 均被正确拒绝")
    void adminEntityValidation() {
        ScenicSpot blankName = new ScenicSpot();
        blankName.setAddress("某地址");
        assertThatThrownBy(() -> scenicSpotService.adminCreate(blankName))
                .isInstanceOf(BizException.class)
                .extracting("resultCode").isEqualTo(ResultCode.PARAM_ERROR);

        ScenicSpot negativeTicket = new ScenicSpot();
        negativeTicket.setName("测试景点");
        negativeTicket.setAddress("某地址");
        negativeTicket.setTicketPrice(new BigDecimal("-1"));
        assertThatThrownBy(() -> scenicSpotService.adminCreate(negativeTicket))
                .isInstanceOf(BizException.class)
                .extracting("resultCode").isEqualTo(ResultCode.PARAM_ERROR);

        assertThatThrownBy(() -> scenicSpotService.adminUpdateStatus(999999999L, 2))
                .isInstanceOf(BizException.class)
                .extracting("resultCode").isEqualTo(ResultCode.PARAM_ERROR);
        assertThatThrownBy(() -> scenicSpotService.adminUpdateStatus(999999999L, 1))
                .isInstanceOf(BizException.class)
                .extracting("resultCode").isEqualTo(ResultCode.NOT_FOUND);

        Restaurant missingId = new Restaurant();
        missingId.setName("测试餐厅");
        missingId.setCategory("中餐");
        missingId.setAddress("某地址");
        assertThatThrownBy(() -> restaurantService.adminUpdate(missingId))
                .isInstanceOf(BizException.class)
                .extracting("resultCode").isEqualTo(ResultCode.PARAM_ERROR);

        missingId.setId(999999999L);
        assertThatThrownBy(() -> restaurantService.adminUpdate(missingId))
                .isInstanceOf(BizException.class)
                .extracting("resultCode").isEqualTo(ResultCode.NOT_FOUND);

        // 管理员编辑译员允许只传部分字段，但非法字段值仍由服务层拒绝
        com.qinhu.oasis.interpreter.dto.ApplyInterpreterReq badRate =
                new com.qinhu.oasis.interpreter.dto.ApplyInterpreterReq();
        badRate.setHourlyRate(new BigDecimal("-10"));
        assertThatThrownBy(() -> interpreterService.adminUpdateProfile(PROFILE_1, badRate, 1L))
                .isInstanceOf(BizException.class)
                .extracting("resultCode").isEqualTo(ResultCode.PARAM_ERROR);
    }
}