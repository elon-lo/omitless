import React from "react"
import {
  AlertCircle,
  ArrowRight,
  BedDouble,
  Calendar,
  CheckCircle2,
  Circle,
  Cloud,
  Compass,
  Leaf,
  Lightbulb,
  ListChecks,
  Sparkles,
  Target,
  Users,
  XCircle,
} from "lucide-react"
import { TransportIcon, WeatherIcon, ItemIcon, SectionIcon } from "@/components/packing-icons"
import { parseWeather } from "@/lib/weather"
import { itemProgress } from "@/lib/packing-progress"
import {
  SECTION_LABELS,
  ACCOMMODATION_LABELS,
  ACTIVITY_LABELS,
  BAGGAGE_MODE_LABELS,
  SPECIAL_NEED_LABELS,
  TRIP_PURPOSE_LABELS,
  type Section,
  type PackingPlanVO,
  type PackingItemVO,
  audienceLabel,
} from "@/lib/types"
import { transitLabel, travelerSummary } from "@/lib/trip-labels"
import { POSTER_THEMES, displayPercent, formatTripNumber, type PosterTheme } from "./social-poster"

const LONG_IMAGE_CARDS: Record<PosterTheme, { cardBg: string; sectionHeader: string; noticeBg: string; tipBg: string }> = {
  paper: {
    cardBg: "bg-white/90 border-[#E4DCD0] shadow-2xs",
    sectionHeader: "bg-[#F0EBE1] text-[#1C2E27] border-[#E2DAD0]",
    noticeBg: "bg-[#FFF9EE] border-[#F2E3C6] text-[#8C5D1E]",
    tipBg: "bg-[#F2F8F5] border-[#D4E8DE] text-[#1B5343]",
  },
  clean: {
    cardBg: "bg-[#F8FAFC] border-[#E2E8F0] shadow-2xs",
    sectionHeader: "bg-[#F1F5F9] text-[#0F172A] border-[#E2E8F0]",
    noticeBg: "bg-[#FFFBEB] border-[#FDE68A] text-[#92400E]",
    tipBg: "bg-[#F0FDF4] border-[#BBF7D0] text-[#166534]",
  },
  slate: {
    cardBg: "bg-[#192A23] border-[#253D32] shadow-2xs",
    sectionHeader: "bg-[#1E332A] text-[#E8F2EC] border-[#284537]",
    noticeBg: "bg-[#262417] border-[#473B1B] text-[#E5B55D]",
    tipBg: "bg-[#162A20] border-[#234A36] text-[#74C69D]",
  },
}

interface ChecklistLongImageProps {
  plan: PackingPlanVO
  theme?: PosterTheme
  hideSkipped?: boolean
}

export const ChecklistLongImage = React.forwardRef<HTMLDivElement, ChecklistLongImageProps>(
  ({ plan, theme = "paper", hideSkipped = true }, ref) => {
    // 规范行程单号（如 OL-2609-0025）
    const tripNumber = formatTripNumber(plan.id, plan.startDate)
    // 过滤与分组物品
    const validItems = plan.items.filter(
      (item) => !hideSkipped || item.state !== "SKIPPED"
    )

    const progress = itemProgress(plan.items)
    const { total, packed, skipped } = progress
    const shownPercent = displayPercent(progress)

    const { temp, desc, icon: weatherIcon, date: weatherDate, coverageLabel } = parseWeather(plan.weather, plan.travelDays)

    // 按分区组织数据
    const sectionOrder: Section[] = ["ESSENTIAL_CARRY", "WEARABLE", "IN_LUGGAGE"]

    const itemsBySection: Record<Section, PackingItemVO[]> = {
      ESSENTIAL_CARRY: [],
      WEARABLE: [],
      IN_LUGGAGE: [],
    }

    validItems.forEach((item) => {
      if (itemsBySection[item.section]) {
        itemsBySection[item.section].push(item)
      } else {
        itemsBySection.IN_LUGGAGE.push(item)
      }
    })

    const themeStyles = { ...POSTER_THEMES[theme], ...LONG_IMAGE_CARDS[theme] }

    return (
      <div
        ref={ref}
        style={{ width: "560px" }}
        className={`relative mx-auto rounded-3xl border-2 p-7 font-sans transition-colors select-none ${themeStyles.container}`}
      >
        {/* 顶部标题区 */}
        <div className="border-b border-dashed border-current/20 pb-5">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-current/10 text-base">
                <ListChecks aria-hidden="true" className="h-5 w-5" />
              </span>
              <div>
                <span className="text-xs font-bold tracking-wider uppercase opacity-80">
                  Omitless · 清单长图
                </span>
                <div className="text-[10px] opacity-70 font-medium">
                  清单编号：{tripNumber} · 离线也能查看
                </div>
              </div>
            </div>
            <div className="flex items-center gap-1 rounded-full border border-current/15 px-2.5 py-1 text-xs font-semibold">
              <Sparkles aria-hidden="true" className={`h-3.5 w-3.5 ${themeStyles.accentText}`} />
              <span>AI 生成 · 仅供参考</span>
            </div>
          </div>

          {/* 航程路线大字 */}
          <div className="mt-4 flex items-baseline gap-2.5">
            <span className="text-2xl font-extrabold tracking-tight">
              {plan.departureCityName}
            </span>
            <span className="text-lg opacity-40 font-light"><ArrowRight aria-hidden="true" className="inline-icon" /></span>
            <span className={`text-2xl font-extrabold tracking-tight ${themeStyles.accentText}`}>
              {plan.destinationCityName}
            </span>
            <span className="ml-2 text-xs font-semibold rounded-md bg-current/10 px-2 py-0.5">
              {plan.travelDays} 天
            </span>
          </div>

          {/* 行程标签栏 */}
          <div className="mt-2.5 flex flex-wrap items-center gap-1.5 text-xs">
            <span className="rounded-md bg-current/5 px-2 py-0.5 font-medium">
              <Calendar aria-hidden="true" className="inline-icon" /> {plan.startDate}
            </span>
            <span className="rounded-md bg-current/5 px-2 py-0.5 font-medium">
              <Users aria-hidden="true" className="inline-icon" /> {travelerSummary(plan)}
            </span>
            <span className="rounded-md bg-current/5 px-2 py-0.5 font-medium">
              <TransportIcon transportation={plan.transportation} className="inline-icon" />
              {transitLabel(plan)}
              {plan.baggageMode && ` · ${BAGGAGE_MODE_LABELS[plan.baggageMode] ?? plan.baggageMode}`}
            </span>
            <span className="rounded-md bg-current/5 px-2 py-0.5 font-medium">
              <Compass aria-hidden="true" className="inline-icon" /> {TRIP_PURPOSE_LABELS[plan.tripPurpose] ?? plan.tripPurpose}
            </span>
            {plan.accommodation && (
              <span className="rounded-md bg-current/5 px-2 py-0.5 font-medium">
                <BedDouble aria-hidden="true" className="inline-icon" /> {ACCOMMODATION_LABELS[plan.accommodation] ?? plan.accommodation}
              </span>
            )}
            {plan.activityTags?.map((tag) => (
              <span key={tag} className="rounded-md bg-current/5 px-2 py-0.5 font-medium">
                <Target aria-hidden="true" className="inline-icon" /> {ACTIVITY_LABELS[tag] ?? tag}
              </span>
            ))}
            {plan.specialNeeds?.map((need) => (
              <span key={need} className="rounded-md bg-current/5 px-2 py-0.5 font-medium">
                <Leaf aria-hidden="true" className="inline-icon" /> {SPECIAL_NEED_LABELS[need] ?? need}
              </span>
            ))}
          </div>

          {/* 天气条 */}
          <div className={`mt-3 flex items-center justify-between rounded-xl border p-2.5 text-xs ${themeStyles.cardBg}`}>
            <div className="flex items-center gap-2">
              <Cloud aria-hidden="true" className="h-4 w-4 opacity-75" />
              <span className="font-semibold">{plan.destinationCityName} 行程天气：</span>
              <span className="font-bold">{weatherDate ? `${weatherDate} ` : ""}{temp}</span>
              <span className="opacity-80">({desc}{coverageLabel ? ` · ${coverageLabel}` : ""})</span>
            </div>
            <span className="text-base" aria-hidden="true">
              <WeatherIcon icon={weatherIcon} />
            </span>
          </div>
        </div>

        {/* 核心装箱进度概览条 */}
        <div className="my-4 flex items-center justify-between rounded-2xl border p-3.5 bg-current/3">
          <div>
            {/* 百分比含已跳过，与计划页“已处理”口径一致 */}
            <div className="text-xs font-bold">
              已处理 {shownPercent}%（共 {total} 项）
            </div>
            <div className="text-[11px] opacity-70 mt-0.5">
              已装好 {packed} 项 · 待准备 {total - packed - skipped} 项
              {skipped > 0 ? ` · 已跳过 ${skipped} 项` : ""}
            </div>
          </div>
          <div className="w-32">
            <div className="h-2.5 w-full rounded-full bg-current/10 overflow-hidden">
              <div
                className="h-full rounded-full transition-[width,background-color]"
                style={{
                  width: `${shownPercent}%`,
                  backgroundColor: themeStyles.meterFill,
                }}
              />
            </div>
          </div>
        </div>

        {/* 分区物品列表 */}
        <div className="space-y-5 my-5">
          {sectionOrder.map((sec) => {
            const items = itemsBySection[sec]
            if (!items || items.length === 0) return null

            return (
              <div key={sec} className="rounded-2xl border overflow-hidden shadow-2xs">
                {/* 分区标题 */}
                <div
                  className={`flex items-center justify-between px-4 py-2.5 text-xs font-bold border-b ${themeStyles.sectionHeader}`}
                >
                  <span className="flex items-center gap-1.5">
                    <SectionIcon section={sec} size={20} />
                    <span>{SECTION_LABELS[sec]}</span>
                  </span>
                  <span className="rounded-full bg-current/10 px-2 py-px text-[10px] font-semibold">
                    {items.length} 件
                  </span>
                </div>

                {/* 物品条目 */}
                <div className={`divide-y divide-current/10 ${themeStyles.cardBg}`}>
                  {items.map((item) => {
                    const isPacked = item.state === "PACKED"
                    const isSkipped = item.state === "SKIPPED"

                    return (
                      <div
                        key={item.id}
                        className={`p-3 text-xs transition-colors ${
                          isSkipped ? "opacity-45 bg-current/2" : ""
                        }`}
                      >
                        <div className="flex items-start justify-between gap-2">
                          <div className="flex items-center gap-2">
                            {/* 状态徽标 */}
                            {isPacked ? (
                              <CheckCircle2 aria-hidden="true" className={`h-4 w-4 ${themeStyles.accentText} flex-shrink-0`} />
                            ) : isSkipped ? (
                              <XCircle aria-hidden="true" className="h-4 w-4 opacity-40 flex-shrink-0" />
                            ) : (
                              <Circle aria-hidden="true" className="h-4 w-4 text-amber-500 flex-shrink-0" />
                            )}

                            <span className="text-sm leading-none flex-shrink-0">
                              <ItemIcon category={item.category} size={20} className={themeStyles.accentText} />
                            </span>

                            <span
                              className={`font-semibold text-xs leading-snug ${
                                isPacked ? "line-through opacity-70" : ""
                              }`}
                            >
                              {item.name}
                            </span>

                            <span className="rounded bg-current/10 px-1.5 py-px text-[10px] font-bold">
                              ×{item.quantity}
                            </span>
                          </div>

                          <div className="flex items-center gap-1 flex-shrink-0">
                            <span className="rounded bg-current/5 px-1.5 py-px text-[10px] opacity-70">
                              {audienceLabel(item.audience)}
                            </span>
                            {item.citations && item.citations.length > 0 && (
                              <span className={`rounded bg-current/10 ${themeStyles.accentText} px-1 py-px text-[9px] font-medium`}>
                                官方依据
                              </span>
                            )}
                          </div>
                        </div>

                        {/* 说明与避坑贴士 */}
                        {item.recommendationNote && (
                          <div className="mt-1.5 pl-6 text-[11px] opacity-75 leading-relaxed">
                            <Lightbulb aria-hidden="true" className="inline-icon" /> {item.recommendationNote}
                          </div>
                        )}
                      </div>
                    )
                  })}
                </div>
              </div>
            )
          })}
        </div>

        {/* 民航安检与出行通告 (若有) */}
        {plan.complianceNotices && plan.complianceNotices.length > 0 && (
          <div className={`my-4 rounded-2xl border p-3.5 text-xs ${themeStyles.noticeBg}`}>
            <div className="flex items-center gap-1.5 font-bold mb-1.5">
              <AlertCircle aria-hidden="true" className="h-3.5 w-3.5" />
              <span>合规提醒</span>
            </div>
            <ul className="space-y-1 pl-4 list-disc opacity-90 text-[11px] leading-relaxed">
              {plan.complianceNotices.map((notice, idx) => (
                // 摘要未通过原文核对的提醒在长图里放不下原文，只提示去看原文
                <li key={idx}>{notice.title && <strong>{notice.title}：</strong>}{notice.verified === false ? "请在计划页查看官方原文。" : notice.text}</li>
              ))}
            </ul>
          </div>
        )}

        {/* 出行建议 (若有) */}
        {plan.packingTips && plan.packingTips.length > 0 && (
          <div className={`my-4 rounded-2xl border p-3.5 text-xs ${themeStyles.tipBg}`}>
            <div className="flex items-center gap-1.5 font-bold mb-1.5">
              <Sparkles aria-hidden="true" className="h-3.5 w-3.5" />
              <span>AI 出行锦囊</span>
            </div>
            <ul className="space-y-1 pl-4 list-disc opacity-90 text-[11px] leading-relaxed">
              {plan.packingTips.map((tip, idx) => (
                <li key={idx}>{tip}</li>
              ))}
            </ul>
          </div>
        )}

        {/* 底部票尾与防伪溯源 */}
        <div className="mt-6 border-t border-dashed border-current/20 pt-4 flex items-center justify-between text-xs">
          <div>
            <div className="flex items-center gap-1.5 font-black tracking-tight">
              <span className={`h-2 w-2 rounded-full ${themeStyles.accentBg}`} />
              Omitless
            </div>
            <div className="text-[10px] opacity-60 mt-0.5">
              由 AI 依据公开出行规定生成，仅供参考
            </div>
          </div>

          <div className="text-right text-[10px] opacity-70 font-medium">
            <div>以官方最新规定为准 · 轻松启程</div>
          </div>
        </div>
      </div>
    )
  }
)

ChecklistLongImage.displayName = "ChecklistLongImage"
