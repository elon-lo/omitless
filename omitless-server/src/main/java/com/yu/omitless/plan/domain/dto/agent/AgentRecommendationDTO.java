package com.yu.omitless.plan.domain.dto.agent;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.io.Serializable;
import java.util.ArrayList;
import java.util.List;

/**
 * Agent 返回的推荐结果
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class AgentRecommendationDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 生成的清单项列表, 落库前逐条校验
     */
    private List<GeneratedItemDTO> items = new ArrayList<>();

    /**
     * 合规提示列表, 每条附官方引用
     */
    private List<GeneratedNoticeDTO> complianceNotices = new ArrayList<>();

    /**
     * 打包建议 JSON 字符串数组
     */
    private JsonNode packingTips;

    /**
     * 目的地天气快照 JSON, 为 WeatherContext v3 结构（逐日预报 daily 与预警 alerts）
     */
    private JsonNode weather;

    /**
     * 生成计划所依据的官方知识来源 JSON 数组
     */
    private JsonNode sources;

    /**
     * 降级码 JSON 数组, 空数组表示无降级
     */
    private JsonNode degradationCodes;

    /**
     * 生成元数据 JSON 对象, 包含模型与耗时
     */
    private JsonNode generationMeta;
}
