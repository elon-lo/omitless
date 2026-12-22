import { Check } from "lucide-react"
import { Link } from "react-router-dom"
import { STAGES, type useSseStream } from "@/hooks/useSseStream"
import type { GenerationStage, Transportation } from "@/lib/types"

const STAGE_LABELS = ["已受理", "查询天气", "检索运输规则", "AI 生成专属清单", "保存计划"]

type GenerationProgressProps = {
  stream: ReturnType<typeof useSseStream>
  cancelled: boolean
  transportation: Transportation
  onCancel: () => void
}

export function GenerationProgress({ stream, cancelled, transportation, onCancel }: GenerationProgressProps) {
  const busy = stream.status === "connecting" || stream.status === "streaming"
  const queued = busy && stream.queued
  const activeStage = stream.progress ? STAGES.indexOf(stream.progress.stage) : -1
  const title = queued ? "正在排队" : busy ? "清单正在路上" : cancelled ? "已取消生成" : stream.error?.code === "429" ? "暂时无法生成" : "这次没能完成"
  const message = queued
    ? "当前生成的人较多，轮到你时会自动开始，请保持页面打开。"
    : busy
    ? "请保持页面打开。完成保存后，即可开始逐项准备。"
    : cancelled
      ? "已停止接收结果，出行信息仍保留。如果取消时已进入保存阶段，请先在历史计划中确认结果。"
      : stream.error?.message

  function stageHint(stage: GenerationStage, index: number) {
    if (index < activeStage) return "已完成"
    if (index > activeStage) return "等待前序完成"
    return transportation === "CAR" && stage === "KNOWLEDGE" ? "自驾出行，无需检索运输规则" : stream.progress?.message
  }

  return (
    <section className="card progress-card" aria-live="polite">
      <span className="pill green">{busy ? "AI 正在为你规划" : cancelled ? "已取消" : "生成未完成"}</span>
      <h2>{title}</h2>
      <p>{message}</p>
      {busy && <p className="hint" role="timer">已等待 {Math.floor(stream.elapsedMs / 1000)} 秒</p>}
      {busy && (
        <ol className="stage-list">
          {STAGES.map((stage, index) => (
            <li
              key={stage}
              className={`stage ${index < activeStage ? "done" : index === activeStage ? "current" : ""}`}
              aria-current={index === activeStage ? "step" : undefined}
            >
              <span className="stage-num">{index < activeStage ? <Check aria-hidden="true" className="icon" /> : index + 1}</span>
              <div><strong>{STAGE_LABELS[index]}</strong><small>{stageHint(stage, index)}</small></div>
            </li>
          ))}
        </ol>
      )}
      <div className="small-stack">
        {busy
          ? <button className="btn" onClick={onCancel}>取消生成</button>
          : (cancelled || stream.error?.retryable) && <button className="btn primary" type="submit" form="trip-form">重新生成</button>}
        <Link className="btn quiet" to="/history">查看历史计划</Link>
      </div>
    </section>
  )
}
