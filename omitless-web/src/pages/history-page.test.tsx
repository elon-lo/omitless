import { renderToStaticMarkup } from "react-dom/server"
import { StaticRouter } from "react-router-dom/server"
import { beforeEach, expect, it, vi } from "vitest"
import { HistoryPage } from "./history-page"

const state = vi.hoisted(() => ({ total: 1, fetching: false }))

beforeEach(() => { state.total = 1; state.fetching = false })

vi.mock("@/hooks/useQueries", () => ({
  usePlans: () => ({ isFetching: state.fetching, data: { total: state.total, pageNo: 1, pageSize: 6, items: state.total === 0 ? [] : [{
    id: "42", departureCityName: "北京", destinationCityName: "三亚", transportation: "CAR",
    startDate: "2020-01-01", createdAt: "2020-01-01", travelDays: 3,
    totalCount: 4, packedCount: 1, skippedCount: 1,
  }] } }),
}))

it("没有计划时空状态展示空票根，不再使用插图", () => {
  state.total = 0
  const html = renderToStaticMarkup(<StaticRouter location="/history"><HistoryPage /></StaticRouter>)
  expect(html).toContain("第一份清单，从下一次出发开始")
  expect(html).toContain('class="ticket blank"')
  expect(html).not.toContain("<img")
})

it("历史卡片展示完整路线与当前进度，不根据过期日期结束准备", () => {
  const html = renderToStaticMarkup(<StaticRouter location="/history"><HistoryPage /></StaticRouter>)
  expect(html).toContain("北京 → 三亚")
  expect(html).toContain("准备中")
  expect(html).toContain("2 / 4 项已处理")
  expect(html).toContain("已装好 1 项 · 待准备 2 项 · 已跳过 1 项")
  expect(html).toContain("width:50%")
  expect(html).toContain('href="/plans/42"')
})

it("只有一页时禁用两侧翻页按钮，不展示加载更多", () => {
  const html = renderToStaticMarkup(<StaticRouter location="/history"><HistoryPage /></StaticRouter>)
  expect(html).toContain('aria-label="历史计划分页"')
  expect(html).toContain('disabled="">上一页</button>')
  expect(html).toContain('disabled="">下一页</button>')
  expect(html).toContain("第 1 页 / 共 1 页")
  expect(html).not.toContain("加载更多")
})

it("还有下一页时允许前进，请求期间禁用翻页", () => {
  state.total = 7
  const render = () => renderToStaticMarkup(<StaticRouter location="/history"><HistoryPage /></StaticRouter>)
  expect(render()).toContain('<button class="btn">下一页</button>')
  expect(render()).toContain("第 1 页 / 共 2 页")
  state.fetching = true
  expect(render()).toContain('disabled="">下一页</button>')
})
