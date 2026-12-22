import type { PackingPlanVO } from "./types"

export function groupSources(sources: PackingPlanVO["sources"]) {
  const groups: Array<PackingPlanVO["sources"][number] & { sourceIds: string[] }> = []
  for (const source of sources) {
    // 后端保留片段 ID 供引用校验，展示时按原文和版本归并，不能只按标题去重
    const group = groups.find(value => value.sourceUrl === source.sourceUrl && (value.documentVersion ?? "") === (source.documentVersion ?? ""))
    if (group) group.sourceIds.push(source.sourceId)
    else groups.push({ ...source, sourceIds: [source.sourceId] })
  }
  return groups
}
