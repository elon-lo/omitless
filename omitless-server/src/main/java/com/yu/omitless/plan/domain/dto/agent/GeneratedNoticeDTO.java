package com.yu.omitless.plan.domain.dto.agent;

import com.fasterxml.jackson.databind.JsonNode;
import lombok.Data;

import java.io.Serializable;

/**
 * Agent 生成的合规提示条目
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class GeneratedNoticeDTO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 提醒标题, 按检查主题概括, 不超过 30 字
     */
    private String title;

    /**
     * 提示文本, 必填, 不超过 500 字
     */
    private String text;

    /**
     * 引用来源 JSON 数组, 支撑该条提示的官方依据
     */
    private JsonNode citations;

    /**
     * 是否通过原文数字核对; false 表示模型写的摘要未通过核对, 正文已换成查看原文的固定文案,
     * 页面直接展示所引原文. 早期计划没有该字段, 视为通过
     */
    private Boolean verified;
}
