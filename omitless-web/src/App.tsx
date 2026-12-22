import { lazy } from "react"
import { createBrowserRouter, RouterProvider } from "react-router-dom"
import { Toaster } from "sonner"
import { AppShell } from "@/components/app-shell"
import { ThemeProvider } from "@/components/theme-provider"
import { LoginPage } from "@/pages/login-page"
import { RegisterPage } from "@/pages/register-page"
import { ProtectedRoute } from "@/routes/protected-route"
import { RouteError } from "@/routes/route-error"

// 登录与注册首屏不加载受保护路由的工作台、计划详情与历史列表模块
const WorkspacePage = lazy(() => import("@/pages/workspace-page").then(module => ({ default: module.WorkspacePage })))
const PlanPage = lazy(() => import("@/pages/plan-page").then(module => ({ default: module.PlanPage })))
const HistoryPage = lazy(() => import("@/pages/history-page").then(module => ({ default: module.HistoryPage })))

const router = createBrowserRouter([
  {
    // 顶层只有这一条路由，地址匹配不到时 404 也落在这里；登录页或外壳本身出错时整页兜底
    errorElement: <main className="container"><RouteError /></main>,
    children: [
      { path: "/login", element: <LoginPage /> },
      { path: "/register", element: <RegisterPage /> },
      {
        element: <ProtectedRoute />,
        children: [{ element: <AppShell />, children: [
          // 页面出错只替换内容区，保留顶部导航
          { errorElement: <RouteError />, children: [
            { path: "/", element: <WorkspacePage /> },
            { path: "/plans/:planId", element: <PlanPage /> },
            { path: "/history", element: <HistoryPage /> },
          ] },
        ] }],
      },
    ],
  },
])

export function App() {
  return <ThemeProvider><RouterProvider router={router} /><Toaster richColors position="top-center" /></ThemeProvider>
}
