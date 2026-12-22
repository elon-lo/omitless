package com.yu.omitless.assistant.service.impl;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.yu.omitless.assistant.domain.entity.AssistantTurn;
import com.yu.omitless.assistant.mapper.AssistantTurnMapper;
import com.yu.omitless.assistant.properties.AssistantProperties;
import com.yu.omitless.common.enums.ErrorCodeEnum;
import com.yu.omitless.common.exception.BusinessException;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
 * 验证助手每日额度统计
 *
 * @author elonlo
 * @since 0.1.0
 */
class AssistantTurnServiceImplTest {
    /**
     * 对话记录数据替身
     */
    private final AssistantTurnMapper mapper = mock(AssistantTurnMapper.class);
    /**
     * 额度配置, 默认用户每日 30 次、全站每日 300 次
     */
    private final AssistantProperties properties = new AssistantProperties();
    /**
     * 被测服务
     */
    private final AssistantTurnServiceImpl service = new AssistantTurnServiceImpl(properties);

    @BeforeEach
    void setUp() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), AssistantTurn.class);
        ReflectionTestUtils.setField(service, "baseMapper", mapper);
    }

    @Test
    void everyTurnOfTheBeijingDayCountsRegardlessOfStatus() {
        when(mapper.selectCount(any())).thenReturn(0L);
        service.start(1L, 2L, UUID.randomUUID());

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<AssistantTurn>> query = ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper, times(2)).selectCount(query.capture());
        for (LambdaQueryWrapper<AssistantTurn> wrapper : query.getAllValues()) {
            assertFalse(wrapper.getSqlSegment().contains("status"), wrapper.getSqlSegment());
        }
        assertTrue(query.getAllValues().get(0).getSqlSegment().contains("user_id ="));
        assertFalse(query.getAllValues().get(1).getSqlSegment().contains("user_id"));
        OffsetDateTime start = query.getValue().getParamNameValuePairs().values().stream()
                .filter(OffsetDateTime.class::isInstance).map(OffsetDateTime.class::cast).findFirst().orElseThrow();
        ZoneId beijing = ZoneId.of("Asia/Shanghai");
        assertEquals(OffsetDateTime.now(beijing).toLocalDate().atStartOfDay(beijing).toInstant(), start.toInstant());
    }

    @Test
    void rejectsOnceTheUserOrSiteLimitIsReached() {
        when(mapper.selectCount(any())).thenReturn(30L);
        BusinessException user = assertThrows(BusinessException.class, () -> service.start(1L, 2L, UUID.randomUUID()));
        assertEquals(ErrorCodeEnum.USER_RATE_LIMITED, user.getErrorCode());
        assertEquals("今日助手次数已达上限，请明天再试", user.getUserTip());

        when(mapper.selectCount(any())).thenReturn(29L, 300L);
        BusinessException site = assertThrows(BusinessException.class, () -> service.start(1L, 2L, UUID.randomUUID()));
        assertEquals("今日全站助手名额已满，请明天再试", site.getUserTip());
        verify(mapper, never()).insert(any(AssistantTurn.class));
    }

    @Test
    void zeroSiteLimitMeansUnlimited() {
        properties.setGlobalDailyLimit(0);
        when(mapper.selectCount(any())).thenReturn(0L);

        service.start(1L, 2L, UUID.randomUUID());

        verify(mapper, times(1)).selectCount(any());
    }

    @Test
    void startRecordsAnInProgressTurnAndRejectsReplays() {
        when(mapper.selectCount(any())).thenReturn(0L);
        UUID requestId = UUID.randomUUID();

        service.start(1L, 2L, requestId);

        ArgumentCaptor<AssistantTurn> turn = ArgumentCaptor.forClass(AssistantTurn.class);
        verify(mapper).insert(turn.capture());
        assertEquals(1L, turn.getValue().getUserId());
        assertEquals(2L, turn.getValue().getPlanId());
        assertEquals(requestId.toString(), turn.getValue().getRequestId());
        assertEquals("IN_PROGRESS", turn.getValue().getStatus());

        doThrow(new DuplicateKeyException("uk_assistant_turn_request_id")).when(mapper).insert(any(AssistantTurn.class));
        BusinessException replay = assertThrows(BusinessException.class, () -> service.start(1L, 2L, requestId));
        assertEquals(ErrorCodeEnum.USER_REQUEST_INVALID, replay.getErrorCode());
        assertEquals("请求已提交过，请刷新页面后重试", replay.getUserTip());
    }

    @Test
    void finishStampsTheEndTime() {
        AssistantTurn turn = new AssistantTurn();
        turn.setId(7L);
        turn.setStatus("SUCCEEDED");

        service.finish(turn);

        verify(mapper).updateById(turn);
        assertNotNull(turn.getFinishTime());
    }
}
