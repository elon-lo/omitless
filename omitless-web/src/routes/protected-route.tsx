import { Navigate, Outlet, useLocation } from "react-router-dom"
import { BrandMark } from "@/components/brand"
import { useMe } from "@/hooks/useQueries"
import { hasSessionHint, isUnauthorized } from "@/lib/api"

// 回访用户恢复会话时先展示与主界面一致的顶栏与占位骨架，避免全屏白底弹出“正在验证登录状态…”
function SessionRestoringShell() {
  return (
    <>
      <header className="sticky top-0 z-40 backdrop-blur-2xl bg-white/70 dark:bg-black/70 border-b border-black/[0.06] dark:border-white/[0.1] px-4 sm:px-8 py-3 flex items-center justify-between gap-3">
        <div className="flex items-center gap-3 text-neutral-900 dark:text-white">
          <span className="w-8 h-8 rounded-xl bg-[image:var(--grad-primary)] text-on-brand flex items-center justify-center shadow-md shadow-brand/20">
            <BrandMark className="w-4 h-4" />
          </span>
          <span className="sr-only sm:not-sr-only font-bold tracking-tight text-base">Omitless</span>
          <span className="hidden sm:inline text-[11px] font-semibold px-2 py-0.5 rounded-full bg-brand/10 text-brand border border-brand/20">
            少带多余 · 不漏必需
          </span>
        </div>
      </header>
      <main className="container" aria-busy="true" aria-label="正在恢复页面">
        <div className="space-y-4 py-6 animate-pulse" aria-hidden="true">
          <div className="h-5 w-32 rounded-full bg-black/[0.06] dark:bg-white/[0.08]" />
          <div className="h-9 w-64 max-w-full rounded-2xl bg-black/[0.06] dark:bg-white/[0.08]" />
          <div className="h-64 rounded-3xl bg-black/[0.04] dark:bg-white/[0.06] border border-black/[0.05] dark:border-white/[0.08]" />
        </div>
      </main>
    </>
  )
}

export function ProtectedRoute() {
  const location = useLocation()
  const sessionHint = hasSessionHint()
  const query = useMe(sessionHint)
  // 只有服务端明确答复未登录才去登录页；断网、超时或服务正在重启时停在这里重试，不把已登录的用户当成登出
  if (isUnauthorized(query.error)) return <Navigate to="/login" replace state={{ from: location.pathname }} />
  // 已确认过登录时（含刚登录写入缓存，或后台刷新失败继续沿用），直接渲染页面
  if (query.data) return <Outlet />
  // 本地无会话提示位时同步跳转登录页，不弹验证过渡页，也不发必返 401 的请求
  if (!sessionHint) return <Navigate to="/login" replace state={{ from: location.pathname }} />
  if (query.isLoading) return <SessionRestoringShell />
  return (
    <main className="container">
      <div className="card empty-state" role="alert">
        <h1>暂时连不上服务器</h1>
        <p>可能是网络不稳定或服务正在更新，已保存的计划不受影响。请检查网络后重试。</p>
        <div className="row">
          <button type="button" className="btn primary" disabled={query.isFetching} onClick={() => void query.refetch()}>{query.isFetching ? "正在重试…" : "重试"}</button>
        </div>
      </div>
    </main>
  )
}
