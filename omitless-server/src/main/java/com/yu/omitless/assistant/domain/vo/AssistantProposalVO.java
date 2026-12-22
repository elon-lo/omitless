package com.yu.omitless.assistant.domain.vo;

import com.yu.omitless.assistant.enums.AssistantProposalType;
import com.yu.omitless.plan.domain.dto.AddPackingItemDTO;
import com.yu.omitless.plan.domain.dto.PatchPackingItemDTO;
import lombok.Data;

import java.io.Serializable;

/**
 * 清单助手的修改提议
 *
 * @author elonlo
 * @since 0.1.0
 */
@Data
public class AssistantProposalVO implements Serializable {

    private static final long serialVersionUID = 1L;

    /**
     * 提议类型
     */
    private AssistantProposalType type;

    /**
     * 被修改的清单项 ID, 新增时为空
     */
    private String itemId;

    /**
     * 被修改清单项的当前名称, 新增时为空
     */
    private String currentName;

    /**
     * 新增内容, 类型为 ADD 时有值
     */
    private AddPackingItemDTO add;

    /**
     * 修改内容, 类型为 EDIT 时有值, 只有和当前值不同的字段
     */
    private PatchPackingItemDTO edit;

    /**
     * 提议理由, 只在确认面板展示, 不写入清单
     */
    private String reason;
}
