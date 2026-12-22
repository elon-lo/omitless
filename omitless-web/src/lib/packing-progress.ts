export function packingProgress(total: number, packed: number, skipped: number) {
  const processed = packed + skipped
  const remaining = total - processed
  const status = total === 0 ? "暂无物品" : processed === 0 ? "待准备" : remaining > 0 ? "准备中" : skipped > 0 ? "全部已处理" : "全部准备完成"
  return { processed, remaining, status, percent: total ? processed / total * 100 : 0 }
}

// 计划页与两张导出图按清单项现数，历史页用接口给的计数直接调用 packingProgress
export function itemProgress(items: { state: string }[]) {
  const packed = items.filter(item => item.state === "PACKED").length
  const skipped = items.filter(item => item.state === "SKIPPED").length
  return { total: items.length, packed, skipped, ...packingProgress(items.length, packed, skipped) }
}
