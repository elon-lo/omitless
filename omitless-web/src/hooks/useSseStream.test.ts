import { afterEach, describe, expect, it, vi } from "vitest"
import { ApiError } from "@/lib/api"
import { ServiceBusyError, isError, isProgress, isResult, retryWhileBusy } from "./useSseStream"

const requestId = "00000000-0000-0000-0000-000000000001"

describe("SSE contract", () => {
  it("accepts a progress event with the matching request id", () => {
    expect(isProgress({ requestId, stage: "WEATHER", message: "查询天气" }, requestId)).toBe(true)
    expect(isProgress({ requestId: "other", stage: "WEATHER", message: "查询天气" }, requestId)).toBe(false)
  })

  it("accepts a persisted result only when it contains a plan id", () => {
    expect(isResult({ requestId, plan: { id: "42" } }, requestId)).toBe(true)
    expect(isResult({ requestId, plan: {} }, requestId)).toBe(false)
  })

  it("requires the complete error payload", () => {
    expect(isError({ requestId, code: "GENERATION_FAILED", message: "失败", retryable: true }, requestId)).toBe(true)
    expect(isError({ requestId, code: "GENERATION_FAILED", message: "失败" }, requestId)).toBe(false)
  })
})

describe("全站并发已满时排队重试", () => {
  afterEach(() => vi.useRealTimers())
  const busy = () => new ServiceBusyError("429", "当前生成任务较多，请稍后重试", 429)

  it("间隔逐次翻倍，有空位后连上", async () => {
    vi.useFakeTimers()
    const connect = vi.fn<() => Promise<void>>()
      .mockRejectedValueOnce(busy()).mockRejectedValueOnce(busy()).mockResolvedValueOnce()
    const onQueued = vi.fn()
    const done = retryWhileBusy(connect, new AbortController().signal, onQueued)
    await vi.advanceTimersByTimeAsync(1_999)
    expect(connect).toHaveBeenCalledTimes(1)
    await vi.advanceTimersByTimeAsync(1)
    expect(connect).toHaveBeenCalledTimes(2)
    await vi.advanceTimersByTimeAsync(4_000)
    await done
    expect(connect).toHaveBeenCalledTimes(3)
    expect(onQueued).toHaveBeenCalledTimes(2)
  })

  it("累计排队超过一分钟仍满时报错，其他错误不重试", async () => {
    vi.useFakeTimers()
    const connect = vi.fn(() => Promise.reject(busy()))
    const done = expect(retryWhileBusy(connect, new AbortController().signal, () => {})).rejects.toBeInstanceOf(ServiceBusyError)
    await vi.advanceTimersByTimeAsync(62_000)
    await done
    // 等待 2、4、8 秒后每次 8 秒，累计 62 秒时第 10 次仍满
    expect(connect).toHaveBeenCalledTimes(10)
    const failure = new ApiError("429", "今日生成次数已达上限，请明天再试", 429)
    await expect(retryWhileBusy(() => Promise.reject(failure), new AbortController().signal, () => {})).rejects.toBe(failure)
  })

  it("取消生成时不再等待", async () => {
    const controller = new AbortController()
    const connect = vi.fn(() => Promise.reject(busy()))
    const done = expect(retryWhileBusy(connect, controller.signal, () => {})).rejects.toMatchObject({ name: "AbortError" })
    controller.abort()
    await done
    expect(connect).toHaveBeenCalledTimes(1)
  })
})
