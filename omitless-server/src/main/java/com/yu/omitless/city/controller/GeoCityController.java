package com.yu.omitless.city.controller;

import com.yu.omitless.city.domain.vo.GeoCityVO;
import com.yu.omitless.city.service.GeoCityService;
import com.yu.omitless.common.result.Result;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpHeaders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * 城市选择接口
 *
 * @author elonlo
 * @since 0.1.0
 */
@RestController
@RequestMapping("/api/cities")
public class GeoCityController {

    /**
     * 城市列表响应的 HTTP 缓存头
     */
    private static final String CITY_CACHE_CONTROL = "public, max-age=86400";

    private final GeoCityService cityService;

    public GeoCityController(GeoCityService cityService) {
        this.cityService = cityService;
    }

    /**
     * 返回数据库中所有可选城市
     */
    @GetMapping
    public Result<List<GeoCityVO>> list(HttpServletResponse response) {
        response.setHeader(HttpHeaders.CACHE_CONTROL, CITY_CACHE_CONTROL);
        return Result.success(cityService.listCities());
    }
}
