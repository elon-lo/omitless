import { ArrowRight, Calendar, Check, CheckCircle2, Cloud, ShieldCheck, Sparkles, Users, XCircle } from "lucide-react"
import { TransportIcon, WeatherIcon, ItemIcon } from "@/components/packing-icons"
import React from "react"
import { parseWeather, weatherSnapshot } from "@/lib/weather"
import { itemProgress } from "@/lib/packing-progress"
import { transitLabel, travelerSummary } from "@/lib/trip-labels"
import {
  type PackingItemState,
  type PackingPlanVO,
  audienceLabel,
} from "@/lib/types"

export type PosterTheme = "paper" | "clean" | "slate"

// 海报与长图共用的主题色，卡片底色等各自不同的样式留在组件里
export const POSTER_THEMES: Record<PosterTheme, { container: string; accentText: string; accentBg: string; meterBg: string; meterFill: string }> = {
  paper: { container: "bg-[#FAF8F5] text-[#1C2E27] border-[#E8E1D5]", accentText: "text-[#246B56]", accentBg: "bg-[#246B56]", meterBg: "#E5ECE8", meterFill: "#246B56" },
  clean: { container: "bg-[#FFFFFF] text-[#0F172A] border-[#E2E8F0]", accentText: "text-[#0F766E]", accentBg: "bg-[#0F766E]", meterBg: "#E2E8F0", meterFill: "#0F766E" },
  slate: { container: "bg-[#121E19] text-[#E8F2EC] border-[#22382F]", accentText: "text-[#52B788]", accentBg: "bg-[#52B788]", meterBg: "#22382F", meterFill: "#52B788" },
}

// 取消"隐藏已跳过的物品"后，已跳过的物品也会出现在海报上
// 海报有自己的主题，颜色不能用 dark: 变体（那跟随网站主题）；已装好的文字色取海报主题强调色；状态名与计划页一致
const STATE_BADGES: Record<PackingItemState, { label: string; style: string }> = {
  PACKED: { label: "已装好", style: "bg-current/10" },
  TO_PACK: { label: "待准备", style: "bg-amber-500/15 text-amber-600" },
  SKIPPED: { label: "已跳过", style: "bg-current/10 opacity-70" },
}

const POSTER_CARDS: Record<PosterTheme, { cardBg: string; subText: string }> = {
  paper: { cardBg: "bg-white/85 border-[#E2DAD0] shadow-sm", subText: "text-[#62756B]" },
  clean: { cardBg: "bg-[#F8FAFC] border-[#E2E8F0] shadow-sm", subText: "text-[#64748B]" },
  slate: { cardBg: "bg-[#192A23] border-[#274237] shadow-sm", subText: "text-[#8DA99A]" },
}

// 没处理过显示 0，全部处理完才显示 100，其余取整后夹在 1 到 99 之间
export function displayPercent({ percent, remaining, processed }: { percent: number; remaining: number; processed: number }): number {
  return processed === 0 ? 0 : remaining === 0 ? 100 : Math.min(99, Math.max(1, Math.round(percent)))
}

export function formatTripNumber(id: string, startDate?: string): string {
  const datePart = (startDate ?? "").replace(/-/g, "").slice(2, 6) || "2609"
  const cleanId = id.replace(/[^a-zA-Z0-9]/g, "")
  // 编号只作票根装饰，一律取 id 后 4 位，海报传出去也看不出完整的计划 id
  const suffix = cleanId.slice(-4).toUpperCase().padStart(4, "0")
  return `OL-${datePart}-${suffix}`
}

interface SocialPosterProps {
  plan: PackingPlanVO
  theme?: PosterTheme
  hideSkipped?: boolean
}

export const SocialPoster = React.forwardRef<HTMLDivElement, SocialPosterProps>(
  ({ plan, theme = "paper", hideSkipped = true }, ref) => {
    // 规范行程单号（如 OL-2609-0025）
    const tripNumber = formatTripNumber(plan.id, plan.startDate)
    // 统计装箱进度
    const progress = itemProgress(plan.items)
    const { total, packed, skipped, percent } = progress
    const shownPercent = displayPercent(progress)

    // 解析天气
    const { temp, desc, icon: weatherIcon, date: weatherDate, coverageLabel } = parseWeather(plan.weather, plan.travelDays)
    // 与计划页天气卡一致：逐日或预警至少取到一项才署名
    const snapshot = weatherSnapshot(plan.weather)
    const hasWeather = snapshot?.daily.status === "SUCCESS" || snapshot?.alerts.status === "SUCCESS"
    const authorities = [...new Set(plan.sources.map(source => source.authority).filter(Boolean))]

    // 筛选展示的代表性装备（优先随身必备与已妥装备，最多 6 项）
    let showcaseItems = plan.items.filter(
      (item) => !hideSkipped || item.state !== "SKIPPED"
    )
    // 排序：随身必备优先，已打包优先
    showcaseItems = showcaseItems.sort((a, b) => {
      if (a.section === "ESSENTIAL_CARRY" && b.section !== "ESSENTIAL_CARRY") return -1
      if (b.section === "ESSENTIAL_CARRY" && a.section !== "ESSENTIAL_CARRY") return 1
      if (a.state === "PACKED" && b.state !== "PACKED") return -1
      if (b.state === "PACKED" && a.state !== "PACKED") return 1
      return 0
    })
    const displayItems = showcaseItems.slice(0, 6)

    const themeStyles = { ...POSTER_THEMES[theme], ...POSTER_CARDS[theme] }

    // 圆环进度条几何计算
    const radius = 38
    const circumference = 2 * Math.PI * radius
    const strokeDashoffset = circumference - (percent / 100) * circumference

    return (
      <div
        ref={ref}
        style={{ width: "480px" }}
        className={`relative mx-auto rounded-3xl border-2 p-6 font-sans transition-colors select-none overflow-hidden ${themeStyles.container}`}
      >
        {/* 背景轻微几何水印装饰 */}
        <div className="pointer-events-none absolute -right-12 -top-12 h-44 w-44 rounded-full bg-current opacity-[0.03]" />
        <div className="pointer-events-none absolute -left-12 -bottom-12 h-44 w-44 rounded-full bg-current opacity-[0.03]" />

        {/* 顶部机票票头条 */}
        <div className="flex items-center justify-between pb-4 border-b border-dashed border-current/20">
          <div className="flex items-center gap-2">
            <span className="flex h-7 w-7 items-center justify-center rounded-lg bg-current/10 text-sm">
              <TransportIcon transportation={plan.transportation} />
            </span>
            <span className="text-xs font-semibold tracking-wider uppercase opacity-80">
              Omitless · 行李计划
            </span>
          </div>
          <div className="flex items-center gap-1.5 text-xs font-medium opacity-70">
            <span><Calendar aria-hidden="true" className="inline-icon" /> {plan.startDate}</span>
            <span>·</span>
            <span>{plan.travelDays} 天</span>
          </div>
        </div>

        {/* 核心航线与目的地大字 */}
        <div className="my-5 flex items-center justify-between">
          <div>
            <div className="flex items-baseline gap-3">
              <span className="text-3xl font-extrabold tracking-tight">
                {plan.departureCityName}
              </span>
              <span className="text-xl font-light opacity-50"><ArrowRight aria-hidden="true" className="inline-icon" /></span>
              <span className={`text-3xl font-extrabold tracking-tight ${themeStyles.accentText}`}>
                {plan.destinationCityName}
              </span>
            </div>
            <div className="mt-1.5 flex flex-wrap items-center gap-2 text-xs opacity-75">
              <span className="rounded-md bg-current/5 px-2 py-0.5">
                <Users aria-hidden="true" className="inline-icon" /> {travelerSummary(plan)}
              </span>
              <span className="rounded-md bg-current/5 px-2 py-0.5">
                {transitLabel(plan)}
              </span>
            </div>
          </div>
        </div>

        {/* 中部：环形进度仪表盘 + 目的地微气候 */}
        <div className="grid grid-cols-2 gap-3 my-4">
          {/* 环形进度卡片 */}
          <div className={`flex items-center gap-3.5 rounded-2xl border p-3.5 ${themeStyles.cardBg}`}>
            <div className="relative flex h-20 w-20 flex-shrink-0 items-center justify-center">
              <svg className="h-20 w-20 -rotate-90 transform" viewBox="0 0 100 100">
                <circle
                  cx="50"
                  cy="50"
                  r={radius}
                  stroke={themeStyles.meterBg}
                  strokeWidth="8"
                  fill="none"
                />
                <circle
                  cx="50"
                  cy="50"
                  r={radius}
                  stroke={themeStyles.meterFill}
                  strokeWidth="8"
                  strokeDasharray={circumference}
                  strokeDashoffset={strokeDashoffset}
                  strokeLinecap="round"
                  fill="none"
                  style={{ transition: "stroke-dashoffset 0.8s ease" }}
                />
              </svg>
              <div className="absolute flex flex-col items-center justify-center text-center">
                <span className="text-base font-extrabold leading-none tracking-tight">
                  {shownPercent}%
                </span>
                <span className="text-[9px] font-medium opacity-65 leading-tight mt-0.5">
                  已处理
                </span>
              </div>
            </div>
            <div className="flex flex-col justify-center">
              <span className="text-xs font-bold leading-tight">
                {shownPercent === 100 ? "整装待发" : "装箱准备中"}
              </span>
              <span className={`text-[11px] font-medium mt-1 leading-snug ${themeStyles.subText}`}>
                已装好 {packed} / 共 {total} 项
              </span>
              {skipped > 0 && (
                <span className="text-[10px] opacity-60 mt-0.5">
                  已跳过 {skipped} 项
                </span>
              )}
            </div>
          </div>

          {/* 目的地微气候卡片 */}
          <div className={`flex flex-col justify-between rounded-2xl border p-3.5 ${themeStyles.cardBg}`}>
            <div className="flex items-center justify-between text-xs font-semibold">
              <span className="flex items-center gap-1.5 opacity-80">
                <Cloud aria-hidden="true" className="h-3.5 w-3.5" />
                {plan.destinationCityName} 行程天气
              </span>
              <span className="text-base" aria-hidden="true">
                <WeatherIcon icon={weatherIcon} />
              </span>
            </div>
            <div className="my-1">
              {weatherDate && (
                <div className={`text-[11px] font-semibold tracking-tight leading-tight ${themeStyles.subText}`}>
                  {weatherDate}
                </div>
              )}
              <div className="text-xl font-black tracking-tight leading-snug whitespace-nowrap">
                {temp}
              </div>
              <div className={`text-xs font-medium truncate mt-0.5 ${themeStyles.subText}`}>
                {desc}{coverageLabel ? ` · ${coverageLabel}` : ""}
              </div>
            </div>
            <div className="text-[10px] opacity-60 truncate">
              {hasWeather ? "数据来源 · 和风天气" : "出发前请自行查看天气"}
            </div>
          </div>
        </div>

        {/* 装备精选打卡栏 (Showcase Items) */}
        <div className="my-4">
          <div className="mb-2.5 flex items-center justify-between">
            <span className="text-xs font-bold tracking-wide flex items-center gap-1.5 opacity-90">
              <Sparkles aria-hidden="true" className="h-3.5 w-3.5 text-amber-500" />
              物品预览（{displayItems.length} / 共 {total} 项）
            </span>
            <span className="text-[10px] opacity-60">
              AI 生成 · 仅供参考
            </span>
          </div>

          <div className="grid grid-cols-2 gap-2">
            {displayItems.map((item) => (
              <div
                key={item.id}
                className={`flex items-start gap-2 rounded-xl border p-2.5 transition ${themeStyles.cardBg}`}
              >
                <span className="text-lg flex-shrink-0 leading-none mt-0.5">
                  <ItemIcon category={item.category} size={24} className={themeStyles.accentText} />
                </span>
                <div className="min-w-0 flex-1">
                  <div className="flex items-center justify-between gap-1">
                    <span className="text-xs font-semibold truncate leading-tight">
                      {item.name}
                    </span>
                    <span className="text-[10px] font-bold rounded bg-current/10 px-1 py-px flex-shrink-0">
                      ×{item.quantity}
                    </span>
                  </div>
                  <div className="mt-1 flex items-center gap-1.5 text-[10px]">
                    <span
                      className={`inline-flex items-center gap-0.5 rounded px-1 py-px font-medium ${STATE_BADGES[item.state].style} ${item.state === "PACKED" ? themeStyles.accentText : ""}`}
                    >
                      {item.state === "SKIPPED"
                        ? <XCircle aria-hidden="true" className="h-2.5 w-2.5" />
                        : <CheckCircle2 aria-hidden="true" className="h-2.5 w-2.5" />}
                      {STATE_BADGES[item.state].label}
                    </span>
                    <span className="opacity-60 truncate">
                      {audienceLabel(item.audience)}
                    </span>
                  </div>
                  {item.citations && item.citations.length > 0 && (
                    <div className={`mt-1 text-[9px] ${themeStyles.accentText} flex items-center gap-0.5 truncate`}>
                      <Check aria-hidden="true" className="h-3 w-3" />
                      <span>官方依据</span>
                    </div>
                  )}
                </div>
              </div>
            ))}
          </div>
        </div>

        {/* 底部票根分割线与防伪信息 */}
        <div className="mt-5 pt-3.5 border-t border-dashed border-current/20 flex items-center justify-between">
          <div>
            <div className="flex items-center gap-1.5 text-xs font-black tracking-tight">
              <span className={`inline-block h-2 w-2 rounded-full ${themeStyles.accentBg}`} />
              Omitless
            </div>
            <div className="text-[9px] opacity-70 font-medium mt-0.5">
              清单编号：{tripNumber} · 以官方最新规定为准
            </div>
          </div>

          <div className="flex items-center gap-2 text-right">
            {/* 只署本计划实际引用的发布机构；自驾不检索运输规则，没有来源时都不署名 */}
            {plan.transportation !== "CAR" && authorities.length > 0 && (
              <div className="flex flex-col text-[8px] opacity-60">
                <span>依据：{authorities.slice(0, 2).join(" · ")}</span>
              </div>
            )}
            {/* 拟真指纹徽标 (Fingerprint / QR simulation) */}
            <div className="flex h-8 w-8 items-center justify-center rounded-lg border border-current/20 bg-current/5 text-xs font-mono">
              <ShieldCheck aria-hidden="true" size={20} />
            </div>
          </div>
        </div>
      </div>
    )
  }
)

SocialPoster.displayName = "SocialPoster"
