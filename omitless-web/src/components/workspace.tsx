import { AlertTriangle, BedDouble, Calendar, Compass, ExternalLink, Leaf, MessageSquare, Share2, ShieldCheck, Sparkles, Target, Users } from "lucide-react"
import { lazy, Suspense, useState } from "react"
import { AssistantPanel } from "@/components/assistant-panel"
import { TransportIcon } from "@/components/packing-icons"
import { ItemList } from "@/components/item-list"
import { NoticeCard } from "@/components/notice-card"
import { WeatherCard } from "@/components/weather-card"
import { itemProgress } from "@/lib/packing-progress"
import { groupSources } from "@/lib/sources"
import { transitLabel, travelerSummary } from "@/lib/trip-labels"
import { ACCOMMODATION_LABELS, ACTIVITY_LABELS, BAGGAGE_MODE_LABELS, SPECIAL_NEED_LABELS, TRIP_PURPOSE_LABELS, type PackingPlanVO } from "@/lib/types"

// 海报导出依赖 html-to-image 与画布模板，点开导出弹窗时才按需加载
const ExportPosterModal = lazy(() => import("@/components/export/export-poster-modal").then(module => ({ default: module.ExportPosterModal })))

const CHIP = "inline-flex shrink-0 items-center gap-1.5 px-3 py-1.5 whitespace-nowrap rounded-xl bg-black/[0.03] dark:bg-white/[0.06] border border-black/[0.05] dark:border-white/[0.08] text-xs font-medium text-neutral-700 dark:text-neutral-300"
const CHIP_ICON = "w-3.5 h-3.5 text-neutral-400"

export function Workspace({ plan, generated = false, elapsedMs }: { plan: PackingPlanVO; generated?: boolean; elapsedMs?: number }) {
  const [isExportOpen, setIsExportOpen] = useState(false)
  const { total, packed, skipped, processed, remaining, status, percent } = itemProgress(plan.items)
  const sources = groupSources(plan.sources)
  const notices = plan.complianceNotices
  // 摘要未通过原文核对的提醒不算可核验，单独提示直接看原文
  const unverifiedNotices = notices.filter(notice => notice.verified === false).length
  const citedNotices = notices.filter(notice => notice.citations.length > 0 && notice.verified !== false).length
  const transit = transitLabel(plan) + (plan.baggageMode ? ` · ${BAGGAGE_MODE_LABELS[plan.baggageMode] ?? plan.baggageMode}` : "")
  const travelers = travelerSummary(plan)
  const degradations: Record<string, string> = {
    WEATHER_UNAVAILABLE: "天气暂未获取，清单未参考实时天气，出发前请自行核对。",
    NOTICE_UNVERIFIED: "部分合规提醒的 AI 摘要未通过官方原文核对，已改为展示所引原文或从计划中删除；请以官方原文为准。",
  }

  return (
    <div className="space-y-6">
      {/* 页头与新建页、历史页一致：小标题、h1 与说明；刚生成时小标题换成完成提示 */}
      <header className="page-head">
        <p className="overline">
          {generated
            ? <span className="pill green">AI 生成完成 · 已保存{elapsedMs !== undefined ? ` · 用时 ${(elapsedMs / 1000).toFixed(1)} 秒` : ""}</span>
            : "出发前，逐项准备妥当"}
        </p>
        <h1>行李计划</h1>
        <p>勾选已装好的物品，进度随时保存；合规提醒附官方原文，可随时核对。</p>
      </header>

      {/* 1. Bento 智能中枢 */}
      <div className="grid grid-cols-12 gap-4 lg:gap-5">
        {/* Tile 1：航程与环境光中枢 */}
        <section className={`min-w-0 col-span-12 lg:col-span-8 relative overflow-hidden rounded-[32px] glass-panel p-5 sm:p-8 mode-${plan.transportation.toLowerCase()}`}>
          <div className="absolute -top-32 -left-20 w-96 h-96 rounded-full bg-brand/10 blur-3xl pointer-events-none" />
          <div className="absolute -bottom-32 -right-16 w-80 h-80 rounded-full bg-mode/15 blur-3xl pointer-events-none" />

          <div className="relative z-10 flex items-center justify-between gap-3 mb-3 sm:mb-6">
            <div className="inline-flex items-center gap-1.5 px-3 py-1 rounded-full bg-brand/10 border border-brand/20 text-brand text-xs font-semibold">
              <ShieldCheck aria-hidden="true" className="w-3.5 h-3.5" />
              <span>
                {plan.transportation === "CAR" ? "自驾出行 · 无需核对运输规则"
                  : sources.length > 0 ? `已匹配 ${sources.length} 份官方运输规则` : "未附官方运输规则"}
              </span>
            </div>
            {/* 导出是辅助操作，只放图标按钮，和规则徽章同一行，首屏不和勾选清单抢注意力 */}
            <button type="button" onClick={() => setIsExportOpen(true)} className="btn icon-only shrink-0" aria-label="导出图片" title="导出图片">
              <Share2 aria-hidden="true" className="icon" />
            </button>
          </div>

          {/* 出发地、目的地的小标签只留给读屏，城市名同一行，天数和交通图标合成中间的胶囊 */}
          <div className="relative z-10 flex items-center gap-3 sm:gap-8 mb-3 sm:mb-6">
            <p className="min-w-0 text-xl sm:text-4xl font-extrabold tracking-tight text-neutral-900 dark:text-white break-all">
              <span className="sr-only">出发地</span>{plan.departureCityName}
            </p>
            <div className="flex-1 flex items-center min-w-16">
              <div aria-hidden="true" className="h-[2px] flex-1 bg-gradient-to-r from-neutral-200 dark:from-neutral-700 to-mode/70 rounded-full" />
              <span className="mx-2 inline-flex shrink-0 items-center gap-1 rounded-full bg-mode px-2.5 py-1 text-[11px] font-semibold text-[var(--bg)] shadow-md shadow-mode/30">
                <TransportIcon transportation={plan.transportation} className="!w-3.5 !h-3.5" />{plan.travelDays} 天
              </span>
              <div aria-hidden="true" className="h-[2px] flex-1 bg-gradient-to-r from-mode/70 to-neutral-200 dark:to-neutral-700 rounded-full" />
            </div>
            <p className="min-w-0 text-right text-xl sm:text-4xl font-extrabold tracking-tight text-neutral-900 dark:text-white break-all">
              <span className="sr-only">目的地</span>{plan.destinationCityName}
            </p>
          </div>

          {/* 手机上标签不换行、横向滑动，右侧渐隐提示还有内容；sm 起照常换行 */}
          <div className="relative z-10 -mx-5 px-5 sm:mx-0 sm:px-0 flex items-center gap-2 overflow-x-auto [scrollbar-width:none] [mask-image:linear-gradient(to_right,black_calc(100%-24px),transparent)] sm:flex-wrap sm:overflow-visible sm:[mask-image:none]">
            {/* 天数已在航线中间显示，这里只写出发日期 */}
            <span className={CHIP}><Calendar aria-hidden="true" className={CHIP_ICON} />{plan.startDate} 出发</span>
            <span className={CHIP}><TransportIcon transportation={plan.transportation} className={CHIP_ICON} />{transit}</span>
            <span className={CHIP}>
              <Users aria-hidden="true" className={CHIP_ICON} />
              {travelers}
            </span>
            <span className={CHIP}><Compass aria-hidden="true" className={CHIP_ICON} />{TRIP_PURPOSE_LABELS[plan.tripPurpose] ?? plan.tripPurpose}</span>
            {plan.accommodation && (
              <span className={CHIP}><BedDouble aria-hidden="true" className={CHIP_ICON} />{ACCOMMODATION_LABELS[plan.accommodation] ?? plan.accommodation}</span>
            )}
            {plan.activityTags.length > 0 && (
              <span className={CHIP}><Target aria-hidden="true" className={CHIP_ICON} />{plan.activityTags.map(tag => ACTIVITY_LABELS[tag] ?? tag).join(" · ")}</span>
            )}
            {plan.specialNeeds.length > 0 && (
              <span className={CHIP}><Leaf aria-hidden="true" className={CHIP_ICON} />{plan.specialNeeds.map(need => SPECIAL_NEED_LABELS[need] ?? need).join(" · ")}</span>
            )}
          </div>
          {plan.note && (
            <p className="relative z-10 mt-3 sm:mt-4 text-xs text-neutral-500 dark:text-neutral-400 leading-relaxed flex items-start gap-1.5">
              <MessageSquare aria-hidden="true" className="w-3.5 h-3.5 mt-0.5 shrink-0" />补充说明：{plan.note}
            </p>
          )}
        </section>

        {/* Tile 2：环形装箱进度 */}
        <section className="min-w-0 col-span-12 lg:col-span-4 rounded-[32px] glass-panel p-5 sm:p-6 flex items-center justify-between gap-4" role="status">
          <div className="min-w-0">
            <span className="text-[11px] font-semibold tracking-wider text-neutral-400 block mb-1">当前装箱进度</span>
            <div className="text-2xl font-black tabular-nums text-neutral-900 dark:text-white">
              {packed} <span className="text-sm font-normal text-neutral-400">/ {total} 项已装好</span>
            </div>
            <span className="text-xs text-brand font-semibold mt-2 block">{status}</span>
            <span className="text-xs text-neutral-400 mt-1 block leading-relaxed">
              {processed} / {total} 项已处理 · 已装好 {packed} 项 · 待准备 {remaining} 项 · 已跳过 {skipped} 项
            </span>
          </div>
          <ProgressRing percent={percent} />
        </section>

        {/* Tile 3：合规提醒概览，数据取自本计划的合规提醒；民航、铁路用交通方式色，自驾没有提醒，保持品牌色 */}
        <section className={`min-w-0 col-span-12 ${plan.packingTips.length > 0 ? "sm:col-span-6" : ""} rounded-[32px] glass-panel p-5 sm:p-6 flex flex-col justify-between gap-3 ${plan.transportation === "CAR" ? "" : `mode-${plan.transportation.toLowerCase()}`}`}>
          <div>
            <div className="flex items-center gap-2 mb-2">
              <ShieldCheck aria-hidden="true" className={`w-4 h-4 ${plan.transportation === "CAR" ? "text-brand" : "text-mode"}`} />
              <h2 className="text-sm font-bold text-neutral-900 dark:text-white">
                合规提醒概览
              </h2>
            </div>
            <p className="text-xs text-neutral-500 dark:text-neutral-400 leading-relaxed">
              {plan.transportation === "CAR"
                ? "自驾出行，不涉及航空与铁路携带规则。"
                : notices.length === 0
                ? "本次没有额外合规提醒。"
                : citedNotices > 0 || unverifiedNotices > 0
                ? <>本次共 <strong className="text-neutral-900 dark:text-white tabular-nums">{notices.length}</strong> 条提醒，其中 <strong className="text-neutral-900 dark:text-white tabular-nums">{citedNotices}</strong> 条可对照原文核验{unverifiedNotices > 0 && <>，<strong className="text-neutral-900 dark:text-white tabular-nums">{unverifiedNotices}</strong> 条请直接查看原文</>}。</>
                : <>本次共 <strong className="text-neutral-900 dark:text-white tabular-nums">{notices.length}</strong> 条提醒，均未附原文出处。</>}
            </p>
          </div>
          {plan.transportation !== "CAR" && notices.length > 0 && (
            <div className="flex items-center gap-1.5 flex-wrap">
              {/* 摘要未通过原文核对的提醒用琥珀色并加图标，不只靠颜色区分 */}
              {notices.slice(0, 3).map((notice, index) => (
                <a
                  key={index}
                  href="#plan-notices"
                  className={`inline-flex items-center gap-1 text-[11px] font-semibold px-2 py-0.5 rounded-md border hover:no-underline ${notice.verified === false
                    ? "bg-amber/15 text-amber border-amber/30 hover:bg-amber/20"
                    : "bg-mode/15 text-mode border-mode/30 hover:bg-mode/20"}`}
                >
                  {notice.verified === false && <AlertTriangle aria-hidden="true" className="w-3 h-3" />}
                  {notice.title?.trim() || `合规提醒 ${index + 1}`}
                  {notice.verified === false && <span className="sr-only">（摘要未通过原文核对）</span>}
                </a>
              ))}
              {notices.length > 3 && <span className="text-[11px] text-neutral-400">等 {notices.length} 条</span>}
            </div>
          )}
        </section>

        {/* Tile 4：AI 出行锦囊 */}
        {plan.packingTips.length > 0 && (
          <section className="min-w-0 col-span-12 sm:col-span-6 rounded-[32px] glass-panel p-5 sm:p-6 flex flex-col justify-between gap-3 relative overflow-hidden">
            <div className="absolute -bottom-24 -right-16 w-64 h-64 rounded-full bg-violet/10 blur-3xl pointer-events-none" />
            <div className="relative z-10">
              <div className="flex items-center gap-2 mb-2">
                <Sparkles aria-hidden="true" className="w-4 h-4 text-violet" />
                <h2 className="text-sm font-bold text-neutral-900 dark:text-white">AI 出行锦囊</h2>
              </div>
              <ul className="space-y-1.5">
                {plan.packingTips.map((tip, index) => (
                  <li key={index} className="flex gap-1.5 text-xs text-neutral-600 dark:text-neutral-400 leading-relaxed">
                    <span aria-hidden="true" className="text-violet">•</span><span>{tip}</span>
                  </li>
                ))}
              </ul>
            </div>
            <p className="relative z-10 text-xs text-neutral-400 border-t border-black/[0.05] dark:border-white/[0.06] pt-3">
              建议基于生成时的出行信息，不随清单修改自动更新；请确认适用条件后调整。
            </p>
          </section>
        )}
      </div>

      {plan.degradationCodes.map(code => (
        <div className="alert warn !mb-0" role="status" key={code}>
          {degradations[code] ?? "部分辅助信息未能获取，请在出发前自行核对。"}
        </div>
      ))}

      {/* 2. 主体工作台：左侧收纳检查流 + 右侧气象与安规 */}
      <div className="grid grid-cols-12 gap-6 items-start">
        <div className="min-w-0 col-span-12 lg:col-span-8 space-y-5">
          <ItemList planId={plan.id} items={plan.items} sources={plan.sources} travelers={plan} />

          {sources.length > 0 && (
            <details className="sources" open>
              <summary className="sidebar-header">
                <ShieldCheck aria-hidden="true" className="icon" />
                官方运输规则 · {sources.length} 份
              </summary>
              <ol className="source-list">
                {sources.map((source, index) => (
                  <li className="source" id={`source-${index}`} tabIndex={-1} key={source.sourceId}>
                    <span className="num">{index + 1}</span>
                    <div>
                      <strong>{source.title}</strong>
                      <p className="source-meta">{[source.authority, source.documentVersion].filter(Boolean).join(" · ")}</p>
                    </div>
                    {source.sourceUrl.startsWith("https://") && (
                      <a className="btn-pill" href={source.sourceUrl} target="_blank" rel="noreferrer">
                        查看原文<ExternalLink aria-hidden="true" className="icon" />
                      </a>
                    )}
                  </li>
                ))}
              </ol>
            </details>
          )}
        </div>

        <aside className="sidecars-area">
          <AssistantPanel plan={plan} />
          <WeatherCard plan={plan} />
          <NoticeCard plan={plan} />
        </aside>
      </div>

      {isExportOpen && (
        <Suspense fallback={null}>
          <ExportPosterModal isOpen={isExportOpen} onClose={() => setIsExportOpen(false)} plan={plan} />
        </Suspense>
      )}
    </div>
  )
}

const RING_RADIUS = 32
const RING_LENGTH = 2 * Math.PI * RING_RADIUS

// 已处理（已装好与已跳过）占全部物品的比例
function ProgressRing({ percent }: { percent: number }) {
  const rounded = Math.round(percent)
  return (
    <div className="relative w-20 h-20 shrink-0 flex items-center justify-center" role="progressbar" aria-label="已处理比例" aria-valuemin={0} aria-valuemax={100} aria-valuenow={rounded}>
      <svg className="w-20 h-20 -rotate-90" viewBox="0 0 80 80" aria-hidden="true">
        {/* 进度弧与主按钮同款松林绿到青绿渐变；stop-color 用内联样式才能取 CSS 变量 */}
        <defs>
          <linearGradient id="progress-ring-gradient" x1="0" y1="0" x2="1" y2="1">
            <stop offset="0%" style={{ stopColor: "var(--brand)" }} />
            <stop offset="100%" style={{ stopColor: "var(--brand-teal)" }} />
          </linearGradient>
        </defs>
        <circle cx="40" cy="40" r={RING_RADIUS} className="stroke-black/[0.06] dark:stroke-white/[0.08]" strokeWidth="7" fill="none" />
        <circle
          cx="40" cy="40" r={RING_RADIUS} stroke="url(#progress-ring-gradient)"
          className="transition-[stroke-dashoffset] duration-500"
          strokeWidth="7" strokeDasharray={RING_LENGTH} strokeDashoffset={RING_LENGTH * (1 - percent / 100)} strokeLinecap="round" fill="none"
        />
      </svg>
      {/* 环内写明口径，避免与左侧“已装好”计数对不上 */}
      <span className="absolute flex flex-col items-center leading-none">
        <span className="text-sm font-black tabular-nums text-neutral-900 dark:text-white">{rounded}%</span>
        <span className="text-[10px] text-neutral-400 mt-0.5">已处理</span>
      </span>
    </div>
  )
}
