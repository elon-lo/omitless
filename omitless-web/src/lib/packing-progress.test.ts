import { describe, expect, it } from "vitest"
import { packingProgress } from "./packing-progress"

describe("准备进度", () => {
  it.each([
    [0, 0, 0, "暂无物品", 0],
    [3, 0, 0, "待准备", 0],
    [4, 1, 1, "准备中", 50],
    [3, 3, 0, "全部准备完成", 100],
    [3, 1, 2, "全部已处理", 100],
    [3, 0, 3, "全部已处理", 100],
    [4, 3, 0, "准备中", 75],
  ])("总数 %i，装好 %i，不带 %i", (total, packed, skipped, status, percent) => {
    expect(packingProgress(total, packed, skipped)).toEqual({
      status, percent, processed: packed + skipped, remaining: total - packed - skipped,
    })
  })
})
