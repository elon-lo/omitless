package com.yu.omitless.generation.service;

import com.yu.omitless.generation.enums.GenerationAttemptStatus;

import java.util.UUID;

/**
 * 生成尝试记录与每日额度
 *
 * @author elonlo
 * @since 0.1.0
 */
public interface GenerationAttemptService {

    /**
     * 检查用户与全站当日额度, 通过后登记一次进行中的尝试
     *
     * @param userId 用户 ID
     * @param requestId 请求 ID
     * @return 尝试记录 ID
     */
    Long start(Long userId, UUID requestId);

    /**
     * 记录尝试的结束状态
     *
     * @param attemptId 尝试记录 ID
     * @param status 结束状态
     * @param errorCode 失败原因, 成功时为空
     * @param planId 成功时保存的计划 ID
     */
    void finish(Long attemptId, GenerationAttemptStatus status, String errorCode, Long planId);
}
