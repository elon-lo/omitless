import { AlertCircle, CheckCircle2, Copy, Download, LoaderCircle, Scroll, Share2, Sparkles, Ticket, X } from "lucide-react"
import { useEffect, useState, useRef, type ReactNode } from "react"
import { useImageExport, type ExportResult } from "@/hooks/use-image-export"
import { SocialPoster, type PosterTheme } from "./social-poster"
import { ChecklistLongImage } from "./checklist-long-image"
import type { PackingPlanVO } from "@/lib/types"

interface ExportPosterModalProps {
  isOpen: boolean
  onClose: () => void
  plan: PackingPlanVO
}

export function ExportPosterModal({ isOpen, onClose, plan }: ExportPosterModalProps) {
  const [mode, setMode] = useState<"poster" | "long">("poster")
  const [theme, setTheme] = useState<PosterTheme>("paper")
  const [hideSkipped, setHideSkipped] = useState(true)

  const posterRef = useRef<HTMLDivElement>(null)
  const longImageRef = useRef<HTMLDivElement>(null)
  const dialogRef = useRef<HTMLDialogElement>(null)
  // 最近一次导出的结果，显示在弹窗底部
  const [notice, setNotice] = useState<ExportResult | null>(null)

  const { isExporting, exportToPng, copyToClipboard } = useImageExport()

  // 与 NoticeCard 一致用 showModal：top layer、背景 inert、Esc 关闭、关闭后焦点回到打开前的按钮，都由浏览器负责
  useEffect(() => {
    if (isOpen && !dialogRef.current?.open) dialogRef.current?.showModal()
  }, [isOpen])

  if (!isOpen) return null

  const target = () => mode === "poster" ? posterRef.current : longImageRef.current

  async function run(action: () => Promise<ExportResult>) {
    setNotice(null)
    const result = await action()
    // 导出途中关掉了弹窗就不保留结果，免得下次打开看到旧提示
    if (dialogRef.current?.open) setNotice(result)
  }

  const handleDownload = () => {
    const suffix = mode === "poster" ? "分享海报" : "清单长图"
    const filename = `Omitless-${plan.departureCityName}到${plan.destinationCityName}-${suffix}`
    void run(() => exportToPng(target(), filename))
  }

  const handleCopy = () => void run(() => copyToClipboard(target()))

  // Esc 和关闭按钮都会触发 close 事件，统一在这里收尾
  const handleClose = () => {
    setNotice(null)
    onClose()
  }

  return (
    // dialog 只做透明外壳（Tailwind 预检清掉了浏览器默认的 margin，要补回 m-auto 才能居中），面板样式仍在内层
    <dialog
      ref={dialogRef}
      aria-labelledby="export-modal-title"
      onClose={handleClose}
      className="export-dialog m-auto w-[calc(100%-2rem)] sm:w-[calc(100%-3rem)] max-w-4xl p-0 bg-transparent text-[var(--text-main)] overflow-visible"
    >
      <div className="relative flex flex-col max-h-[92vh] w-full max-w-4xl rounded-3xl bg-[var(--surface-elevated)] border border-[var(--border)] shadow-2xl overflow-hidden">
        {/* 顶部标题栏 */}
        <div className="flex items-center justify-between border-b border-[var(--border)] px-6 py-4 bg-[var(--surface-subtle)]">
          <div className="flex items-center gap-2.5">
            <div className="flex h-9 w-9 items-center justify-center rounded-xl bg-[var(--brand-light)] text-[var(--brand)]">
              <Share2 aria-hidden="true" className="h-5 w-5" />
            </div>
            <div>
              <h2 id="export-modal-title" className="text-base font-bold text-[var(--text-main)]">
                导出分享海报与清单长图
              </h2>
              <p className="text-xs text-[var(--text-muted)]">
                保存为图片，离线也能查看，可发给同行的人
              </p>
            </div>
          </div>

          <button
            onClick={() => dialogRef.current?.close()}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-[var(--text-muted)] hover:bg-[var(--surface)] hover:text-[var(--text-main)] transition-colors"
            aria-label="关闭弹窗"
          >
            <X aria-hidden="true" className="h-5 w-5" />
          </button>
        </div>

        {/* 调节与筛选控制工具栏 */}
        <div className="flex flex-wrap items-center justify-between gap-4 border-b border-[var(--border)] px-6 py-3 bg-[var(--surface)]">
          {/* 模态切换 */}
          <div className="flex items-center rounded-xl bg-[var(--surface-subtle)] p-1 border border-[var(--border)]">
            <button
              onClick={() => setMode("poster")}
              className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                mode === "poster"
                  ? "bg-[var(--surface-elevated)] text-[var(--brand)] shadow-xs"
                  : "text-[var(--text-muted)] hover:text-[var(--text-main)]"
              }`}
            >
              <Ticket aria-hidden="true" className="h-4 w-4" />
              <span>分享海报</span>
            </button>
            <button
              onClick={() => setMode("long")}
              className={`flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                mode === "long"
                  ? "bg-[var(--surface-elevated)] text-[var(--brand)] shadow-xs"
                  : "text-[var(--text-muted)] hover:text-[var(--text-main)]"
              }`}
            >
              <Scroll aria-hidden="true" className="h-4 w-4" />
              <span>清单长图</span>
            </button>
          </div>

          {/* 配色主题选择；窄屏放不下时整颗按钮换行，不把按钮文字拆成两行 */}
          <div className="flex flex-wrap items-center gap-2">
            <span className="whitespace-nowrap text-xs font-medium text-[var(--text-muted)]">配色风格：</span>
            <div className="flex flex-wrap items-center gap-1.5">
              {[
                { id: "paper", label: "雅致米白", dot: "bg-[#FAF8F5] border-[#E8E1D5]" },
                { id: "clean", label: "纯白极简", dot: "bg-white border-slate-300" },
                { id: "slate", label: "深邃质感", dot: "bg-[#121E19] border-[#22382F]" },
              ].map((item) => (
                <button
                  key={item.id}
                  onClick={() => setTheme(item.id as PosterTheme)}
                  className={`flex items-center gap-1.5 whitespace-nowrap rounded-lg px-2.5 py-1 text-xs font-medium border transition ${
                    theme === item.id
                      ? "border-[var(--brand)] bg-[var(--brand-light)] text-[var(--brand)] font-bold"
                      : "border-transparent text-[var(--text-muted)] hover:bg-[var(--surface-subtle)]"
                  }`}
                >
                  <span className={`h-3 w-3 rounded-full border ${item.dot}`} />
                  <span>{item.label}</span>
                </button>
              ))}
            </div>
          </div>

          {/* 过滤控制 */}
          <label className="flex items-center gap-2 text-xs text-[var(--text-muted)] cursor-pointer select-none">
            <input
              type="checkbox"
              checked={hideSkipped}
              onChange={(e) => setHideSkipped(e.target.checked)}
              className="rounded border-[var(--border)] text-[var(--brand)] focus:ring-[var(--brand)]"
            />
            <span>隐藏已跳过的物品</span>
          </label>
        </div>

        {/* 预览区域 (居中滚动，采用 min-h-full + my-auto 杜绝长图顶部被截断的 Flex 溢出 Bug) */}
        <div className="flex-1 overflow-y-auto p-4 sm:p-6 bg-slate-900/5 dark:bg-black/20 min-h-[360px]">
          <div className="min-h-full flex flex-col items-center">
            <div className="my-auto w-full py-2">
              <FitWidth>
                {mode === "poster" ? (
                  <div className="shadow-xl rounded-3xl">
                    <SocialPoster
                      ref={posterRef}
                      plan={plan}
                      theme={theme}
                      hideSkipped={hideSkipped}
                    />
                  </div>
                ) : (
                  <div className="shadow-xl rounded-3xl">
                    <ChecklistLongImage
                      ref={longImageRef}
                      plan={plan}
                      theme={theme}
                      hideSkipped={hideSkipped}
                    />
                  </div>
                )}
              </FitWidth>
            </div>
          </div>
        </div>

        {/* 底部操作与提示栏 */}
        <div className="flex flex-wrap items-center justify-between gap-4 border-t border-[var(--border)] px-6 py-4 bg-[var(--surface-elevated)]">
          {/* 导出进度与结果显示在这里，平时显示保存建议；状态区常驻，内容变化时读屏才会播报 */}
          <div className="flex items-center gap-2 text-xs text-[var(--text-muted)]" role="status">
            {isExporting ? (
              <>
                <LoaderCircle aria-hidden="true" className="h-4 w-4 spin" />
                <span>正在生成图片…</span>
              </>
            ) : notice ? (
              <>
                {notice.ok
                  ? <CheckCircle2 aria-hidden="true" className="h-4 w-4 text-[var(--brand)]" />
                  : <AlertCircle aria-hidden="true" className="h-4 w-4 text-[var(--rose)]" />}
                <span className={notice.ok ? "text-[var(--text-main)]" : "text-[var(--rose)]"}>{notice.message}</span>
              </>
            ) : (
              <>
                <Sparkles aria-hidden="true" className="h-4 w-4 text-amber-500" />
                <span>建议保存到手机，安检和打包时没网也能查看</span>
              </>
            )}
          </div>

          <div className="flex items-center gap-3">
            {/* .btn 不在 Tailwind 的 layer 里，会盖过工具类，按钮外观只用 .btn 的变体 */}
            <button
              onClick={handleCopy}
              disabled={isExporting}
              className="btn text-[13px]"
            >
              <Copy aria-hidden="true" className="h-4 w-4" />
              <span>复制到剪贴板</span>
            </button>

            <button
              onClick={handleDownload}
              disabled={isExporting}
              className="btn primary text-[13px]"
            >
              <Download aria-hidden="true" className="h-4 w-4" />
              <span>{isExporting ? "正在生成…" : "保存图片"}</span>
            </button>
          </div>
        </div>
      </div>
    </dialog>
  )
}

// 海报和长图按导出尺寸排版，预览放不下时整体等比缩小；导出取的是节点自身尺寸，不受外层缩放影响
function FitWidth({ children }: { children: ReactNode }) {
  const outerRef = useRef<HTMLDivElement>(null)
  const innerRef = useRef<HTMLDivElement>(null)

  // 直接改样式而不走 state：ResizeObserver 回调在绘制前执行，改完当帧生效，不会先闪出未缩放的画面
  useEffect(() => {
    const outer = outerRef.current
    const inner = innerRef.current
    if (!outer || !inner) return
    const fit = () => {
      // 弹窗 showModal 之前不显示，宽度为 0，等打开后尺寸变化再算
      if (!outer.clientWidth) return
      const scale = Math.min(1, outer.clientWidth / inner.offsetWidth)
      inner.style.transform = `scale(${scale})`
      outer.style.height = `${inner.offsetHeight * scale}px`
    }
    const observer = new ResizeObserver(fit)
    observer.observe(outer)
    observer.observe(inner)
    return () => observer.disconnect()
  }, [])

  return (
    <div ref={outerRef} className="flex justify-center">
      <div ref={innerRef} className="w-max shrink-0 origin-top">{children}</div>
    </div>
  )
}
