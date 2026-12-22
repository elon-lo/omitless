import { ArrowRight, Car, LoaderCircle, Plane, Train } from "lucide-react"
import { Link } from "react-router-dom"
import { useState } from "react"
import { TripTicket } from "@/components/trip-ticket"
import { usePlans } from "@/hooks/useQueries"
import { transitLabel } from "@/lib/trip-labels"

import { packingProgress } from "@/lib/packing-progress"

const ICONS = { AIR: Plane, TRAIN: Train, CAR: Car }

export function HistoryPage() {
  const [pageNo, setPageNo] = useState(1)
  const query = usePlans(pageNo)
  const plans = query.data?.items ?? []
  const total = query.data?.total ?? 0
  const totalPages = query.data ? Math.max(1, Math.ceil(total / query.data.pageSize)) : undefined
  return <section className="history-page">
    <header className="page-head row between"><div><p className="overline">每次准备，都留在这里</p><h1>历史计划</h1><p>成功保存的行李计划都在这里，随时回来继续准备。</p></div><Link className="btn primary" to="/">新建行李计划<ArrowRight aria-hidden="true" className="icon" /></Link></header>
    {query.isLoading ? <div className="card empty-state" role="status"><LoaderCircle aria-hidden="true" className="icon spin" /><h2>正在找回你的计划</h2><p>稍等一下，历史记录马上就好。</p></div> :
      query.isError && plans.length === 0 ? <div className="card empty-state" role="alert"><h2>历史计划暂时没能加载</h2><p>已保存的内容不会改变，请检查网络后重试。</p><button className="btn primary" onClick={() => query.refetch()}>重新加载</button></div> :
      plans.length === 0 ? <div className="card empty-state"><div className="empty-ticket" aria-hidden="true"><TripTicket className="blank" transportation="AIR" meta={["出发日期", "— 天", "结束日期"]}><span className="ticket-bar" /><span className="ticket-bar short" /></TripTicket></div><h2>第一份清单，从下一次出发开始</h2><p>创建一份行李计划，把需要带的东西准备妥当。</p><Link className="btn primary" to="/">新建行李计划</Link></div> :
      <><ul className="history-list">{plans.map(plan => {
        const Icon = ICONS[plan.transportation]
        const progress = packingProgress(plan.totalCount, plan.packedCount, plan.skippedCount)
        const finished = plan.totalCount > 0 && progress.remaining === 0
        return <li key={plan.id}><Link className={`card history-card mode-${plan.transportation.toLowerCase()}`} to={`/plans/${plan.id}`} aria-label={`查看${plan.departureCityName}到${plan.destinationCityName}的行李计划`}>
          <div className="history-card-top"><span className="history-mode"><span className="history-mode-icon" aria-hidden="true"><Icon className="icon" /></span>{transitLabel(plan)}</span><span className={finished ? "pill green" : "pill"}>{progress.status}</span></div>
          <div className="history-card-body"><h2>{plan.departureCityName} → {plan.destinationCityName}</h2><p><span className="num">{plan.startDate}</span> 出发 · {plan.travelDays} 天</p>
            <div className="history-progress"><p>{progress.processed} / {plan.totalCount} 项已处理</p><strong className="num">{Math.round(progress.percent)}%</strong><div className="meter"><span style={{ width: `${progress.percent}%` }} /></div><p>已装好 {plan.packedCount} 项 · 待准备 {progress.remaining} 项 · 已跳过 {plan.skippedCount} 项</p></div>
            <div className="history-card-foot"><small>{new Date(plan.createdAt).toLocaleDateString("zh-CN")} 保存</small><ArrowRight aria-hidden="true" className="icon" /></div></div>
        </Link></li>
      })}</ul>
        {query.isError && <p className="alert error" role="alert">刷新失败，请稍后重试。</p>}
      </>}
    {(total > 0 || pageNo > 1) && <nav className="history-pagination" aria-label="历史计划分页">
      <span className="hint" role="status">第 {pageNo} 页{totalPages !== undefined && ` / 共 ${totalPages} 页`}</span>
      <button className="btn" onClick={() => setPageNo(page => page - 1)} disabled={pageNo === 1 || query.isFetching}>上一页</button>
      <button className="btn" onClick={() => setPageNo(page => page + 1)} disabled={query.isFetching || totalPages === undefined || pageNo >= totalPages}>下一页</button>
    </nav>}
  </section>
}
