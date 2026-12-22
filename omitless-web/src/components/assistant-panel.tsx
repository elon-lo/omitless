import { Bot, Send } from "lucide-react"
import { useReducer, useState, type FormEvent, type KeyboardEvent } from "react"
import { toast } from "sonner"
import { useApplyChanges, useAssistantMessage } from "@/hooks/useQueries"
import { ApiError } from "@/lib/api"
import { ITEM_CATEGORY_LABELS, SECTION_LABELS, audienceLabel, type ApplyChangesDTO, type AssistantProposalVO, type AssistantReplyVO, type PackingItemState, type PackingItemVO, type PackingPlanVO } from "@/lib/types"

const STATE_LABELS: Record<PackingItemState, string> = { TO_PACK: "待准备", PACKED: "已装好", SKIPPED: "已跳过" }

export interface AssistantChatMessage {
  role: "user" | "assistant" | "error"
  text: string
}

export interface AssistantState {
  conversationId: string
  messages: AssistantChatMessage[]
  proposals: AssistantProposalVO[]
  selected: boolean[]
  applyError: string
}

export type AssistantAction =
  | { type: "sent"; text: string }
  | { type: "replied"; reply: AssistantReplyVO }
  | { type: "failed"; message: string }
  | { type: "toggled"; index: number }
  | { type: "applied" }
  | { type: "applyFailed"; message: string }

export function initialAssistantState(conversationId: string): AssistantState {
  return { conversationId, messages: [], proposals: [], selected: [], applyError: "" }
}

export function assistantReducer(state: AssistantState, action: AssistantAction): AssistantState {
  switch (action.type) {
    case "sent":
      return { ...state, messages: [...state.messages, { role: "user", text: action.text }] }
    // 新回复替换上一轮没应用的提议，默认全选
    case "replied":
      return {
        ...state,
        messages: [...state.messages, { role: "assistant", text: action.reply.reply }],
        proposals: action.reply.proposals,
        selected: action.reply.proposals.map(() => true),
        applyError: "",
      }
    case "failed":
      return { ...state, messages: [...state.messages, { role: "error", text: action.message }] }
    case "toggled":
      return { ...state, selected: state.selected.map((value, index) => index === action.index ? !value : value) }
    case "applied":
      return { ...state, proposals: [], selected: [], applyError: "" }
    // 应用失败时保留提议与勾选，用户可以直接重试
    case "applyFailed":
      return { ...state, applyError: action.message }
  }
}

// 勾选的提议原样转成批量应用入参，服务端不保存提议，篡改也只等于直接调用编辑接口
export function selectedChanges(proposals: AssistantProposalVO[], selected: boolean[]): ApplyChangesDTO {
  const chosen = proposals.filter((_, index) => selected[index])
  return {
    adds: chosen.flatMap(proposal => proposal.type === "ADD" && proposal.add ? [proposal.add] : []),
    edits: chosen.flatMap(proposal => proposal.type === "EDIT" && proposal.itemId && proposal.edit ? [{ itemId: proposal.itemId, edit: proposal.edit }] : []),
  }
}

// 列出提议改变的字段，修改项写明原值与新值
export function describeProposal(proposal: AssistantProposalVO, items: PackingItemVO[]): string {
  if (proposal.type === "ADD" && proposal.add) {
    const add = proposal.add
    return [SECTION_LABELS[add.section], `${add.quantity} 件`, audienceLabel(add.audience)].join(" · ")
  }
  const item = items.find(value => value.id === proposal.itemId)
  const edit = proposal.edit ?? {}
  const parts: string[] = []
  if (edit.name !== undefined) parts.push(`改名为「${edit.name}」`)
  if (edit.section) parts.push(`分区 ${item ? SECTION_LABELS[item.section] : "?"} → ${SECTION_LABELS[edit.section]}`)
  if (edit.quantity !== undefined) parts.push(`数量 ${item?.quantity ?? "?"} → ${edit.quantity}`)
  if (edit.audience) parts.push(`人群 ${item ? audienceLabel(item.audience) : "?"} → ${audienceLabel(edit.audience)}`)
  if (edit.state) parts.push(`状态改为${STATE_LABELS[edit.state]}`)
  if (edit.category) parts.push(`类别改为${ITEM_CATEGORY_LABELS[edit.category]}`)
  return parts.join(" · ")
}

// 名称、分区、人群变化会按编辑规则清空引用，物品原有的官方依据角标随之消失
export function clearsCitations(proposal: AssistantProposalVO, items: PackingItemVO[]): boolean {
  if (proposal.type !== "EDIT" || !proposal.edit) return false
  const item = items.find(value => value.id === proposal.itemId)
  const { name, section, audience } = proposal.edit
  return !!item && item.citations.length > 0 && (name !== undefined || !!section || !!audience)
}

export function AssistantPanelView({ plan, state, draft, sending, applying, onDraftChange, onSend, onToggle, onApply }: {
  plan: PackingPlanVO
  state: AssistantState
  draft: string
  sending: boolean
  applying: boolean
  onDraftChange: (value: string) => void
  onSend: (event: FormEvent) => void
  onToggle: (index: number) => void
  onApply: () => void
}) {
  const selectedCount = state.selected.filter(Boolean).length

  // Enter 发送，Shift+Enter 换行
  function handleKeyDown(event: KeyboardEvent<HTMLTextAreaElement>) {
    if (event.key === "Enter" && !event.shiftKey && !event.nativeEvent.isComposing) {
      event.preventDefault()
      event.currentTarget.form?.requestSubmit()
    }
  }

  return (
    <section className="sidebar-card assistant-card" aria-label="清单助手">
      <div className="sidebar-card-title">
        <div className="sidebar-card-title-left">
          <Bot aria-hidden="true" />
          <h2>清单助手</h2>
        </div>
      </div>
      <p className="hint">助手只修改清单，不会更新合规提醒与天气</p>

      {state.messages.length > 0 && (
        <ol className="assistant-messages" aria-live="polite">
          {state.messages.map((message, index) => (
            <li key={index} className={`assistant-message ${message.role}`} role={message.role === "error" ? "alert" : undefined}>{message.text}</li>
          ))}
        </ol>
      )}

      {state.proposals.length > 0 && (
        <div className="assistant-proposals">
          <ul>
            {state.proposals.map((proposal, index) => (
              <li key={index}>
                <label className="assistant-proposal">
                  <input type="checkbox" checked={state.selected[index] ?? false} onChange={() => onToggle(index)} />
                  <span className="assistant-proposal-body">
                    <strong>
                      <span className={`pill ${proposal.type === "ADD" ? "green" : "gold"}`}>{proposal.type === "ADD" ? "新增" : "修改"}</span>
                      {proposal.type === "ADD" ? proposal.add?.name : proposal.currentName}
                    </strong>
                    <span className="assistant-proposal-change">{describeProposal(proposal, plan.items)}</span>
                    <span className="assistant-proposal-reason">{proposal.reason}</span>
                    {clearsCitations(proposal, plan.items) && <span className="assistant-proposal-warn">将清除该物品的官方依据</span>}
                  </span>
                </label>
              </li>
            ))}
          </ul>
          <p className="hint">修改名称、分区或适用人群会清除该物品的官方依据</p>
          {state.applyError && <p className="alert error" role="alert">{state.applyError}</p>}
          <button type="button" className="btn primary wide" disabled={selectedCount === 0 || applying} onClick={onApply}>
            {applying ? "正在应用…" : `应用所选（${selectedCount}）`}
          </button>
        </div>
      )}

      <form className="assistant-form" onSubmit={onSend}>
        <textarea
          aria-label="告诉助手要怎么改清单"
          rows={2}
          maxLength={200}
          placeholder="例如：改成只带随身行李；防晒的都不带了"
          value={draft}
          disabled={sending}
          onChange={event => onDraftChange(event.target.value)}
          onKeyDown={handleKeyDown}
        />
        <button className="btn primary" disabled={sending || !draft.trim()}>
          {sending ? "思考中…" : <>发送<Send aria-hidden="true" className="icon" /></>}
        </button>
      </form>
    </section>
  )
}

function errorText(error: Error): string {
  return error instanceof ApiError ? error.message : "网络异常，请稍后重试"
}

export function AssistantPanel({ plan }: { plan: PackingPlanVO }) {
  // 每次挂载新建会话，刷新页面即开始新会话，界面与服务端记忆保持一致
  const [state, dispatch] = useReducer(assistantReducer, undefined, () => initialAssistantState(crypto.randomUUID()))
  const [draft, setDraft] = useState("")
  const send = useAssistantMessage(plan.id)
  const apply = useApplyChanges(plan.id)

  function handleSend(event: FormEvent) {
    event.preventDefault()
    const text = draft.trim()
    if (!text || send.isPending) return
    dispatch({ type: "sent", text })
    setDraft("")
    send.mutate({ message: text, requestId: crypto.randomUUID(), conversationId: state.conversationId }, {
      onSuccess: reply => dispatch({ type: "replied", reply }),
      // 失败时把原话放回输入框，方便直接重发
      onError: error => {
        dispatch({ type: "failed", message: errorText(error) })
        setDraft(current => current || text)
      },
    })
  }

  function handleApply() {
    const changes = selectedChanges(state.proposals, state.selected)
    const count = changes.adds.length + changes.edits.length
    if (count === 0 || apply.isPending) return
    apply.mutate(changes, {
      onSuccess: () => {
        dispatch({ type: "applied" })
        toast.success(`已应用 ${count} 条修改`)
      },
      onError: error => dispatch({ type: "applyFailed", message: errorText(error) }),
    })
  }

  return (
    <AssistantPanelView
      plan={plan}
      state={state}
      draft={draft}
      sending={send.isPending}
      applying={apply.isPending}
      onDraftChange={setDraft}
      onSend={handleSend}
      onToggle={index => dispatch({ type: "toggled", index })}
      onApply={handleApply}
    />
  )
}
