import { LoaderCircle } from "lucide-react"
import { Link, useLocation, useParams } from "react-router-dom"
import { Workspace } from "@/components/workspace"
import { usePlan } from "@/hooks/useQueries"
import { ApiError } from "@/lib/api"

export function PlanPage() {
  const { planId } = useParams<{ planId: string }>()
  // 生成成功跳转时带上用时，直接打开的计划没有
  const elapsedMs = (useLocation().state as { elapsedMs?: number } | null)?.elapsedMs
  const detail = usePlan(planId)

  if (detail.isLoading) {
    return (
      <div className="card empty-state" role="status">
        <LoaderCircle aria-hidden="true" className="icon spin" />
        <h1>正在加载行李计划</h1>
        <p>稍等一下，清单马上就好。</p>
      </div>
    )
  }
  if (detail.data) return <Workspace key={planId} plan={detail.data} generated={elapsedMs !== undefined} elapsedMs={elapsedMs} />
  const missing = detail.error instanceof ApiError && [403, 404].includes(detail.error.httpStatus)
  return (
    <div className="card empty-state">
      <h1>{missing ? "无法查看这份计划" : "计划暂时没能加载"}</h1>
      <p>{missing ? "计划可能不存在，或当前账号无法访问。请从自己的历史计划中打开。" : "请检查网络后重试，你之前保存的内容不会改变。"}</p>
      <div className="row">
        <Link className="btn primary" to="/history">查看历史计划</Link>
        {!missing && <button className="btn" onClick={() => detail.refetch()}>重新加载</button>}
      </div>
    </div>
  )
}
