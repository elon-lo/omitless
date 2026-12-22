package com.yu.omitless.assistant.properties;

import com.yu.omitless.plan.domain.dto.ApplyChangesDTO;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import lombok.Data;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.validation.annotation.Validated;

/**
 * 清单助手配置项
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@Component
@Validated
@ConfigurationProperties(prefix = AssistantProperties.PREFIX)
public class AssistantProperties {

    /**
     * 配置前缀
     */
    public static final String PREFIX = "omitless.assistant";

    /**
     * extraBody 留空时的默认值: 关闭 DeepSeek 思考, 和 Python 那边一致
     */
    public static final String DEFAULT_EXTRA_BODY = "{\"thinking\":{\"type\":\"disabled\"}}";

    /**
     * 助手开关, 关了就不创建模型 Bean, 接口返回未启用, 其余功能不受影响
     */
    private boolean enabled = true;

    /**
     * 模型 API Key, 开了助手就必填
     */
    private String apiKey;

    /**
     * OpenAI 兼容接口地址
     */
    private String baseUrl = "https://api.deepseek.com";

    /**
     * 模型名称
     */
    private String model = "deepseek-flash";

    /**
     * 合进请求体的厂商专有参数, JSON 对象; 留空用 DEFAULT_EXTRA_BODY, 填 {} 什么都不加;
     * 别在这里开思考, 助手只在关闭思考时评测过
     */
    private String extraBody;

    /**
     * 单次模型请求超时, 秒; 一轮最多发 maxToolRounds + 1 次请求, 最坏 4 × 30 = 120 秒,
     * 要小于 nginx 的 135 秒读超时, 否则浏览器拿到 504; 改这里或轮数时重新算一遍
     */
    @Min(1)
    private int timeoutSeconds = 30;

    /**
     * 一轮里带工具调用的回复上限, 超过就失败; 评测里最多用到 1 次, 被拒后改正要 2 次, 留 1 次余量
     */
    @Min(1)
    private int maxToolRounds = 3;

    /**
     * 一轮最多采纳几条提议, 不能超过批量应用接口的上限
     */
    @Min(1)
    @Max(ApplyChangesDTO.MAX_CHANGES)
    private int maxProposals = 20;

    /**
     * 单用户每天的助手次数, 按北京时间算
     */
    @Min(1)
    private int userDailyLimit = 30;

    /**
     * 全站每天的助手次数, 按北京时间算, 0 不限
     */
    @Min(0)
    private int globalDailyLimit = 300;

    /**
     * 每个会话保留最近几条消息, 工具请求和结果也算
     */
    @Min(2)
    private int memoryMessages = 40;

    /**
     * 会话多久没用就丢掉记忆, 分钟
     */
    @Min(1)
    private int memoryExpireMinutes = 30;

    /**
     * 开了助手就必须有 Key, 启动时就报错; 关了不要求, 所以不能直接在 apiKey 上标 NotBlank
     */
    @AssertTrue(message = "启用清单助手时必须配置 " + PREFIX + ".api-key，不需要助手时设置 "
        + PREFIX + ".enabled=false (环境变量 OMITLESS_ASSISTANT_ENABLED=false)")
    public boolean isApiKeyPresentWhenEnabled() {
        return !enabled || StringUtils.hasText(apiKey);
    }
}
