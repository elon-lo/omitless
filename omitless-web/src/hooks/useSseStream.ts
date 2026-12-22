import { fetchEventSource } from "@microsoft/fetch-event-source"
import { useCallback, useEffect, useRef, useState } from "react"
import { ApiError, CODE_SERVICE_BUSY, redirectToLogin } from "@/lib/api"
import { SSE_TIMEOUT_MS } from "@/lib/constants"
import type { GeneratePlanDTO, GenerationStage, PackingPlanVO, SseError, SseProgress, SseResult } from "@/lib/types"

type StreamState = {
  status: "idle" | "connecting" | "streaming" | "done" | "failed"
  // 全站生成并发已满，正在排队等待重试
  queued: boolean
  progress: SseProgress | null
  plan: PackingPlanVO | null
  error: SseError | null
  elapsedMs: number
}

const INITIAL: StreamState = { status: "idle", queued: false, progress: null, plan: null, error: null, elapsedMs: 0 }
export const STAGES: GenerationStage[] = ["STARTED", "WEATHER", "KNOWLEDGE", "GENERATING", "SAVING"]
// 排队重试的间隔从 2 秒起逐次翻倍、最长 8 秒，累计排队超过 60 秒仍满就报错
const QUEUE_RETRY_BASE_MS = 2_000
const QUEUE_RETRY_MAX_MS = 8_000
const QUEUE_MAX_WAIT_MS = 60_000

// 全站生成并发已满，服务端尚未登记这次请求，稍后用同一请求 ID 重试即可
export class ServiceBusyError extends ApiError {}

export function useSseStream() {
  const [state, setState] = useState<StreamState>(INITIAL)
  const controllerRef = useRef<AbortController | null>(null)
  const runRef = useRef(0)
  const terminalRef = useRef(false)
  const intentionalRef = useRef(false)

  const abort = useCallback(() => {
    intentionalRef.current = true
    runRef.current += 1
    controllerRef.current?.abort()
    controllerRef.current = null
    setState(INITIAL)
  }, [])

  const start = useCallback(async (body: GeneratePlanDTO) => {
    abort()
    intentionalRef.current = false
    const runId = runRef.current
    const requestId = crypto.randomUUID()
    const controller = new AbortController()
    controllerRef.current = controller
    terminalRef.current = false
    setState({ ...INITIAL, status: "connecting" })
    const startedAt = performance.now()
    const timer = window.setInterval(() => {
      if (runRef.current === runId && !terminalRef.current) {
        setState(current => ({ ...current, elapsedMs: performance.now() - startedAt }))
      }
    }, 1000)
    let previousStage = -1
    let timeout = 0
    // 每次连上服务端重新计时，排队等待不占用生成本身的超时预算
    const armTimeout = () => {
      window.clearTimeout(timeout)
      timeout = window.setTimeout(() => {
        if (runRef.current === runId && !terminalRef.current) {
          terminalRef.current = true
          setState(current => ({ ...current, status: "failed", queued: false, error: { requestId, code: "TIMEOUT", message: "生成时间过长，已停止等待。计划可能已保存，请先到“历史计划”查看，没有再重新生成。", retryable: true } }))
        }
        controller.abort()
      }, SSE_TIMEOUT_MS)
    }
    armTimeout()
    try {
      await retryWhileBusy(() => fetchEventSource("/api/plans/generate/stream", {
        method: "POST",
        headers: { "Content-Type": "application/json", Accept: "text/event-stream", "X-Request-Id": requestId },
        credentials: "include",
        body: JSON.stringify(body),
        signal: controller.signal,
        openWhenHidden: true,
        async onopen(response) {
          if (!response.ok) {
            let value: { errorCode?: string; userTip?: string } = {}
            try {
              value = await response.json() as typeof value
            } catch {
              // 错误响应体可能不是 JSON，解析失败时直接用兜底文案
            }
            const message = value.userTip ?? "生成失败，请稍后重试"
            if (response.status === 401) redirectToLogin("登录状态已失效，请重新登录")
            const Failure = value.errorCode === CODE_SERVICE_BUSY ? ServiceBusyError : ApiError
            throw new Failure(String(response.status), message, response.status)
          }
          if (!response.headers.get("content-type")?.toLowerCase().includes("text/event-stream")) throw new Error("生成接口协议错误")
          armTimeout()
          if (runRef.current === runId) setState(current => ({ ...current, queued: false }))
        },
        onmessage: (message) => {
          if (runRef.current !== runId || terminalRef.current || !message.event) return
          const value: unknown = JSON.parse(message.data)
          if (message.event === "progress") {
            if (!isProgress(value, requestId) || STAGES.indexOf(value.stage) !== previousStage + 1) throw new Error("生成阶段顺序错误")
            previousStage += 1
          }
          handleMessage(message.event, value, requestId, setState, terminalRef)
          if (terminalRef.current) controller.abort()
        },
        onclose: () => {
          if (!terminalRef.current) throw new Error("SSE closed without a terminal event")
        },
        onerror: (error) => { throw error },
      }), controller.signal, () => {
        if (runRef.current === runId) setState(current => ({ ...current, queued: true }))
      })
    } catch (error) {
      if (runRef.current !== runId || intentionalRef.current || terminalRef.current) return
      const message = error instanceof ApiError ? error.message : "连接中断，未能确认生成结果。请先查看历史计划，再重新生成。"
      setState((current) => ({ ...current, status: "failed", queued: false, error: { requestId, code: error instanceof ApiError ? error.code : "DISCONNECTED", message, retryable: !(error instanceof ApiError && error.httpStatus === 401) } }))
    } finally {
      window.clearTimeout(timeout)
      window.clearInterval(timer)
      if (runRef.current === runId) {
        setState(current => ({ ...current, elapsedMs: performance.now() - startedAt }))
      }
    }
  }, [abort])

  useEffect(() => abort, [abort])
  return { ...state, start, abort }
}

// 连接被 ServiceBusyError 拒绝时等待后重连，每次等待前调用 onQueued；其他错误、累计排队超时或中止时抛出
export async function retryWhileBusy(connect: () => Promise<void>, signal: AbortSignal, onQueued: () => void): Promise<void> {
  let waited = 0
  for (let retry = 0; ; retry++) {
    try {
      return await connect()
    } catch (error) {
      if (!(error instanceof ServiceBusyError) || waited >= QUEUE_MAX_WAIT_MS) throw error
      onQueued()
      const delay = Math.min(QUEUE_RETRY_BASE_MS * 2 ** retry, QUEUE_RETRY_MAX_MS)
      await sleep(delay, signal)
      waited += delay
    }
  }
}

function sleep(ms: number, signal: AbortSignal): Promise<void> {
  return new Promise((resolve, reject) => {
    if (signal.aborted) return reject(signal.reason)
    const timer = setTimeout(() => {
      signal.removeEventListener("abort", stop)
      resolve()
    }, ms)
    function stop() {
      clearTimeout(timer)
      reject(signal.reason)
    }
    signal.addEventListener("abort", stop, { once: true })
  })
}

// progress 的载荷与阶段顺序已在 onmessage 里校验过
function handleMessage(event: string, value: unknown, requestId: string, setState: React.Dispatch<React.SetStateAction<StreamState>>, terminal: React.MutableRefObject<boolean>) {
  if (event === "progress") {
    setState((current) => ({ ...current, status: "streaming", progress: value as SseProgress }))
    return
  }
  if (event === "result" && isResult(value, requestId)) {
    terminal.current = true
    setState((current) => ({ ...current, status: "done", plan: value.plan, progress: { requestId, stage: "SAVING", message: "行李计划已保存" } }))
    return
  }
  if (event === "error" && isError(value, requestId)) {
    terminal.current = true
    setState((current) => ({ ...current, status: "failed", error: value }))
    return
  }
  throw new Error("SSE 载荷非法")
}

export function isProgress(value: unknown, requestId: string): value is SseProgress {
  return isRecord(value) && value.requestId === requestId && STAGES.includes(value.stage as GenerationStage) && typeof value.message === "string"
}

export function isResult(value: unknown, requestId: string): value is SseResult {
  return isRecord(value) && value.requestId === requestId && isRecord(value.plan) && typeof value.plan.id === "string"
}

export function isError(value: unknown, requestId: string): value is SseError {
  return isRecord(value) && value.requestId === requestId && typeof value.code === "string" && typeof value.message === "string" && typeof value.retryable === "boolean"
}

function isRecord(value: unknown): value is Record<string, any> {
  return typeof value === "object" && value !== null && !Array.isArray(value)
}
