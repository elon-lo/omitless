package com.yu.omitless.city.service.impl;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yu.omitless.city.domain.entity.GeoCity;
import com.yu.omitless.city.mapper.GeoCityMapper;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.plan.domain.dto.CityInfoDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.slf4j.LoggerFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * 验证数据库坐标补全、同码地区区分和无效城市拒绝
 *
 * @author elonlo
 * @since 0.1.0
 */
class GeoCityServiceImplTest {
    /**
     * 城市服务日志输出
     */
    private final Logger logger = (Logger) LoggerFactory.getLogger(GeoCityServiceImpl.class);
    /**
     * 捕获拒绝原因
     */
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();

    @AfterEach
    void cleanupLogs() {
        logger.detachAppender(logs);
        logs.stop();
    }

    /**
     * 城市数据替身
     */
    private final GeoCityMapper mapper = mock(GeoCityMapper.class);
    /**
     * 被测服务
     */
    private final GeoCityServiceImpl service = new GeoCityServiceImpl();

    @BeforeEach
    void setup() {
        logs.start();
        logger.addAppender(logs);
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), GeoCity.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    void resolvesCoordinatesAndNamesFromDatabaseForSameAdministrativeCode() {
        GeoCity departure = city("101320101", "台北", "121.5654", "25.0330");
        GeoCity destination = city("101340201", "高雄", "120.3014", "22.6273");
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(departure, destination);
        AgentRequestDTO request = request();

        service.resolveCities(request);

        assertEquals("高雄", request.getDestinationCity().getName());
        assertEquals(destination.getLongitude(), request.getDestinationLongitude());
        assertEquals(destination.getLatitude(), request.getDestinationLatitude());
        verify(mapper, times(2)).selectOne(argThat((Wrapper<GeoCity> query) -> query.getSqlSegment().contains("location_id")));
    }

    @Test
    void rejectsUnknownCity() {
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(null);
        assertThrows(BusinessException.class, () -> service.resolveCities(request()));
        assertEquals(1, logs.list.size());
        assertTrue(logs.list.get(0).getFormattedMessage().contains("reason=NOT_FOUND role=DEPARTURE"));
    }

    @Test
    void rejectsSameResolvedCity() {
        when(mapper.selectOne(any(Wrapper.class))).thenReturn(city("a", "台北", "121", "25"));
        assertThrows(BusinessException.class, () -> service.resolveCities(request()));
    }

    @Test
    void returnsCityOptionsWithoutCoordinates() {
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(city("a", "台北", "121", "25")));
        var options = service.listCities();
        assertEquals("a", options.get(0).getLocationId());
        assertEquals("710000", options.get(0).getCode());
        assertEquals("台北", options.get(0).getName());
    }

    @Test
    void cachesCityListAfterFirstDatabaseQuery() {
        when(mapper.selectList(any(Wrapper.class))).thenReturn(List.of(city("a", "台北", "121", "25")));

        var first = service.listCities();
        var second = service.listCities();

        assertSame(first, second);
        verify(mapper, times(1)).selectList(any(Wrapper.class));
    }

    /**
     * 创建同码不同城、名称待校正的请求
     */
    private AgentRequestDTO request() {
        AgentRequestDTO request = new AgentRequestDTO();
        request.setRequestId(UUID.randomUUID());
        CityInfoDTO departure = new CityInfoDTO();
        departure.setCode("710000");
        departure.setName("前端名称");
        departure.setLocationId("101320101");
        CityInfoDTO destination = new CityInfoDTO();
        destination.setCode("710000");
        destination.setName("另一名称");
        destination.setLocationId("101340201");
        request.setDepartureCity(departure);
        request.setDestinationCity(destination);
        return request;
    }

    /**
     * 创建城市数据库记录
     */
    private GeoCity city(String locationId, String name, String longitude, String latitude) {
        GeoCity city = new GeoCity();
        city.setAdCode("710000");
        city.setLocationId(locationId);
        city.setNameZh(name);
        city.setLongitude(new BigDecimal(longitude));
        city.setLatitude(new BigDecimal(latitude));
        return city;
    }
}
