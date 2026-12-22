package com.yu.omitless.city.service;

import com.yu.omitless.city.domain.vo.GeoCityVO;
import com.yu.omitless.plan.domain.dto.agent.AgentRequestDTO;

import java.util.List;

/**
 * 城市查询与生成请求的可信地理信息补全
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface GeoCityService {

    /**
     * 查询全部可选城市
     * @return 按省市排序的城市选项
     */
    List<GeoCityVO> listCities();

    /**
     * 校验城市并使用数据库名称与坐标补全请求
     * @param request 待发送到 Agent 的请求
     */
    void resolveCities(AgentRequestDTO request);
}
