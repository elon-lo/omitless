import { BookOpen, ExternalLink, Info, ShieldCheck, X } from "lucide-react"
import { useEffect, useRef, useState } from "react"
import type { Citation, PackingPlanVO } from "@/lib/types"

type Notice = PackingPlanVO["complianceNotices"][number]

// 标题由模型按检查主题给出；早期计划的提醒没有标题，按序号显示
function noticeTitle(notice: Notice, index: number): string {
  return notice.title?.trim() || `合规提醒 ${index + 1}`
}

// 摘要未通过原文数字核对的提醒只剩固定文案，原文直接展开在卡片里；早期计划没有该字段，视为通过
function isUnverified(notice: Notice): boolean {
  return notice.verified === false
}

// 每条被引来源显示条款位置、官方原文摘录和原文链接；早期计划的来源没有摘录，只显示链接
export function EvidenceSources({ citations, sources }: { citations: Citation[]; sources: PackingPlanVO["sources"] }) {
  return (
    <ul className="evidence-dialog-sources">
      {citations.map((citation, citationIndex) => {
        const source = sources.find(value => value.sourceId === citation.sourceId)
        const location = [source?.authority, source?.documentVersion, citation.section, citation.article, citation.page]
        return (
          <li key={`${citation.sourceId}-${citationIndex}`}>
            <BookOpen aria-hidden="true" />
            <div>
              <strong>{source?.title ?? citation.title}</strong>
              <span>{location.filter(Boolean).join(" · ") || "未提供条款位置"}</span>
              {source?.excerpt && <blockquote className="evidence-excerpt">{source.excerpt}</blockquote>}
              <a className="evidence-link" href={source?.sourceUrl ?? citation.sourceUrl} target="_blank" rel="noopener noreferrer">
                查看原文 <ExternalLink aria-hidden="true" />
              </a>
            </div>
          </li>
        )
      })}
    </ul>
  )
}

export function NoticeCard({ plan }: { plan: PackingPlanVO }) {
  const [selectedIndex, setSelectedIndex] = useState<number | null>(null)
  const dialogRef = useRef<HTMLDialogElement>(null)
  useEffect(() => {
    if (selectedIndex !== null && !dialogRef.current?.open) dialogRef.current?.showModal()
  }, [selectedIndex])
  const notices = plan.complianceNotices
  const selected = selectedIndex === null ? null : notices[selectedIndex]

  return (
    <>
      <section className="sidebar-card notice-card" id="plan-notices">
        <div className="sidebar-card-title">
          <div className="sidebar-card-title-left">
            <ShieldCheck aria-hidden="true" />
            <h2>合规提醒</h2>
          </div>
          {plan.transportation !== "CAR" && notices.some(notice => notice.citations.length > 0) && (
            <span className="notice-source-badge">官方依据</span>
          )}
        </div>
        {plan.transportation === "CAR" ? (
          <p className="section-empty">自驾出行，不涉及航空与铁路携带规则。</p>
        ) : notices.length ? (
          <ul className="compliance-list">
            {notices.map((notice, index) => (
              <li key={index} className="notice-item">
                <div className="notice-head">
                  <strong className="notice-title">{noticeTitle(notice, index)}</strong>
                  {isUnverified(notice) ? (
                    <span className="notice-source-badge warn">请看原文</span>
                  ) : notice.citations.length > 0 && (
                    <button
                      type="button"
                      className="notice-source-btn"
                      aria-haspopup="dialog"
                      aria-label={`查看「${noticeTitle(notice, index)}」的依据`}
                      onClick={() => setSelectedIndex(index)}
                    >
                      查看依据 <Info aria-hidden="true" />
                    </button>
                  )}
                </div>
                <p className="notice-text">{notice.text}</p>
                {isUnverified(notice) && <EvidenceSources citations={notice.citations} sources={plan.sources} />}
              </li>
            ))}
          </ul>
        ) : (
          <p className="section-empty">本次没有额外合规提醒。</p>
        )}
      </section>

      <dialog
        ref={dialogRef}
        className="evidence-dialog"
        aria-labelledby="evidence-dialog-title"
        onClose={() => setSelectedIndex(null)}
        onClick={event => {
          const bounds = event.currentTarget.getBoundingClientRect()
          if (event.clientX < bounds.left || event.clientX > bounds.right || event.clientY < bounds.top || event.clientY > bounds.bottom) {
            event.currentTarget.close()
          }
        }}
      >
        {selected && (
          <>
            <div className="evidence-dialog-header">
              <h2 id="evidence-dialog-title">{noticeTitle(selected, selectedIndex ?? 0)}</h2>
              <button type="button" className="evidence-dialog-close" aria-label="关闭依据" onClick={() => dialogRef.current?.close()}>
                <X aria-hidden="true" />
              </button>
            </div>
            <div className="evidence-dialog-body">
              <p>本条提醒依据以下官方资料生成，具体要求请以条文原文及现场执行为准。</p>
              <div className="evidence-dialog-summary">
                <span>本次提醒 · AI 摘要</span>
                <p>{selected.text}</p>
              </div>
              <EvidenceSources citations={selected.citations} sources={plan.sources} />
            </div>
          </>
        )}
      </dialog>
    </>
  )
}
