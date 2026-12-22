import { AlertTriangle, ChevronLeft, ChevronRight, Droplets, Sun } from "lucide-react"
import { useCallback, useEffect, useId, useRef, useState } from "react"
import { WeatherIcon } from "@/components/packing-icons"
import type { DailyWeather, PackingPlanVO, WeatherIconKey } from "@/lib/types"
import {
  alertLevel, dailyCondition, displayTemperature, formatAlertTime, formatPrecipitation, formatTemperature, precipitationHint, uvHint, weatherIconForText, weatherSnapshot,
} from "@/lib/weather"

// 按天气自适应的环境光晕与状态徽章色相
const AURAS: Record<WeatherIconKey, { glow: string; badge: string; icon: string }> = {
  SUN: { glow: "from-amber-500/25 via-orange-400/10 to-transparent", badge: "bg-amber-500/10 text-amber-600 dark:text-amber-400 border-amber-500/20", icon: "text-amber-500" },
  RAIN: { glow: "from-blue-600/25 via-cyan-500/10 to-transparent", badge: "bg-sky-500/10 text-sky-600 dark:text-sky-400 border-sky-500/20", icon: "text-sky-500" },
  THUNDERSTORM: { glow: "from-purple-600/25 via-indigo-500/10 to-transparent", badge: "bg-purple-500/10 text-purple-600 dark:text-purple-400 border-purple-500/20", icon: "text-purple-500" },
  SNOW: { glow: "from-indigo-400/20 via-sky-300/15 to-transparent", badge: "bg-blue-400/10 text-blue-500 dark:text-blue-300 border-blue-400/20", icon: "text-sky-400" },
  CLOUD: { glow: "from-slate-400/20 via-slate-300/10 to-transparent", badge: "bg-slate-500/10 text-slate-600 dark:text-slate-300 border-slate-500/20", icon: "text-slate-500" },
  PARTLY_CLOUDY: { glow: "from-teal-500/20 via-emerald-400/10 to-transparent", badge: "bg-emerald-500/10 text-emerald-600 dark:text-emerald-400 border-emerald-500/20", icon: "text-teal-500" },
}

const METRIC = "px-2.5 py-1 rounded-xl bg-black/[0.03] dark:bg-white/[0.06] border border-black/[0.05] dark:border-white/[0.08]"

function shortCondition(day: DailyWeather): string {
  return day.conditionDay ?? day.conditionNight ?? "未提供"
}

function percent(value: number | null): string {
  return value === null ? "--" : `${Math.round(value * 100)}%`
}

export function WeatherCard({ plan }: { plan: PackingPlanVO }) {
  const weather = weatherSnapshot(plan.weather)
  const days = weather?.daily.status === "SUCCESS" ? weather.daily.data : []
  const [selectedIndex, setSelectedIndex] = useState(0)
  const current = days[selectedIndex] ?? days[0]
  // 逐日或预警至少取到一项才署名数据来源，全部未获取时不写“由和风天气提供”
  const hasWeatherData = weather?.daily.status === "SUCCESS" || weather?.alerts.status === "SUCCESS"
  const missingDays = plan.travelDays - days.length

  // 逐日列表两侧是否还有没露出的日期，决定箭头是否可点和哪一侧渐隐；挂载前按一屏四张估计
  const listId = useId()
  const listRef = useRef<HTMLUListElement>(null)
  const [more, setMore] = useState({ start: false, end: days.length > 4 })
  const updateMore = useCallback(() => {
    const list = listRef.current
    if (!list) return
    const max = list.scrollWidth - list.clientWidth
    setMore({ start: list.scrollLeft > 1, end: list.scrollLeft < max - 1 })
  }, [])
  useEffect(() => {
    updateMore()
    const list = listRef.current
    if (!list) return
    const observer = new ResizeObserver(updateMore)
    observer.observe(list)
    return () => observer.disconnect()
  }, [days.length, updateMore])
  // 每次滚动一屏，即四张卡片
  const scrollDays = (direction: 1 | -1) => {
    const list = listRef.current
    if (!list) return
    const reduceMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches
    list.scrollBy({ left: direction * list.clientWidth, behavior: reduceMotion ? "auto" : "smooth" })
  }
  const fade = more.start && more.end ? "both" : more.start ? "start" : more.end ? "end" : undefined
  const iconKey: WeatherIconKey = current ? weatherIconForText(dailyCondition(current)) : "CLOUD"
  const aura = AURAS[iconKey]
  const hints = current
    ? [
        { key: "uv", icon: <Sun aria-hidden="true" className="w-3.5 h-3.5 text-amber-500 shrink-0 mt-px" />, text: uvHint(current.uvIndexMax), detail: current.uvIndexMax !== null ? `UV ${current.uvIndexMax}` : "" },
        { key: "rain", icon: <Droplets aria-hidden="true" className="w-3.5 h-3.5 text-sky-500 shrink-0 mt-px" />, text: precipitationHint(current) ?? "降水未提供", detail: precipitationHint(current) ? formatPrecipitation(current) : "" },
      ].filter(hint => hint.text)
    : []

  return (
    <section className="sidebar-card weather-card relative overflow-hidden">
      <div className={`absolute -top-20 -right-20 w-64 h-64 rounded-full bg-gradient-to-br ${aura.glow} blur-3xl pointer-events-none animate-aura`} aria-hidden="true" />

      {/* 头部：城市与当日天气徽章 */}
      <div className="relative z-10 flex items-start justify-between gap-3 mb-4">
        <div className="min-w-0">
          <div className="flex items-center gap-2 flex-wrap">
            <h2 className="text-base font-semibold text-neutral-900 dark:text-white">{plan.destinationCityName} 天气预报</h2>
            {current && (
              <span className={`text-[11px] font-semibold px-2 py-0.5 rounded-full border ${aura.badge}`}>{shortCondition(current)}</span>
            )}
          </div>
        </div>
        <WeatherIcon icon={iconKey} className={`!w-6 !h-6 shrink-0 ${aura.icon}`} />
      </div>

      {weather?.alerts.status !== "SUCCESS" ? (
        <p className="relative z-10 mb-4 text-xs text-neutral-400">气象预警暂未获取</p>
      ) : weather.alerts.data.length > 0 && (
        <div className="weather-alert" role="alert">
          <span className="sr-only">生成时有效的行程相关预警</span>
          {weather.alerts.data.map(alert => (
            <div key={alert.id} className="flex items-start gap-2.5">
              <AlertTriangle aria-hidden="true" className="w-4 h-4 text-amber-500 shrink-0 mt-0.5" />
              <div className="min-w-0">
                <strong className="font-semibold text-neutral-900 dark:text-neutral-100 block">{alert.title}</strong>
                <p className="text-neutral-500 dark:text-neutral-400 mt-0.5">
                  {alertLevel(alert)} · {formatAlertTime(alert.effectiveAt)} 至 {formatAlertTime(alert.expiresAt)}
                </p>
              </div>
            </div>
          ))}
        </div>
      )}

      {weather?.daily.status !== "SUCCESS" ? (
        <p className="relative z-10 text-xs text-neutral-400">逐日预报暂未获取</p>
      ) : !current ? (
        <p className="relative z-10 text-xs text-neutral-400">行程日期尚未进入预报范围</p>
      ) : (
        <>
          {/* 选中日的大字温度与紫外线、降水概率 */}
          <div className="relative z-10 flex items-center justify-between gap-3 mb-3 flex-wrap">
            <div className="flex items-baseline gap-1">
              <span className="text-4xl font-extrabold tracking-tighter tabular-nums text-neutral-900 dark:text-white">{displayTemperature(current.tempMax)}°</span>
              <span className="text-lg font-medium text-neutral-400 tabular-nums">/ {displayTemperature(current.tempMin)}°</span>
            </div>
            <div className="flex items-center gap-2 text-xs">
              <div className={METRIC}>
                <span className="text-[11px] text-neutral-400 block">紫外线</span>
                <span className="font-semibold tabular-nums text-neutral-800 dark:text-neutral-200">UV {current.uvIndexMax ?? "--"}</span>
              </div>
              <div className={METRIC}>
                <span className="text-[11px] text-neutral-400 block">降水概率</span>
                <span className="font-semibold tabular-nums text-neutral-800 dark:text-neutral-200">{percent(current.precipitationProbability)}</span>
              </div>
            </div>
          </div>
          <p className="relative z-10 text-xs text-neutral-500 dark:text-neutral-400 mb-3">
            {current.date} · {dailyCondition(current)} · {formatTemperature(current)}
          </p>

          {/* 紫外线与降水提示 */}
          {hints.length > 0 && (
            <ul className="relative z-10 mb-5 space-y-1.5">
              {hints.map(hint => (
                <li key={hint.key} className="flex items-start gap-2 p-2.5 rounded-xl bg-black/[0.02] dark:bg-white/[0.04] border border-black/[0.05] dark:border-white/[0.06] text-xs">
                  {hint.icon}
                  <span className="text-neutral-700 dark:text-neutral-300">
                    {hint.text}
                    {hint.detail && <span className="text-neutral-400"> · {hint.detail}</span>}
                  </span>
                </li>
              ))}
            </ul>
          )}

          {/* 逐日气象切片，横向排列，一屏四张；放不下时用箭头或滑动翻看，有更多日期的一侧渐隐 */}
          <div className="relative z-10">
            <div className="flex items-center justify-between gap-2 mb-2 min-h-8">
              <span className="text-[11px] font-semibold text-neutral-400 tracking-wider">逐日气象</span>
              {(more.start || more.end) && (
                <div className="flex items-center gap-1">
                  <button type="button" className="weather-scroll-btn" aria-label="查看前面的日期" aria-controls={listId} disabled={!more.start} onClick={() => scrollDays(-1)}>
                    <ChevronLeft aria-hidden="true" />
                  </button>
                  <button type="button" className="weather-scroll-btn" aria-label="查看后面的日期" aria-controls={listId} disabled={!more.end} onClick={() => scrollDays(1)}>
                    <ChevronRight aria-hidden="true" />
                  </button>
                </div>
              )}
            </div>
            <ul className="weather-daily-list" id={listId} ref={listRef} data-fade={fade} onScroll={updateMore}>
              {days.map((day, index) => {
                const selected = day === current
                return (
                  <li key={day.date} className="shrink-0 w-[calc((100%-1.5rem)/4)] min-w-[72px]">
                    <button
                      type="button"
                      className="weather-daily-row"
                      aria-pressed={selected}
                      onClick={() => setSelectedIndex(index)}
                    >
                      <span className="text-[11px] text-neutral-500 dark:text-neutral-400 tabular-nums">{day.date.slice(5)}</span>
                      <WeatherIcon icon={weatherIconForText(dailyCondition(day))} className={`!w-4 !h-4 ${selected ? "text-neutral-900 dark:text-white" : "text-neutral-400"}`} />
                      <span className="text-xs font-semibold text-neutral-800 dark:text-neutral-200 truncate max-w-full">{shortCondition(day)}</span>
                      <span className="text-[11px] font-bold tabular-nums text-neutral-600 dark:text-neutral-300">{displayTemperature(day.tempMax)}°/{displayTemperature(day.tempMin)}°</span>
                      <span className="flex items-center gap-1.5 text-[11px] tabular-nums text-neutral-400">
                        <span className="inline-flex items-center gap-0.5"><Sun aria-hidden="true" className="w-2.5 h-2.5 text-amber-500" />{day.uvIndexMax ?? "--"}</span>
                        <span className="inline-flex items-center gap-0.5"><Droplets aria-hidden="true" className="w-2.5 h-2.5 text-sky-500" />{percent(day.precipitationProbability)}</span>
                      </span>
                    </button>
                  </li>
                )
              })}
            </ul>
            {missingDays > 0 && <p className="mt-2 text-[11px] text-neutral-400">其余 {missingDays} 天暂无预报</p>}
          </div>
        </>
      )}

      {/* 数据来源署名放在卡片底部，与 AI 出行锦囊卡的落款一致 */}
      {hasWeatherData && (
        <p className="relative z-10 mt-4 pt-3 border-t border-black/[0.05] dark:border-white/[0.06] text-xs text-neutral-400">
          气象数据由{" "}
          <a href="https://www.qweather.com/" target="_blank" rel="noopener noreferrer" className="font-semibold text-brand">
            和风天气<span className="sr-only">（在新标签页打开）</span>
          </a>
          {" "}提供
        </p>
      )}
    </section>
  )
}
