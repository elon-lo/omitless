package com.yu.omitless.generation.service.impl;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.extension.service.impl.ServiceImpl;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.generation.domain.entity.GenerationAttempt;
import com.yu.omitless.generation.enums.GenerationAttemptStatus;
import com.yu.omitless.generation.mapper.GenerationAttemptMapper;
import com.yu.omitless.generation.properties.GenerationProperties;
import com.yu.omitless.generation.service.GenerationAttemptService;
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
 * 生成尝试记录与每日额度统计
 *
 * @author elonlo
 * @since 0.1.0
 */
@Service
public class GenerationAttemptServiceImpl extends ServiceImpl<GenerationAttemptMapper, GenerationAttempt>
        implements GenerationAttemptService {
    private static final Logger log = LoggerFactory.getLogger(GenerationAttemptServiceImpl.class);

    /**
     * 每日额度的统计时区, 按北京时间自然日计算
     */
    private static final ZoneId BUSINESS_ZONE = ZoneId.of("Asia/Shanghai");

    private final GenerationProperties properties;

    public GenerationAttemptServiceImpl(GenerationProperties properties) {
        this.properties = properties;
    }

    /**
     * 检查额度并登记尝试; 检查与写入之间没有数据库锁, 调用方须串行调用, 否则并发请求可能同时通过检查
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public Long start(Long userId, UUID requestId) {
        if (baseMapper.selectCount(countedToday().eq(GenerationAttempt::getUserId, userId)) >= properties.getUserDailyLimit()) {
            log.info("生成请求被限流 reason=USER_DAILY");
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "今日生成次数已达上限，请明天再试");
        }
        if (properties.getGlobalDailyLimit() > 0
                && baseMapper.selectCount(countedToday()) >= properties.getGlobalDailyLimit()) {
            log.info("生成请求被限流 reason=GLOBAL_DAILY");
            throw new BusinessException(ErrorCodeEnum.USER_RATE_LIMITED, "今日全站生成名额已满，请明天再试");
        }
        GenerationAttempt attempt = new GenerationAttempt();
        attempt.setUserId(userId);
        attempt.setRequestId(requestId.toString());
        attempt.setStatus(GenerationAttemptStatus.IN_PROGRESS.name());
        try {
            baseMapper.insert(attempt);
        } catch (DuplicateKeyException error) {
            // 每次生成由前端新建 UUID, 撞上 request_id 唯一约束说明请求被重放
            throw new BusinessException(ErrorCodeEnum.USER_REQUEST_INVALID, "请求已提交过，请刷新页面后重试");
        }
        return attempt.getId();
    }

    /**
     * {@inheritDoc}
     */
    @Override
    @Transactional(rollbackFor = Exception.class)
    public void finish(Long attemptId, GenerationAttemptStatus status, String errorCode, Long planId) {
        GenerationAttempt attempt = new GenerationAttempt();
        attempt.setId(attemptId);
        attempt.setStatus(status.name());
        attempt.setErrorCode(errorCode);
        attempt.setPlanId(planId);
        attempt.setFinishTime(OffsetDateTime.now(ZoneOffset.UTC));
        baseMapper.updateById(attempt);
    }

    /**
     * 今天计入额度的尝试, 时间窗口为北京时间当天零点起
     */
    private LambdaQueryWrapper<GenerationAttempt> countedToday() {
        OffsetDateTime start = LocalDate.now(BUSINESS_ZONE).atStartOfDay(BUSINESS_ZONE).toOffsetDateTime();
        return new LambdaQueryWrapper<GenerationAttempt>()
                .ge(GenerationAttempt::getCreateTime, start)
                .ne(GenerationAttempt::getStatus, GenerationAttemptStatus.AGENT_UNAVAILABLE.name());
    }
}
