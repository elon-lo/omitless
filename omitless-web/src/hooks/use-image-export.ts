import { useState, useCallback } from "react"
import { toPng, toBlob } from "html-to-image"

// 导出结果交给调用方展示：导出弹窗位于 top layer，toast 会被遮罩挡住
export interface ExportResult {
  ok: boolean
  message: string
}

export function useImageExport() {
  const [isExporting, setIsExporting] = useState(false)

  const exportToPng = useCallback(
    async (element: HTMLElement | null, filename: string): Promise<ExportResult> => {
      if (!element) return { ok: false, message: "图片还没准备好，请稍后再试" }

      setIsExporting(true)

      try {
        const dataUrl = await toPng(element, { pixelRatio: 2, cacheBust: true })

        // 触发安全下载
        const link = document.createElement("a")
        link.download = filename.endsWith(".png") ? filename : `${filename}.png`
        link.href = dataUrl
        link.click()

        return { ok: true, message: "图片已开始下载" }
      } catch (err) {
        console.error("Failed to export image:", err)
        return { ok: false, message: "图片生成失败，请重试" }
      } finally {
        setIsExporting(false)
      }
    },
    []
  )

  const copyToClipboard = useCallback(
    async (element: HTMLElement | null): Promise<ExportResult> => {
      if (!element) return { ok: false, message: "图片还没准备好，请稍后再试" }

      if (!navigator.clipboard || typeof ClipboardItem === "undefined") {
        return { ok: false, message: "当前浏览器不支持复制图片，请改用「保存图片」" }
      }

      setIsExporting(true)

      try {
        const blob = await toBlob(element, { pixelRatio: 2, cacheBust: true })

        if (!blob) {
          throw new Error("Blob creation failed")
        }

        await navigator.clipboard.write([
          new ClipboardItem({
            "image/png": blob,
          }),
        ])

        return { ok: true, message: "已复制，可直接粘贴到聊天窗口" }
      } catch (err) {
        console.error("Failed to copy image to clipboard:", err)
        return { ok: false, message: "复制失败，请改用「保存图片」" }
      } finally {
        setIsExporting(false)
      }
    },
    []
  )

  return {
    isExporting,
    exportToPng,
    copyToClipboard,
  }
}
