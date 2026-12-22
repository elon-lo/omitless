import { renderToStaticMarkup } from "react-dom/server"
import { Route, Routes } from "react-router-dom"
import { StaticRouter } from "react-router-dom/server"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { expect, it, vi } from "vitest"
import { PlanPage } from "./plan-page"
import type { PackingPlanVO } from "@/lib/types"

const plan: PackingPlanVO = {
  id: "42", departureLocationId: "101010100", departureCityName: "北京", destinationLocationId: "101310201", destinationCityName: "三亚",
  tripPurpose: "TOURISM", adultCount: 1, childCount: 0, infantCount: 0, elderlyCount: 0, activityTags: [], specialNeeds: [], startDate: "2026-09-20", travelDays: 3,
  transportation: "AIR", complianceNotices: [], packingTips: [], sources: [], degradationCodes: [], generationMeta: {},
  createdAt: "2026-09-12", updatedAt: "2026-09-12", items: [],
}
const usePlan = vi.fn()
vi.mock("@/hooks/useQueries", async importOriginal => ({
  ...await importOriginal<typeof import("@/hooks/useQueries")>(),
  usePlan: (id: string) => usePlan(id),
}))

function renderAt(state?: unknown) {
  return renderToStaticMarkup(
    <QueryClientProvider client={new QueryClient()}>
      <StaticRouter location={{ pathname: "/plans/42", state }}>
        <Routes><Route path="/plans/:planId" element={<PlanPage />} /></Routes>
      </StaticRouter>
    </QueryClientProvider>,
  )
}

it("按路径中的计划 ID 加载，刷新后直接打开同一份计划", () => {
  usePlan.mockReturnValue({ data: plan })
  const html = renderAt()
  expect(usePlan).toHaveBeenCalledWith("42")
  expect(html).toContain("三亚")
  expect(html).not.toContain("AI 生成完成")
})

it("生成后跳转带上用时，显示生成完成提示", () => {
  usePlan.mockReturnValue({ data: plan })
  expect(renderAt({ elapsedMs: 12_340 })).toContain("AI 生成完成 · 已保存 · 用时 12.3 秒")
})
