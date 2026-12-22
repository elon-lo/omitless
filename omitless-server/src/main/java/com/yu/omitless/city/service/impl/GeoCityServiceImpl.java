package com.yu.omitless.city.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yu.omitless.city.domain.entity.GeoCity;
import com.yu.omitless.city.domain.vo.GeoCityVO;
import com.yu.omitless.city.mapper.GeoCityMapper;
import com.yu.omitless.city.service.GeoCityService;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.plan.domain.dto.CityInfoDTO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Objects;

/**
 * 从城市表解析出行地点, 避免信任浏览器提供的名称和坐标
 *
 * @author elonlo
 * @since 0.1.0
 */
@Service
public class GeoCityServiceImpl extends ServiceImpl<GeoCityMapper, GeoCity> implements GeoCityService {

    private static final Logger log = LoggerFactory.getLogger(GeoCityServiceImpl.class);

    /**
     * 串行化城市列表首次加载, 避免冷启动并发穿透到数据库
     */
    private final Object cacheLock = new Object();

    /**
     * 静态城市列表只读缓存, 首次查询加载后常驻内存
     */
    private volatile List<GeoCityVO> cachedCities;

    /**
     * 查询全部可选城市
     */
    @Override
    public List<GeoCityVO> listCities() {
        List<GeoCityVO> cached = cachedCities;
        if (cached != null) {
            return cached;
        }
        synchronized (cacheLock) {
            if (cachedCities != null) {
                return cachedCities;
            }
            List<GeoCityVO> loaded = list(new LambdaQueryWrapper<GeoCity>()
                .orderByAsc(GeoCity::getProvinceName, GeoCity::getPrefectureName, GeoCity::getLocationId))
                .stream().map(city -> {
                    GeoCityVO result = new GeoCityVO();
                    result.setCode(city.getAdCode());
                    result.setName(city.getNameZh());
                    result.setLocationId(city.getLocationId());
                    result.setProvinceName(city.getProvinceName());
                    result.setPrefectureName(city.getPrefectureName());
                    return result;
                }).toList();
            if (!loaded.isEmpty()) {
                cachedCities = loaded;
            }
            return loaded;
        }
    }

    /**
     * 校验城市并使用数据库名称与坐标补全请求
     */
    @Override
    public void resolveCities(AgentRequestDTO request) {
        GeoCity departure = resolve(request.getDepartureCity(), "DEPARTURE");
        GeoCity destination = resolve(request.getDestinationCity(), "DESTINATION");
        if (Objects.equals(departure.getLocationId(), destination.getLocationId())) {
            log.info("城市校验拒绝 reason=SAME_CITY locationId={}", departure.getLocationId());
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "出发城市和目的地不能相同");
        }
        request.setDepartureCity(toCityInfo(departure));
        request.setDestinationCity(toCityInfo(destination));
        request.setDestinationLatitude(destination.getLatitude());
        request.setDestinationLongitude(destination.getLongitude());
    }

    /**
     * 按和风城市标识查库, 部分地区行政区划代码重复, 不能用编码定位城市, location_id 有唯一约束
     */
    private GeoCity resolve(CityInfoDTO city, String role) {
        GeoCity resolved = baseMapper.selectOne(new LambdaQueryWrapper<GeoCity>().eq(GeoCity::getLocationId, city.getLocationId()));
        if (resolved == null) {
            log.info("城市校验拒绝 reason=NOT_FOUND role={} locationId={}", role, city.getLocationId());
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "城市不存在，请重新选择城市");
        }
        return resolved;
    }

    /**
     * 创建经数据库确认的城市信息
     */
    private CityInfoDTO toCityInfo(GeoCity city) {
        CityInfoDTO result = new CityInfoDTO();
        result.setCode(city.getAdCode());
        result.setName(city.getNameZh());
        result.setLocationId(city.getLocationId());
        return result;
    }
}
