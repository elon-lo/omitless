import { readFileSync } from "node:fs"
import { describe, expect, it } from "vitest"
import { isError, isProgress, isResult } from "@/hooks/useSseStream"
import { ITEM_AUDIENCES, ITEM_CATEGORIES, audienceLabel, isItemCategory } from "./types"

// 仓库根目录 contracts/ 下的样例由 Java、Python、Web 三端测试共同读取
function contract(name: string): string {
  return readFileSync(new URL(`../../../contracts/${name}`, import.meta.url), "utf-8")
}

const REQUEST_ID = "00000000-0000-0000-0000-000000000001"

describe("三端共用契约样例", () => {
  it("类别与人群取值和共享词表一致", () => {
    const vocabulary = JSON.parse(contract("vocabulary.json")) as { itemCategories: string[]; itemAudiences: string[] }
    expect([...ITEM_CATEGORIES]).toEqual(vocabulary.itemCategories)
    expect([...ITEM_AUDIENCES]).toEqual(vocabulary.itemAudiences)
  })

  it("前端内置的弱密码名单与共享名单一致", () => {
    expect(readFileSync(new URL("./weak-passwords.txt", import.meta.url), "utf-8")).toBe(contract("weak-passwords.txt"))
  })

  it("SSE 样例每个事件都通过前端的严格校验", () => {
    const records = contract("sse-events.ndjson").trim().split("\n").map(line => JSON.parse(line) as { event: string; data: unknown })
    for (const { event, data } of records) {
      const valid = event === "progress" ? isProgress(data, REQUEST_ID) : event === "result" ? isResult(data, REQUEST_ID) : isError(data, REQUEST_ID)
      expect(valid, event).toBe(true)
    }
    const result = records.find(record => record.event === "result")!.data as { plan: { items: Array<{ category: string; audience: string[] }> } }
    const item = result.plan.items[0]
    expect(isItemCategory(item.category)).toBe(true)
    expect(audienceLabel(item.audience)).toBe("成人")
  })

  it("推荐输出样例的物品与提醒符合前端展示所需的字段", () => {
    const output = JSON.parse(contract("recommendation-output.json")) as {
      items: Array<{ category: string; audience: string[] }>
      complianceNotices: Array<{ title: string; text: string; citations: Array<{ sourceId: string }>; verified: boolean }>
      sources: Array<{ sourceId: string; excerpt?: string | null }>
    }
    for (const item of output.items) {
      expect(isItemCategory(item.category)).toBe(true)
      expect(item.audience.every(value => (ITEM_AUDIENCES as readonly string[]).includes(value))).toBe(true)
    }
    expect(output.complianceNotices.every(notice => notice.title.length > 0 && notice.title.length <= 30)).toBe(true)
    // 降级的提醒 verified 为 false，提醒卡据此直接展开原文
    expect(output.complianceNotices.map(notice => notice.verified)).toEqual([true, false])
    // 核验弹窗按 sourceId 找到来源展示原文，被引来源都要在 sources 里且带原文
    for (const citation of output.complianceNotices.flatMap(notice => notice.citations)) {
      expect(output.sources.find(source => source.sourceId === citation.sourceId)?.excerpt).toBeTruthy()
    }
  })
})
