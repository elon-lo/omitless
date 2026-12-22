import { renderToStaticMarkup } from "react-dom/server"
import { StaticRouter } from "react-router-dom/server"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { describe, expect, it, vi } from "vitest"
import { AssistantPanelView, assistantReducer, clearsCitations, describeProposal, initialAssistantState, selectedChanges, type AssistantAction, type AssistantState } from "./assistant-panel"
import { Workspace } from "./workspace"
import type { AssistantProposalVO, PackingItemVO, PackingPlanVO } from "@/lib/types"

const citation = { sourceId: "rule-001", title: "携带规则", sourceUrl: "https://example.com/rule" }
const items: PackingItemVO[] = [
  { id: "2", name: "充电宝", section: "IN_LUGGAGE", category: "POWERBANK", quantity: 1, audience: ["ALL"], state: "TO_PACK", origin: "AI", citations: [citation], sortOrder: 0 },
  { id: "4", name: "上衣", section: "IN_LUGGAGE", category: "TOP", quantity: 3, audience: ["ALL"], state: "TO_PACK", origin: "AI", citations: [], sortOrder: 1 },
]
const plan: PackingPlanVO = {
  id: "42", departureCityName: "北京", destinationCityName: "三亚", tripPurpose: "TOURISM", adultCount: 2, childCount: 1, infantCount: 0, elderlyCount: 0,
  activityTags: [], specialNeeds: [], startDate: "2026-11-01", travelDays: 5, transportation: "AIR", complianceNotices: [], packingTips: [], sources: [],
  degradationCodes: [], generationMeta: {}, createdAt: "2026-10-19", updatedAt: "2026-10-19", items,
}
const moveCharger: AssistantProposalVO = { type: "EDIT", itemId: "2", currentName: "充电宝", edit: { section: "ESSENTIAL_CARRY" }, reason: "充电宝要随身" }
const fewerTops: AssistantProposalVO = { type: "EDIT", itemId: "4", currentName: "上衣", edit: { quantity: 2, state: "SKIPPED" }, reason: "只带随身行李，精简衣物" }
const swimsuit: AssistantProposalVO = {
  type: "ADD", add: { name: "泳衣", section: "IN_LUGGAGE", category: "OTHER", quantity: 3, audience: ["ADULT", "CHILD"] }, reason: "海边游泳",
}

function run(...actions: AssistantAction[]): AssistantState {
  return actions.reduce(assistantReducer, initialAssistantState("c-1"))
}

function renderView(state: AssistantState, overrides: Partial<Parameters<typeof AssistantPanelView>[0]> = {}) {
  return renderToStaticMarkup(<AssistantPanelView plan={plan} state={state} draft="" sending={false} applying={false}
    onDraftChange={vi.fn()} onSend={vi.fn()} onToggle={vi.fn()} onApply={vi.fn()} {...overrides} />)
}

const replied = run(
  { type: "sent", text: "改成只带随身行李，充电宝要随身" },
  { type: "replied", reply: { reply: "已提出 3 条修改，请在下方勾选确认。", proposals: [moveCharger, fewerTops, swimsuit] } },
)

describe("清单助手面板", () => {
  it("发送消息后依次显示用户消息与助手回复，并说明不更新合规提醒与天气", () => {
    const html = renderView(replied)
    expect(html).toContain("改成只带随身行李，充电宝要随身")
    expect(html).toContain("已提出 3 条修改，请在下方勾选确认。")
    expect(html.indexOf("改成只带随身行李")).toBeLessThan(html.indexOf("已提出 3 条修改"))
    expect(html).toContain("助手只修改清单，不会更新合规提醒与天气")
  })

  it("提议默认全选，每条显示新增或修改、物品名、变化字段与理由", () => {
    const html = renderView(replied)
    expect(html.match(/checked=""/g)).toHaveLength(3)
    expect(html).toContain("修改</span>充电宝")
    expect(html).toContain("分区 行李中 → 随身必备")
    expect(html).toContain("数量 3 → 2 · 状态改为已跳过")
    expect(html).toContain("新增</span>泳衣")
    expect(html).toContain("行李中 · 3 件 · 成人、儿童")
    expect(html).toContain("只带随身行李，精简衣物")
    expect(html).toContain("应用所选（3）")
  })

  it("会清除官方依据的修改单独标出，并在列表下方提示规则", () => {
    const html = renderView(replied)
    expect(html.match(/将清除该物品的官方依据/g)).toHaveLength(1)
    expect(html).toContain("修改名称、分区或适用人群会清除该物品的官方依据")
    expect(clearsCitations(moveCharger, items)).toBe(true)
    // 上衣没有依据角标，只改数量和状态也不会清空引用
    expect(clearsCitations(fewerTops, items)).toBe(false)
    expect(clearsCitations({ ...fewerTops, edit: { name: "短袖" } }, items)).toBe(false)
    expect(clearsCitations({ ...moveCharger, edit: { quantity: 2 } }, items)).toBe(false)
  })

  it("取消勾选后只把勾选的提议原样提交到批量接口", () => {
    const state = assistantReducer(replied, { type: "toggled", index: 0 })
    expect(state.selected).toEqual([false, true, true])
    expect(selectedChanges(state.proposals, state.selected)).toEqual({
      adds: [swimsuit.add],
      edits: [{ itemId: "4", edit: { quantity: 2, state: "SKIPPED" } }],
    })
    expect(renderView(state)).toContain("应用所选（2）")
    const none = [1, 2].reduce((current, index) => assistantReducer(current, { type: "toggled", index }), state)
    expect(renderView(none)).toMatch(/<button type="button" class="btn primary wide" disabled="">应用所选（0）/)
  })

  it("应用失败后保留提议与勾选并显示原因，成功后清空提议", () => {
    const toggled = assistantReducer(replied, { type: "toggled", index: 2 })
    const failed = assistantReducer(toggled, { type: "applyFailed", message: "请选择本次出行中存在的适用人群" })
    expect(failed.proposals).toEqual(toggled.proposals)
    expect(failed.selected).toEqual([true, true, false])
    expect(renderView(failed)).toContain('role="alert">请选择本次出行中存在的适用人群')

    const applied = assistantReducer(failed, { type: "applied" })
    expect(applied.proposals).toEqual([])
    expect(applied.applyError).toBe("")
    expect(renderView(applied)).not.toContain("应用所选")
  })

  it("新回复替换上一轮未应用的提议并重新全选", () => {
    const toggled = assistantReducer(replied, { type: "toggled", index: 1 })
    const next = assistantReducer(toggled, { type: "replied", reply: { reply: "只能调整清单。", proposals: [fewerTops] } })
    expect(next.proposals).toEqual([fewerTops])
    expect(next.selected).toEqual([true])
    expect(next.messages.map(message => message.role)).toEqual(["user", "assistant", "assistant"])
  })

  it("发送失败显示服务端提示，正在回复时禁用输入", () => {
    const failed = run({ type: "sent", text: "防晒的都不带了" }, { type: "failed", message: "助手暂时无法回复，请稍后重新描述需求" })
    expect(renderView(failed)).toContain('class="assistant-message error" role="alert">助手暂时无法回复')
    const sending = renderView(run({ type: "sent", text: "防晒的都不带了" }), { sending: true, draft: "防晒的都不带了" })
    expect(sending).toContain("思考中…")
    expect(sending).toMatch(/<textarea[^>]*disabled=""/)
  })

  it("修改人群与类别时写明原值和新值", () => {
    expect(describeProposal({ type: "EDIT", itemId: "4", currentName: "上衣", edit: { audience: ["ADULT"], category: "OUTERWEAR" }, reason: "x" }, items))
      .toBe("人群 全员 → 成人 · 类别改为外套")
    expect(describeProposal({ type: "EDIT", itemId: "4", currentName: "上衣", edit: { name: "短袖" }, reason: "x" }, items))
      .toBe("改名为「短袖」")
  })

  it("计划页右侧栏顶部展示助手面板", () => {
    const html = renderToStaticMarkup(<QueryClientProvider client={new QueryClient()}><StaticRouter location="/"><Workspace plan={plan} /></StaticRouter></QueryClientProvider>)
    const aside = html.split('class="sidecars-area"')[1]
    expect(aside.indexOf("清单助手")).toBeGreaterThan(-1)
    expect(aside.indexOf("清单助手")).toBeLessThan(aside.indexOf("sidebar-card weather"))
  })
})
