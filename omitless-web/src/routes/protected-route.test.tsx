import { renderToStaticMarkup } from "react-dom/server"
import { Route, Routes } from "react-router-dom"
import { StaticRouter } from "react-router-dom/server"
import { afterEach, expect, it, vi } from "vitest"
import { ApiError } from "@/lib/api"
import { ProtectedRoute } from "./protected-route"

const me = vi.hoisted(() => ({ current: {} as object, enabled: undefined as boolean | undefined }))
vi.mock("@/hooks/useQueries", () => ({
  useMe: (enabled?: boolean) => {
    me.enabled = enabled
    return me.current
  },
}))
vi.mock("react-router-dom", async importOriginal => ({
  ...await importOriginal<typeof import("react-router-dom")>(),
  // 静态渲染不会真的跳转，把跳转目标画出来
  Navigate: ({ to, state }: { to: string; state?: { from?: string } }) => <a data-navigate={to} data-from={state?.from} />,
}))

afterEach(() => vi.unstubAllGlobals())

function stubLocalStorage(values: Record<string, string> = {}) {
  vi.stubGlobal("window", {
    localStorage: {
      getItem: (key: string) => values[key] ?? null,
      setItem: (key: string, value: string) => { values[key] = value },
      removeItem: (key: string) => { delete values[key] },
    },
  })
}

function render(query: { data?: object; error?: Error; isLoading?: boolean; isFetching?: boolean }) {
  me.enabled = undefined
  me.current = { isLoading: false, isFetching: false, refetch: () => {}, ...query, error: query.error ?? null, isError: !!query.error }
  return renderToStaticMarkup(
    <StaticRouter location="/plans/42">
      <Routes><Route element={<ProtectedRoute />}><Route path="/plans/:planId" element={<p>计划页</p>} /></Route></Routes>
    </StaticRouter>,
  )
}

const unauthorized = new ApiError("10003", "请先登录", 401)
const offline = new TypeError("Failed to fetch")

it("服务端答复未登录时去登录页并记下来源页，登录过期时也一样", () => {
  for (const data of [undefined, { id: "1", username: "test_user" }]) {
    const html = render({ data, error: unauthorized })
    expect(html).toContain('data-navigate="/login" data-from="/plans/42"')
    expect(html).not.toContain("计划页")
  }
})

it.each([
  ["断网", offline],
  ["网关返回 502", new ApiError("500", "请求失败，请稍后重试", 502)],
  ["离线挂起", undefined],
])("%s：不跳登录页，提示连不上服务器并可重试", (_, error) => {
  const html = render({ error })
  expect(html).not.toContain("data-navigate")
  expect(html).toContain("暂时连不上服务器")
  expect(html).toContain('<button type="button" class="btn primary">重试</button>')
  expect(render({ error, isFetching: true })).toContain('disabled="">正在重试…</button>')
})

it("已确认登录后后台刷新失败，继续显示原页面", () => {
  const html = render({ data: { id: "1", username: "test_user" }, error: offline })
  expect(html).toContain("计划页")
  expect(html).not.toContain("data-navigate")
})

it("无会话提示位的新访客同步跳转登录页，不弹验证提示也不发校验请求", () => {
  stubLocalStorage()
  const html = render({ isLoading: false })
  expect(me.enabled).toBe(false)
  expect(html).toContain('data-navigate="/login" data-from="/plans/42"')
  expect(html).not.toContain("正在验证登录状态")
})

it("刚登录已写入内存用户时，即使本地无提示位也直接渲染页面", () => {
  stubLocalStorage()
  const html = render({ data: { id: "7", username: "tester" } })
  expect(html).toContain("计划页")
  expect(html).not.toContain("data-navigate")
})

it("回访用户恢复会话时渲染顶栏骨架，不弹全屏文字过渡页", () => {
  stubLocalStorage({ omitless_has_session: "1" })
  const html = render({ isLoading: true, isFetching: true })
  expect(me.enabled).toBe(true)
  expect(html).toContain("Omitless")
  expect(html).toContain('aria-busy="true"')
  expect(html).not.toContain("正在验证登录状态")
})
