import { Moon, Sun } from "lucide-react"
import { Link } from "react-router-dom"
import { useTheme } from "@/components/theme-provider"

/** 品牌标识：行李箱里一个对勾，表达“核对过、不漏带”；描边沿用 lucide 线性风格，颜色跟随 currentColor */
export function BrandMark({ className = "" }: { className?: string }) {
  return (
    <svg className={className} viewBox="0 0 24 24" fill="none" stroke="currentColor" strokeWidth={2} strokeLinecap="round" strokeLinejoin="round" aria-hidden="true">
      <path d="M9 6V4.6A1.6 1.6 0 0 1 10.6 3h2.8A1.6 1.6 0 0 1 15 4.6V6" />
      <rect x="3.5" y="6" width="17" height="14" rx="3" />
      <path d="m8.6 13.1 2.4 2.4 4.5-4.7" />
    </svg>
  )
}

export function Brand() {
  return <Link className="brand" to="/"><span className="brand-mark"><BrandMark className="icon" /></span><span>Omitless</span></Link>
}

export function ThemeToggle() {
  const { theme, toggle } = useTheme()
  const isDark = theme === "dark"
  return (
    <button
      className="w-8 h-8 pointer-coarse:w-11 pointer-coarse:h-11 rounded-full bg-black/5 dark:bg-white/10 hover:bg-black/10 dark:hover:bg-white/20 flex items-center justify-center transition cursor-pointer active:scale-95"
      type="button"
      onClick={toggle}
      aria-label={isDark ? "切换为浅色模式" : "切换为深色模式"}
      title={isDark ? "切换为浅色模式" : "切换为深色模式"}
    >
      {isDark ? <Sun aria-hidden="true" className="w-4 h-4 text-amber-400" /> : <Moon aria-hidden="true" className="w-4 h-4 text-neutral-700" />}
    </button>
  )
}
