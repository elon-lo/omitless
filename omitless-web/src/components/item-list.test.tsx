import { renderToStaticMarkup } from "react-dom/server"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { expect, it } from "vitest"
import { ItemList } from "./item-list"
import { editItemKey } from "@/hooks/useQueries"
import type { PackingItemVO } from "@/lib/types"

function item(id: string, name: string): PackingItemVO {
  return { id, name, quantity: 1, audience: ["ALL"], section: "IN_LUGGAGE", state: "TO_PACK", origin: "AI", citations: [], sortOrder: Number(id) }
}

it("只锁正在保存的物品，其他物品仍可勾选", () => {
  const client = new QueryClient()
  // execute 同步进入保存中；mutationFn 不返回，模拟请求还在路上
  void client.getMutationCache().build(client, { mutationKey: editItemKey("42"), mutationFn: () => new Promise(() => {}) })
    .execute({ itemId: "1", body: { state: "PACKED" } })
  const html = renderToStaticMarkup(
    <QueryClientProvider client={client}>
      <ItemList planId="42" items={[item("1", "雨伞"), item("2", "充电宝")]} sources={[]} travelers={{ adultCount: 1, childCount: 0, infantCount: 0, elderlyCount: 0 }} />
    </QueryClientProvider>,
  )
  const checkbox = (name: string) => html.match(new RegExp(`<input[^>]*aria-label="${name}：标记已装好"[^>]*>`))?.[0]
  expect(checkbox("雨伞")).toContain('disabled=""')
  expect(checkbox("充电宝")).toBeDefined()
  expect(checkbox("充电宝")).not.toContain('disabled=""')
})
