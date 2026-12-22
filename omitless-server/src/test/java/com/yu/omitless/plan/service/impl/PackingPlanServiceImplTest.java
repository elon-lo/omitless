package com.yu.omitless.plan.service.impl;

import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.common.model.PageResult;
import com.yu.omitless.plan.domain.dto.CityInfoDTO;
import com.yu.omitless.plan.domain.dto.GeneratePlanDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRecommendationDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import com.yu.omitless.plan.domain.dto.agent.GeneratedItemDTO;
import com.yu.omitless.plan.domain.entity.PackingItem;
import com.yu.omitless.plan.domain.entity.PackingPlan;
import com.yu.omitless.plan.domain.vo.PackingItemVO;
import com.yu.omitless.plan.domain.vo.PackingPlanSummaryVO;
import com.yu.omitless.plan.domain.vo.PackingPlanVO;
import com.yu.omitless.plan.enums.Accommodation;
import com.yu.omitless.plan.enums.ActivityTag;
import com.yu.omitless.plan.enums.Airline;
import com.yu.omitless.plan.enums.BaggageMode;
import com.yu.omitless.plan.enums.ItemAudience;
import com.yu.omitless.plan.enums.ItemCategory;
import com.yu.omitless.plan.enums.SectionType;
import com.yu.omitless.plan.enums.SpecialNeed;
import com.yu.omitless.plan.enums.Transportation;
import com.yu.omitless.plan.enums.TripPurpose;
import com.yu.omitless.plan.mapper.PackingItemMapper;
import com.yu.omitless.plan.mapper.PackingPlanMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.mockito.ArgumentCaptor;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证计划校验、保存取消、归属控制与分页行为
 *
 * @author elonlo
 * @since 0.1.0
 */
class PackingPlanServiceImplTest {
    /**
     * 测试数据的 JSON 转换器
     */
    private final ObjectMapper objectMapper = new ObjectMapper();

    @BeforeEach
    void initTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "test");
        TableInfoHelper.initTableInfo(assistant, PackingPlan.class);
        TableInfoHelper.initTableInfo(assistant, PackingItem.class);
    }

    @Test
    void acceptsValidAirRequest() {
        PackingPlanServiceImpl service = service(null, null);

        assertDoesNotThrow(() -> service.validate(request(Transportation.AIR, Airline.AIR_CHINA)));
    }

    @Test
    void startDateIsComparedWithTodayInBeijing() {
        PackingPlanServiceImpl service = service(null, null);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Shanghai"));
        GeneratePlanDTO request = request(Transportation.AIR, Airline.AIR_CHINA);

        request.setStartDate(today);
        assertDoesNotThrow(() -> service.validate(request));
        request.setStartDate(today.minusDays(1));
        BusinessException error = assertThrows(BusinessException.class, () -> service.validate(request));
        assertEquals("出发日期不能早于今天", error.getUserTip());
    }

    @Test
    void rejectsChildrenAsTheOnlyTravelers() {
        PackingPlanServiceImpl service = service(null, null);
        GeneratePlanDTO request = request(Transportation.TRAIN, null);
        request.setAdultCount(0);
        request.setChildCount(1);

        assertThrows(BusinessException.class, () -> service.validate(request));
    }

    @Test
    void rejectsAirlineForCar() {
        PackingPlanServiceImpl service = service(null, null);

        assertThrows(BusinessException.class, () -> service.validate(request(Transportation.CAR, Airline.AIR_CHINA)));
    }

    @Test
    void acceptsSupportedAirlines() {
        PackingPlanServiceImpl service = service(null, null);

        assertDoesNotThrow(() -> service.validate(request(Transportation.AIR, Airline.SPRING_AIRLINES)));
        assertDoesNotThrow(() -> service.validate(request(Transportation.AIR, Airline.SICHUAN_AIRLINES)));
        assertDoesNotThrow(() -> service.validate(request(Transportation.AIR, Airline.HAINAN_AIRLINES)));
        assertEquals(Airline.SPRING_AIRLINES, Airline.fromCode("9C"));
        assertEquals(Airline.SICHUAN_AIRLINES, Airline.fromCode("3U"));
        assertEquals(Airline.AIR_CHINA, Airline.fromCode("CA"));
    }

    @Test
    void acceptsAirWithoutAirlineAndOptionalTripContext() {
        PackingPlanServiceImpl service = service(null, null);
        GeneratePlanDTO request = request(Transportation.AIR, null);
        request.setTripPurpose(TripPurpose.VISITING);
        request.setBaggageMode(BaggageMode.CARRY_ON_ONLY);
        request.setAccommodation(Accommodation.CAMPSITE);
        request.setActivityTags(List.of(ActivityTag.BEACH, ActivityTag.HIKING, ActivityTag.SNOW, ActivityTag.PHOTOGRAPHY));
        request.setSpecialNeeds(List.of(SpecialNeed.PREGNANCY, SpecialNeed.MENSTRUAL_CARE));

        assertDoesNotThrow(() -> service.validate(request));
    }

    @Test
    void rejectsBaggageModeOutsideAir() {
        PackingPlanServiceImpl service = service(null, null);
        GeneratePlanDTO request = request(Transportation.TRAIN, null);
        request.setBaggageMode(BaggageMode.CHECKED);

        assertThrows(BusinessException.class, () -> service.validate(request));
    }

    @Test
    void countsInfantsTowardsTravelersButNotAsGuardians() {
        PackingPlanServiceImpl service = service(null, null);
        GeneratePlanDTO full = request(Transportation.TRAIN, null);
        full.setInfantCount(19);
        assertDoesNotThrow(() -> service.validate(full));
        GeneratePlanDTO tooMany = request(Transportation.TRAIN, null);
        tooMany.setInfantCount(20);
        assertThrows(BusinessException.class, () -> service.validate(tooMany));
        GeneratePlanDTO infantsOnly = request(Transportation.TRAIN, null);
        infantsOnly.setAdultCount(0);
        infantsOnly.setInfantCount(1);
        assertThrows(BusinessException.class, () -> service.validate(infantsOnly));
    }

    @Test
    void rejectsPlanOwnedByAnotherUser() {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        PackingPlan plan = new PackingPlan();
        plan.setId(10L);
        plan.setUserId(2L);
        when(planMapper.selectById(10L)).thenReturn(plan);
        PackingPlanServiceImpl service = service(planMapper, mock(PackingItemMapper.class));

        assertThrows(BusinessException.class, () -> service.get(1L, 10L));
    }

    @ParameterizedTest
    @NullSource
    @EnumSource(value = ItemCategory.class, names = {"ID_CARD", "HAT", "GLASSES"})
    void savesGeneratedPlanAndItemsAsAiContent(ItemCategory category) {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        PackingItemMapper itemMapper = mock(PackingItemMapper.class);
        doAnswer(invocation -> {
            PackingPlan plan = invocation.getArgument(0);
            plan.setId(42L);
            return 1;
        }).when(planMapper).insert(any(PackingPlan.class));
        PackingPlanServiceImpl service = service(planMapper, itemMapper);

        AgentRecommendationDTO recommendation = recommendation(item("身份证"));
        recommendation.getItems().get(0).setCategory(category);
        recommendation.getItems().get(0).setRecommendationNote("每位成人1张，用于身份核验");

        PackingPlanVO plan = service.saveGenerated(1L, agentRequest(), recommendation, () -> false);

        assertEquals("42", plan.getId());
        ArgumentCaptor<PackingItem> saved = ArgumentCaptor.forClass(PackingItem.class);
        verify(itemMapper).insert(saved.capture());
        assertEquals(List.of("ALL"), saved.getValue().getAudience());
        assertEquals(category == null ? "OTHER" : category.name(), saved.getValue().getCategory());
        assertEquals("每位成人1张，用于身份核验", saved.getValue().getRecommendationNote());
    }

    @Test
    void savesTripContextAndOrdersInfantAudience() {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        PackingItemMapper itemMapper = mock(PackingItemMapper.class);
        PackingPlanServiceImpl service = service(planMapper, itemMapper);
        GeneratePlanDTO source = request(Transportation.AIR, null);
        source.setTripPurpose(TripPurpose.BUSINESS);
        source.setChildCount(1);
        source.setInfantCount(1);
        source.setBaggageMode(BaggageMode.CARRY_ON_ONLY);
        source.setAccommodation(Accommodation.RENTAL);
        GeneratedItemDTO generated = item("尿不湿");
        generated.setAudience(List.of(ItemAudience.INFANT, ItemAudience.ADULT));

        PackingPlanVO vo = service.saveGenerated(1L, AgentRequestDTO.from(source, UUID.randomUUID()), recommendation(generated), () -> false);

        ArgumentCaptor<PackingPlan> plan = ArgumentCaptor.forClass(PackingPlan.class);
        verify(planMapper).insert(plan.capture());
        assertEquals("BUSINESS", plan.getValue().getTripPurpose());
        assertEquals(1, plan.getValue().getInfantCount());
        assertEquals("CARRY_ON_ONLY", plan.getValue().getBaggageMode());
        assertEquals("RENTAL", plan.getValue().getAccommodation());
        assertEquals("CARRY_ON_ONLY", vo.getBaggageMode());
        assertEquals("101010100", plan.getValue().getDepartureLocationId());
        assertEquals("101310201", plan.getValue().getDestinationLocationId());
        // 推荐结果没有天气时存 NULL, 不再写空数组
        assertNull(plan.getValue().getWeather());
        ArgumentCaptor<PackingItem> saved = ArgumentCaptor.forClass(PackingItem.class);
        verify(itemMapper).insert(saved.capture());
        assertEquals(List.of("ADULT", "INFANT"), saved.getValue().getAudience());
    }

    @Test
    void savedPlanListsItemsInGeneratedOrderWithoutQueryingAgain() {
        PackingItemMapper itemMapper = mock(PackingItemMapper.class);
        PackingPlanServiceImpl service = service(mock(PackingPlanMapper.class), itemMapper);

        PackingPlanVO vo = service.saveGenerated(1L, agentRequest(), recommendation(item("身份证"), item("充电宝"), item("上衣")),
                () -> false);

        assertEquals(List.of("身份证", "充电宝", "上衣"), vo.getItems().stream().map(PackingItemVO::getName).toList());
        assertEquals(List.of(0, 1, 2), vo.getItems().stream().map(PackingItemVO::getSortOrder).toList());
        verify(itemMapper, never()).selectList(any());
    }

    static Stream<List<ItemAudience>> invalidAudiences() {
        return Stream.of(List.of(), List.of(ItemAudience.ELDERLY), List.of(ItemAudience.ADULT, ItemAudience.CHILD),
                List.of(ItemAudience.ALL, ItemAudience.ADULT), List.of(ItemAudience.INFANT));
    }

    @ParameterizedTest
    @NullSource
    @MethodSource("invalidAudiences")
    void rejectsInvalidGeneratedAudience(List<ItemAudience> audience) {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        PackingItemMapper itemMapper = mock(PackingItemMapper.class);
        PackingPlanServiceImpl service = service(planMapper, itemMapper);
        GeneratedItemDTO generated = item("上衣");
        generated.setAudience(audience);
        assertThrows(BusinessException.class, () -> service.saveGenerated(1L, agentRequest(), recommendation(generated), () -> false));
        verify(itemMapper, never()).insert(any(PackingItem.class));
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(ints = {0, 100})
    void rejectsInvalidGeneratedItemBeforeInsertingIt(Integer quantity) {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        PackingItemMapper itemMapper = mock(PackingItemMapper.class);
        doAnswer(invocation -> {
            PackingPlan plan = invocation.getArgument(0);
            plan.setId(42L);
            return 1;
        }).when(planMapper).insert(any(PackingPlan.class));
        PackingPlanServiceImpl service = service(planMapper, itemMapper);

        GeneratedItemDTO invalid = item("身份证");
        invalid.setQuantity(quantity);
        AgentRecommendationDTO recommendation = recommendation(invalid);

        assertThrows(BusinessException.class, () -> service.saveGenerated(1L, agentRequest(), recommendation, () -> false));
        verify(itemMapper, never()).insert(any(PackingItem.class));
    }

    @Test
    void cancelledSaveStopsBeforeCreatingPlan() {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        PackingPlanServiceImpl service = service(planMapper, mock(PackingItemMapper.class));

        assertThrows(IllegalStateException.class, () -> service.saveGenerated(
                1L, agentRequest(), new AgentRecommendationDTO(), () -> true));
        verify(planMapper, never()).insert(any(PackingPlan.class));
    }

    @Test
    void pageReturnsSummariesWithPersistedTotal() {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        Page<PackingPlan> result = new Page<>(1, 20);
        PackingPlan plan = new PackingPlan();
        plan.setId(42L);
        plan.setDestinationCityName("三亚");
        plan.setDepartureCityName("北京");
        PackingPlan emptyPlan = new PackingPlan();
        emptyPlan.setId(43L);
        result.setRecords(List.of(plan, emptyPlan));
        result.setTotal(7);
        doReturn(result).when(planMapper).selectPage(any(), any());
        PackingItemMapper itemMapper = mock(PackingItemMapper.class);
        PackingItem packed = new PackingItem();
        packed.setPlanId(42L);
        packed.setState("PACKED");
        PackingItem skipped = new PackingItem();
        skipped.setPlanId(42L);
        skipped.setState("SKIPPED");
        PackingItem pending = new PackingItem();
        pending.setPlanId(42L);
        pending.setState("TO_PACK");
        when(itemMapper.selectList(any())).thenReturn(List.of(packed, skipped, pending), List.of(packed, pending));
        PackingPlanServiceImpl service = service(planMapper, itemMapper);

        PageResult<PackingPlanSummaryVO> page = service.page(1L, 1, 20);

        assertEquals(7, page.getTotal());
        assertEquals(2, page.getItems().size());
        assertEquals(0, page.getItems().get(1).getTotalCount());
        assertEquals(0, page.getItems().get(1).getPackedCount());
        assertEquals(0, page.getItems().get(1).getSkippedCount());
        assertEquals("42", page.getItems().get(0).getId());
        assertEquals("三亚", page.getItems().get(0).getDestinationCityName());
        assertEquals("北京", page.getItems().get(0).getDepartureCityName());
        assertEquals(3, page.getItems().get(0).getTotalCount());
        assertEquals(1, page.getItems().get(0).getPackedCount());
        assertEquals(1, page.getItems().get(0).getSkippedCount());
        ArgumentCaptor<LambdaQueryWrapper<PackingPlan>> planQuery = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(planMapper).selectPage(any(), planQuery.capture());
        String planSqlSelect = planQuery.getValue().getSqlSelect();
        assertNotNull(planSqlSelect);
        assertTrue(planSqlSelect.contains("departure_city_name"), planSqlSelect);
        assertTrue(planSqlSelect.contains("destination_city_name"), planSqlSelect);
        assertTrue(planSqlSelect.contains("create_time"), planSqlSelect);
        assertFalse(planSqlSelect.contains("weather"), planSqlSelect);
        assertFalse(planSqlSelect.contains("compliance_notices"), planSqlSelect);
        assertFalse(planSqlSelect.contains("sources"), planSqlSelect);
        String planSql = planQuery.getValue().getSqlSegment();
        assertTrue(planSql.contains("create_time DESC"), planSql);
        assertTrue(planSql.contains("id DESC"), planSql);
        assertEquals(List.of(1L), List.copyOf(planQuery.getValue().getParamNameValuePairs().values()));
        ArgumentCaptor<LambdaQueryWrapper<PackingItem>> itemQuery = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(itemMapper).selectList(itemQuery.capture());
        itemQuery.getValue().getSqlSegment();
        assertEquals(Set.of(42L, 43L), Set.copyOf(itemQuery.getValue().getParamNameValuePairs().values()));
        PageResult<PackingPlanSummaryVO> refreshed = service.page(1L, 1, 20);
        assertEquals(2, refreshed.getItems().get(0).getTotalCount());
        assertEquals(0, refreshed.getItems().get(0).getSkippedCount());
    }

    @Test
    void emptyPageDoesNotQueryItems() {
        PackingPlanMapper planMapper = mock(PackingPlanMapper.class);
        PackingItemMapper itemMapper = mock(PackingItemMapper.class);
        doReturn(new Page<PackingPlan>(1, 20)).when(planMapper).selectPage(any(), any());
        assertEquals(0, service(planMapper, itemMapper).page(1L, 1, 20).getItems().size());
        verify(itemMapper, never()).selectList(any());
    }

    /**
     * 构造被测服务, 通过反射注入父类 Mapper
     */
    private PackingPlanServiceImpl service(PackingPlanMapper planMapper, PackingItemMapper itemMapper) {
        PackingPlanServiceImpl service = new PackingPlanServiceImpl(itemMapper, objectMapper);
        if (planMapper != null) {
            ReflectionTestUtils.setField(service, "baseMapper", planMapper);
        }
        return service;
    }

    /**
     * 构造指定名称的合法清单项
     */
    private GeneratedItemDTO item(String name) {
        GeneratedItemDTO item = new GeneratedItemDTO();
        item.setSection(SectionType.ESSENTIAL_CARRY);
        item.setName(name);
        item.setQuantity(1);
        item.setAudience(List.of(ItemAudience.ADULT));
        return item;
    }

    /**
     * 构造携带给定清单项的推荐结果
     */
    private AgentRecommendationDTO recommendation(GeneratedItemDTO... items) {
        AgentRecommendationDTO recommendation = new AgentRecommendationDTO();
        recommendation.setItems(List.of(items));
        return recommendation;
    }

    /**
     * 构造指定交通方式与航司的合法请求
     */
    private GeneratePlanDTO request(Transportation transportation, Airline airline) {
        GeneratePlanDTO request = new GeneratePlanDTO();
        request.setDepartureCity(city("110000", "北京", "101010100"));
        request.setDestinationCity(city("460200", "三亚", "101310201"));
        request.setTripPurpose(TripPurpose.TOURISM);
        request.setAdultCount(1);
        request.setChildCount(0);
        request.setInfantCount(0);
        request.setElderlyCount(0);
        request.setStartDate(LocalDate.now().plusDays(1));
        request.setTravelDays(5);
        request.setTransportation(transportation);
        request.setAirline(airline);
        request.setActivityTags(List.of(ActivityTag.BEACH));
        request.setSpecialNeeds(List.of());
        return request;
    }

    /**
     * 构造合法 Agent 请求
     */
    private AgentRequestDTO agentRequest() {
        return AgentRequestDTO.from(request(Transportation.AIR, Airline.AIR_CHINA), UUID.randomUUID());
    }

    /**
     * 构造指定编码、名称与和风城市标识的城市信息
     */
    private CityInfoDTO city(String code, String name, String locationId) {
        CityInfoDTO city = new CityInfoDTO();
        city.setCode(code);
        city.setName(name);
        city.setLocationId(locationId);
        return city;
    }
}
