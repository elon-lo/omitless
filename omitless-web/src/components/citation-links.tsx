import type { Citation, PackingPlanVO } from "@/lib/types"
import { groupSources } from "@/lib/sources"

export function CitationLinks({ citations, sources }: { citations: Citation[]; sources: PackingPlanVO["sources"] }) {
  const groups = groupSources(sources)
  const references = new Map<number, Set<string>>()
  for (const citation of citations) {
    const number = groups.findIndex(source => source.sourceIds.includes(citation.sourceId))
    if (number < 0) continue
    const titles = references.get(number) ?? new Set<string>()
    titles.add([groups[number].title, citation.section, citation.article, citation.page].filter(Boolean).join(" · "))
    references.set(number, titles)
  }
  // 引用顺序表示相关程度，角标按来源编号从小到大显示
  return <>{Array.from(references).sort(([left], [right]) => left - right).map(([number, titles]) => {
    const title = Array.from(titles).join("；")
    return <a key={number} className="cite" href={`#source-${number}`} title={title} aria-label={`查看来源 ${number + 1}：${title}`} onClick={event => {
      event.preventDefault()
      const target = document.getElementById(`source-${number}`)
      const details = target?.closest("details")
      if (details) details.open = true
      target?.scrollIntoView({ block: "center" })
      target?.focus()
    }}>{number + 1}</a>
  })}</>
}
