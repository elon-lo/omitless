package com.yu.omitless.assistant.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yu.omitless.assistant.domain.entity.AssistantTurn;
import com.yu.omitless.assistant.enums.AssistantTurnStatus;
import com.yu.omitless.assistant.mapper.AssistantTurnMapper;
import com.yu.omitless.assistant.properties.AssistantProperties;
import com.yu.omitless.assistant.service.AssistantTurnService;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

/**
 * 清单助手对话记录服务实现
 *
 * @author elonlo
 * @since 0.1.0
 */
@Service
public class AssistantTurnServiceImpl extends ServiceImpl<AssistantTurnMapper, AssistantTurn>
    implements AssistantTurnService {
    private static final Logger log = LoggerFactory.getLogger(AssistantTurnServiceImpl.class);

    /**
     * 按北京时间算自然日
     */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final AssistantProperties properties;

    public AssistantTurnServiceImpl(AssistantProperties properties) {
        this.properties = properties;
    }

    /**
     * 检查额度并登记本轮; 检查和写入之间没有锁, 调用方要串行调
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long start(Long userId, Long planId, UUID requestId) {
        if (baseMapper.selectCount(countedToday().eq(AssistantTurn::getUserId, userId)) >= properties.getUserDailyLimit()) {
            log.info("助手请求被限流 reason=USER_DAILY");
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "今日助手次数已达上限，请明天再试");
        }
        if (properties.getGlobalDailyLimit() > 0
            && baseMapper.selectCount(countedToday()) >= properties.getGlobalDailyLimit()) {
            log.info("助手请求被限流 reason=GLOBAL_DAILY");
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "今日全站助手名额已满，请明天再试");
        }
        AssistantTurn turn = new AssistantTurn();
        turn.setUserId(userId);
        turn.setPlanId(planId);
        turn.setRequestId(requestId.toString());
        turn.setStatus(AssistantTurnStatus.IN_PROGRESS.name());
        try {
            baseMapper.insert(turn);
        } catch (DuplicateKeyException error) {
            // 每条消息前端都新建 UUID, 撞上唯一约束说明请求被重放
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "请求已提交过，请刷新页面后重试");
        }
        return turn.getId();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void finish(AssistantTurn turn) {
        turn.setFinishTime(OffsetDateTime.now(ZoneOffset.UTC));
        baseMapper.updateById(turn);
    }

    /**
     * 今天的全部对话, 不分状态, 从北京时间零点起算
     */
    private LambdaQueryWrapper<AssistantTurn> countedToday() {
        OffsetDateTime start = LocalDate.now(BUSINESS_ZONE).atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        return new LambdaQueryWrapper<AssistantTurn>().ge(AssistantTurn::getCreateTime, start);
    }
}
