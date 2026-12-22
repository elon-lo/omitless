package com.yu.omitless.generation.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import com.yu.omitless.generation.domain.entity.GenerationAttempt;
import com.yu.omitless.generation.enums.GenerationAttemptStatus;
import com.yu.omitless.generation.mapper.GenerationAttemptMapper;
import com.yu.omitless.generation.properties.GenerationProperties;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 验证生成每日额度统计
 *
 * @author elonlo
 * @since 0.1.0
 */
class GenerationAttemptServiceImplTest {
    /**
     * 尝试记录数据替身
     */
    private final GenerationAttemptMapper mapper = mock(GenerationAttemptMapper.class);
    /**
     * 额度配置, 默认用户每日 10 次、全站每日 100 次
     */
    private final GenerationProperties properties = new GenerationProperties();
    /**
     * 被测服务
     */
    private final GenerationAttemptServiceImpl service = new GenerationAttemptServiceImpl(properties);

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), GenerationAttempt.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    void cancelledAndFailedAttemptsCountTowardTheDailyLimit() {
        when(mapper.selectCount(any())).thenReturn(0L);
        service.start(1L, UUID.randomUUID());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<GenerationAttempt>> query = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper, times(2)).selectCount(query.capture());
        for (LambdaQueryWrapper<GenerationAttempt> wrapper : query.getAllValues()) {
            String sql = wrapper.getSqlSegment();
            // 状态条件只有一条: 排除 AGENT_UNAVAILABLE, 取消、失败、进行中、成功都计入
            assertEquals(1, sql.split("status").length - 1, sql);
            assertTrue(sql.contains("status <>"), sql);
            assertTrue(wrapper.getParamNameValuePairs().containsValue(GenerationAttemptStatus.AGENT_UNAVAILABLE.name()));
        }
        assertTrue(query.getAllValues().get(0).getSqlSegment().contains("user_id ="));
    }

    @Test
    void dailyWindowStartsAtBeijingMidnight() {
        when(mapper.selectCount(any())).thenReturn(0L);
        service.start(1L, UUID.randomUUID());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<GenerationAttempt>> query = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper, times(2)).selectCount(query.capture());
        // 条件参数在生成 SQL 片段时才填入
        query.getValue().getSqlSegment();
        OffsetDateTime start = query.getValue().getParamNameValuePairs().values().stream()
                .filter(OffsetDateTime.class::isInstance).map(OffsetDateTime.class::cast).findFirst().orElseThrow();
        ZoneId beijing = ZoneId.of("Asia/Shanghai");
        assertEquals(OffsetDateTime.now(beijing).toLocalDate().atStartOfDay(beijing).toInstant(), start.toInstant());
    }

    @Test
    void rejectsOnceTheUserOrSiteLimitIsReached() {
        when(mapper.selectCount(any())).thenReturn(10L);
        BusinessException user = assertThrows(BusinessException.class, () -> service.start(1L, UUID.randomUUID()));
        assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, user.getErrorCode());
        assertEquals("今日生成次数已达上限，请明天再试", user.getUserTip());

        when(mapper.selectCount(any())).thenReturn(9L, 100L);
        BusinessException site = assertThrows(BusinessException.class, () -> service.start(1L, UUID.randomUUID()));
        assertEquals("今日全站生成名额已满，请明天再试", site.getUserTip());
        verify(mapper, never()).insert(any(GenerationAttempt.class));
    }

    @Test
    void zeroSiteLimitMeansUnlimited() {
        properties.setGlobalDailyLimit(0);
        when(mapper.selectCount(any())).thenReturn(0L);

        service.start(1L, UUID.randomUUID());

        verify(mapper, times(1)).selectCount(any());
    }

    @Test
    void startRecordsAnInProgressAttempt() {
        when(mapper.selectCount(any())).thenReturn(0L);
        UUID requestId = UUID.randomUUID();

        service.start(1L, requestId);

        ArgumentCaptor<GenerationAttempt> attempt = ArgumentCaptor.forClass(GenerationAttempt.class);
        verify(mapper).insert(attempt.capture());
        assertEquals(1L, attempt.getValue().getUserId());
        assertEquals(requestId.toString(), attempt.getValue().getRequestId());
        assertEquals(GenerationAttemptStatus.IN_PROGRESS.name(), attempt.getValue().getStatus());
    }

    @Test
    void replayedRequestIdIsRejected() {
        when(mapper.selectCount(any())).thenReturn(0L);
        doThrow(new DuplicateKeyException("uk_generation_attempt_request_id")).when(mapper).insert(any(GenerationAttempt.class));

        BusinessException error = assertThrows(BusinessException.class, () -> service.start(1L, UUID.randomUUID()));

        assertEquals(ErrorCodeEnum.USER_REQUEST_INVALID, error.getErrorCode());
        assertEquals("请求已提交过，请刷新页面后重试", error.getUserTip());
    }

    @Test
    void finishRecordsStatusCodePlanAndEndTime() {
        service.finish(7L, GenerationAttemptStatus.FAILED, "TIMEOUT", null);
        service.finish(8L, GenerationAttemptStatus.SUCCEEDED, null, 42L);

        ArgumentCaptor<GenerationAttempt> updates = ArgumentCaptor.forClass(GenerationAttempt.class);
        verify(mapper, times(2)).updateById(updates.capture());
        List<GenerationAttempt> values = updates.getAllValues();
        assertEquals("FAILED", values.get(0).getStatus());
        assertEquals("TIMEOUT", values.get(0).getErrorCode());
        assertEquals(42L, values.get(1).getPlanId());
        assertNotNull(values.get(1).getFinishTime());
    }
}
