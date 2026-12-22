package com.yu.omitless.plan.domain.dto.agent;

import com.yu.omitless.plan.domain.dto.GeneratePlanDTO;
import lombok.Data;
import lombok.EqualsAndHashCode;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Java 传给 Python 的已校验生成请求
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
@EqualsAndHashCode(callSuper = true)
public class AgentRequestDTO extends GeneratePlanDTO {

    private static final long serialVersionUID = 1L;

    /**
     * 请求关联 ID, 由调用方提供并经 Java 校验, 用于日志与 SSE 链路追踪
     */
    private UUID requestId;

    /**
     * 数据库中的目的地纬度
     */
    private BigDecimal destinationLatitude;

    /**
     * 数据库中的目的地经度
     */
    private BigDecimal destinationLongitude;

    /**
     * 从前端生成入参与请求 ID 构建 Agent 请求对象
     */
    public static AgentRequestDTO from(GeneratePlanDTO dto, UUID requestId) {
        AgentRequestDTO request = new AgentRequestDTO();
        request.setRequestId(requestId);
        request.setDepartureCity(dto.getDepartureCity());
        request.setDestinationCity(dto.getDestinationCity());
        request.setTripPurpose(dto.getTripPurpose());
        request.setAdultCount(dto.getAdultCount());
        request.setChildCount(dto.getChildCount());
        request.setInfantCount(dto.getInfantCount());
        request.setElderlyCount(dto.getElderlyCount());
        request.setStartDate(dto.getStartDate());
        request.setTravelDays(dto.getTravelDays());
        request.setTransportation(dto.getTransportation());
        request.setAirline(dto.getAirline());
        request.setBaggageMode(dto.getBaggageMode());
        request.setAccommodation(dto.getAccommodation());
        request.setActivityTags(dto.getActivityTags());
        request.setSpecialNeeds(dto.getSpecialNeeds());
        request.setNote(dto.getNote());
        return request;
    }
}
