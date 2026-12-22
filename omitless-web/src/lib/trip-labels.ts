import { airlineLabel, type PackingPlanVO } from "./types"

const TRAVELER_LABELS = [["adultCount", "成人"], ["childCount", "儿童"], ["infantCount", "婴儿"], ["elderlyCount", "老人"]] as const

// 计划页、海报与长图共用的同行人写法，与新建页预览一致；人数为 0 的人群不显示
export function travelerSummary(plan: Pick<PackingPlanVO, (typeof TRAVELER_LABELS)[number][0]>): string {
  return TRAVELER_LABELS.filter(([key]) => plan[key] > 0).map(([key, label]) => `${plan[key]} ${label}`).join(" · ")
}

// 交通方式的展示文字：民航填了航司写航司，否则写“民航出行”
export function transitLabel(plan: Pick<PackingPlanVO, "transportation" | "airline">): string {
  if (plan.transportation === "AIR") return plan.airline ? airlineLabel(plan.airline) : "民航出行"
  return plan.transportation === "TRAIN" ? "铁路出行" : "自驾出行"
}
