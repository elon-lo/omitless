import { History, ListChecks, LogOut } from "lucide-react"
import { Suspense } from "react"
import { Link, Outlet, useLocation, useNavigate } from "react-router-dom"
import { useLogout, useMe } from "@/hooks/useQueries"
import { BrandMark, ThemeToggle } from "@/components/brand"

const NAV_LINK = "inline-flex items-center gap-1.5 px-3 py-1.5 pointer-coarse:min-h-11 rounded-xl text-xs font-semibold transition hover:no-underline"
// 窄屏只留品牌图标、导航文字、主题和退出，保证一行放下；图标与用户名到 sm 才显示
const NAV_ICON = "hidden sm:block w-3.5 h-3.5"

export function AppShell() {
  const location = useLocation()
  const navigate = useNavigate()
  const user = useMe().data
  const logout = useLogout()
  const history = location.pathname === "/history"
  const onLogout = () => logout.mutate(undefined, { onSuccess: () => navigate("/login", { replace: true }) })

  return (
    <>
      <a className="skip-link" href="#main">跳至主要内容</a>
      {/* 顶部悬浮毛玻璃导航条 */}
      <header className="sticky top-0 z-40 backdrop-blur-2xl bg-white/70 dark:bg-black/70 border-b border-black/[0.06] dark:border-white/[0.1] px-4 sm:px-8 py-3 flex items-center justify-between gap-3 flex-wrap">
        <div className="flex items-center gap-3 sm:gap-5 min-w-0 flex-wrap">
          <Link to="/" className="flex items-center gap-3 text-neutral-900 dark:text-white hover:no-underline">
            <span className="w-8 h-8 rounded-xl bg-[image:var(--grad-primary)] text-on-brand flex items-center justify-center shadow-md shadow-brand/20">
              <BrandMark className="w-4 h-4" />
            </span>
            <span className="sr-only sm:not-sr-only font-bold tracking-tight text-base">Omitless</span>
            <span className="hidden sm:inline text-[11px] font-semibold px-2 py-0.5 rounded-full bg-brand/10 text-brand border border-brand/20">
              少带多余 · 不漏必需
            </span>
          </Link>
          <nav className="inline-flex p-1 rounded-2xl bg-black/[0.04] dark:bg-white/[0.06] border border-black/[0.05] dark:border-white/[0.08]" aria-label="主导航">
            <Link to="/" aria-current={!history ? "page" : undefined}
              className={`${NAV_LINK} ${!history ? "bg-white dark:bg-white/20 text-neutral-900 dark:text-white shadow-sm" : "text-neutral-500 hover:text-neutral-900 dark:hover:text-white"}`}>
              <ListChecks aria-hidden="true" className={NAV_ICON} />新建计划
            </Link>
            <Link to="/history" aria-current={history ? "page" : undefined}
              className={`${NAV_LINK} ${history ? "bg-white dark:bg-white/20 text-neutral-900 dark:text-white shadow-sm" : "text-neutral-500 hover:text-neutral-900 dark:hover:text-white"}`}>
              <History aria-hidden="true" className={NAV_ICON} />历史计划
            </Link>
          </nav>
        </div>
        <div className="flex items-center gap-2.5">
          {user && (
            <div className="hidden sm:flex items-center gap-2 pl-1 pr-3 py-1 rounded-full bg-black/[0.04] dark:bg-white/[0.06] border border-black/[0.05] dark:border-white/[0.08]" title="当前账号">
              <span className="w-6 h-6 rounded-full bg-brand text-on-brand grid place-items-center text-[11px] font-bold">
                {user.username.slice(0, 1).toUpperCase()}
              </span>
              <span className="text-xs font-semibold text-neutral-800 dark:text-neutral-100 max-w-[140px] truncate">{user.username}</span>
            </div>
          )}
          <ThemeToggle />
          <button
            type="button"
            disabled={logout.isPending}
            onClick={onLogout}
            className="inline-flex items-center justify-center gap-1.5 h-8 px-3 pointer-coarse:h-11 pointer-coarse:min-w-11 rounded-full text-xs font-semibold bg-black/5 dark:bg-white/10 hover:bg-black/10 dark:hover:bg-white/20 text-neutral-700 dark:text-neutral-200 transition cursor-pointer active:scale-95"
            aria-label="退出登录"
          >
            <LogOut aria-hidden="true" className="w-3.5 h-3.5" />
            <span className="hidden sm:inline">退出</span>
          </button>
        </div>
      </header>

      <main className="container" id="main" tabIndex={-1}>
        {logout.isError && <p className="alert error" role="alert">退出失败，请重试。</p>}
        <Suspense fallback={<div className="py-16" aria-busy="true" />}>
          <Outlet />
        </Suspense>
      </main>
    </>
  )
}
