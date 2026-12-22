import { renderToStaticMarkup } from "react-dom/server"
import { StaticRouter } from "react-router-dom/server"
import { expect, it } from "vitest"
import { GenerationProgress } from "./generation-progress"
import type { useSseStream } from "@/hooks/useSseStream"

function render(stream: Partial<ReturnType<typeof useSseStream>>) {
  const value = {
    status: "connecting", queued: false, progress: null, plan: null, error: null, elapsedMs: 0,
    start: async () => {}, abort: () => {}, ...stream,
  } as ReturnType<typeof useSseStream>
  return renderToStaticMarkup(
    <StaticRouter location="/"><GenerationProgress stream={value} cancelled={false} transportation="AIR" onCancel={() => {}} /></StaticRouter>,
  )
}

it("排队时说明会自动开始，连上后显示生成进度", () => {
  const queued = render({ queued: true })
  expect(queued).toContain("正在排队")
  expect(queued).toContain("轮到你时会自动开始")
  expect(queued).toContain("取消生成")
  expect(render({ queued: false })).toContain("清单正在路上")
})

it("排队超时失败后不再显示排队", () => {
  const html = render({
    status: "failed", queued: true,
    error: { requestId: "1", code: "429", message: "当前生成任务较多，请稍后重试", retryable: true },
  })
  expect(html).toContain("暂时无法生成")
  expect(html).not.toContain("正在排队")
})
