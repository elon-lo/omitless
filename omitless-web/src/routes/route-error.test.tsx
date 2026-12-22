import { renderToStaticMarkup } from "react-dom/server"
import type { RouteObject } from "react-router-dom"
import { createStaticHandler, createStaticRouter, StaticRouterProvider } from "react-router-dom/server"
import { expect, it, vi } from "vitest"
import { RouteError } from "./route-error"

const { captured } = vi.hoisted(() => ({ captured: { routes: [] as RouteObject[] } }))
vi.mock("react-router-dom", async importOriginal => ({
  ...await importOriginal<typeof import("react-router-dom")>(),
  // node 下建不了浏览器路由，截下 App 的路由表交给静态路由渲染
  createBrowserRouter: (routes: RouteObject[]) => { captured.routes = routes; return {} },
}))

// 服务端渲染不走错误边界，这里让 loader 抛错或地址匹配不到，错误先写进路由状态再渲染
async function render(routes: RouteObject[], path: string) {
  const handler = createStaticHandler(routes)
  const context = await handler.query(new Request(`http://localhost${path}`))
  if (context instanceof Response) throw new Error("不应发生重定向")
  // 不输出注水脚本，否则错误详情会被序列化进页面
  return renderToStaticMarkup(<StaticRouterProvider router={createStaticRouter(handler.dataRoutes, context)} context={context} hydrate={false} />)
}

const page = (loader?: () => never): RouteObject[] => [{ path: "/", element: <p>新建计划</p>, loader, errorElement: <RouteError /> }]

it("地址不存在时提示页面不存在，不显示英文默认页", async () => {
  const html = await render(page(), "/missing")
  expect(html).toContain("页面不存在")
  expect(html).toContain('href="/"')
  expect(html).not.toContain("Not Found")
})

it("页面出错时给出中文提示和恢复入口，不展示错误详情", async () => {
  const html = await render(page(() => { throw new Error("plan.items is undefined") }), "/")
  expect(html).toContain("页面出了点问题")
  expect(html).toContain("刷新页面")
  expect(html).toContain('href="/history"')
  expect(html).not.toContain("plan.items is undefined")
  expect(html).not.toContain("Unexpected Application Error")
})

// 顶层有多条路由时，匹配不到的地址会交给第一条没有 path 的路由（原来是 ProtectedRoute），它没有兜底就显示英文默认页
it("应用路由表中匹配不到的地址落到中文兜底页", async () => {
  await import("@/App")
  expect(captured.routes).toHaveLength(1)
  const html = await render(captured.routes, "/missing")
  expect(html).toContain('<main class="container">')
  expect(html).toContain("页面不存在")
})
