import { afterEach, expect, it, vi } from "vitest"
import { MutationObserver, QueryClient, type MutationObserverOptions } from "@tanstack/react-query"
import { useAddItem, useEditItem, useLogin, useLogout, usePlans, useRegister, type EditItemVariables } from "./useQueries"
import { ApiError } from "@/lib/api"
import { qk } from "@/lib/query"
import type { PageResult, PackingItemVO, PackingPlanSummaryVO, PackingPlanVO, UserVO } from "@/lib/types"

const { client, plansQuery } = vi.hoisted(() => ({
  plansQuery: vi.fn(),
  client: { current: undefined as unknown },
}))
vi.mock("@tanstack/react-query", async importOriginal => ({
  ...await importOriginal<typeof import("@tanstack/react-query")>(),
  useQueryClient: () => client.current,
  useQuery: plansQuery,
  // 直接返回配置，修改物品的用例交给真实的 MutationObserver 执行
  useMutation: (options: unknown) => options,
}))

afterEach(() => vi.unstubAllGlobals())

it("历史计划按页请求六条并使用独立缓存", async () => {
  const fetchMock = vi.fn().mockResolvedValue(new Response(JSON.stringify({
    errorCode: "200", data: { items: [], total: 7, pageNo: 1, pageSize: 6 },
  })))
  vi.stubGlobal("fetch", fetchMock)
  usePlans(1)
  usePlans(2)
  const [first, second] = plansQuery.mock.calls.map(([options]) => options) as Array<{
    queryKey: readonly unknown[]
    queryFn: () => Promise<PageResult<PackingPlanSummaryVO>>
  }>
  expect(first.queryKey).toEqual([...qk.plans, 1])
  expect(second.queryKey).toEqual([...qk.plans, 2])
  await first.queryFn()
  expect(fetchMock).toHaveBeenLastCalledWith("/api/plans?pageNo=1&pageSize=6", expect.objectContaining({ credentials: "include" }))
  fetchMock.mockResolvedValue(new Response(JSON.stringify({
    errorCode: "200", data: { items: [], total: 7, pageNo: 2, pageSize: 6 },
  })))
  const last = await second.queryFn()
  expect(fetchMock).toHaveBeenLastCalledWith("/api/plans?pageNo=2&pageSize=6", expect.anything())
  expect(last.pageNo).toBe(2)
  expect(last.pageSize).toBe(6)
})

it("新增物品成功后刷新详情与历史缓存", async () => {
  const queryClient = new QueryClient()
  const invalidateQueries = vi.spyOn(queryClient, "invalidateQueries").mockResolvedValue()
  client.current = queryClient
  const { onSuccess } = useAddItem("42") as unknown as { onSuccess: () => Promise<unknown> }
  await onSuccess()
  expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: qk.plan("42") })
  expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: qk.plans })
})

const citation = { sourceId: "rule-001", title: "携带规则", sourceUrl: "https://example.com/rule" }

function item(id: string, overrides: Partial<PackingItemVO> = {}): PackingItemVO {
  return { id, name: `物品${id}`, quantity: 1, audience: ["ALL"], section: "IN_LUGGAGE", state: "TO_PACK", origin: "AI", citations: [], sortOrder: Number(id), ...overrides }
}

function planWith(items: PackingItemVO[]): PackingPlanVO {
  return {
    id: "42", departureCityName: "北京", destinationCityName: "三亚", tripPurpose: "TOURISM",
    adultCount: 1, childCount: 0, infantCount: 0, elderlyCount: 0, activityTags: [], specialNeeds: [], startDate: "2026-09-20", travelDays: 3,
    transportation: "AIR", complianceNotices: [], packingTips: [], sources: [], degradationCodes: [], generationMeta: {},
    createdAt: "2026-09-12", updatedAt: "2026-09-12", items,
  }
}

// fetch 挂起到用例手动给出响应，用来观察请求在路上时的缓存
function pendingFetch() {
  let respond: (response: Response) => void = () => {}
  const fetchMock = vi.fn(() => new Promise<Response>(resolve => { respond = resolve }))
  vi.stubGlobal("fetch", fetchMock)
  return { fetchMock, respond: (response: Response) => respond(response) }
}

function startEdit(queryClient: QueryClient, variables: EditItemVariables) {
  client.current = queryClient
  const options = useEditItem("42") as unknown as MutationObserverOptions<PackingItemVO, Error, EditItemVariables, unknown>
  return new MutationObserver(queryClient, options).mutate(variables)
}

const cachedItems = (queryClient: QueryClient) => queryClient.getQueryData<PackingPlanVO>(qk.plan("42"))?.items ?? []
const ok = (data: unknown) => new Response(JSON.stringify({ errorCode: "200", data }))

it("勾选先改缓存，成功后写入接口返回的物品，不再重拉计划详情", async () => {
  const queryClient = new QueryClient()
  queryClient.setQueryData(qk.plan("42"), planWith([item("1", { name: "雨伞" }), item("2")]))
  const invalidateQueries = vi.spyOn(queryClient, "invalidateQueries")
  const { fetchMock, respond } = pendingFetch()
  const saving = startEdit(queryClient, { itemId: "1", body: { state: "PACKED" } })
  // 请求还没返回，勾选已经生效
  await vi.waitFor(() => expect(cachedItems(queryClient).map(value => value.state)).toEqual(["PACKED", "TO_PACK"]))
  expect(fetchMock).toHaveBeenCalledWith("/api/plans/42/items/1", expect.objectContaining({ method: "POST", body: JSON.stringify({ state: "PACKED" }) }))
  respond(ok(item("1", { name: "折叠伞", state: "PACKED" })))
  await saving
  // 缓存里是接口返回的物品
  expect(cachedItems(queryClient)[0]).toMatchObject({ name: "折叠伞", state: "PACKED" })
  expect(invalidateQueries).toHaveBeenCalledWith({ queryKey: qk.plans })
  expect(invalidateQueries).not.toHaveBeenCalledWith({ queryKey: qk.plan("42") })
})

it("保存失败只回滚出错的那一项，同时在保存的其他物品不受影响", async () => {
  const queryClient = new QueryClient()
  queryClient.setQueryData(qk.plan("42"), planWith([item("1"), item("2")]))
  const { respond } = pendingFetch()
  const saving = startEdit(queryClient, { itemId: "1", body: { state: "PACKED" } })
  await vi.waitFor(() => expect(cachedItems(queryClient)[0].state).toBe("PACKED"))
  // 第一项的请求还在路上时，第二项也被乐观改成已跳过
  queryClient.setQueryData<PackingPlanVO>(qk.plan("42"), plan => plan && { ...plan, items: plan.items.map(value => value.id === "2" ? { ...value, state: "SKIPPED" } : value) })
  respond(new Response(JSON.stringify({ errorCode: "500", userTip: "保存失败" }), { status: 500 }))
  await expect(saving).rejects.toThrow("保存失败")
  expect(cachedItems(queryClient).map(value => value.state)).toEqual(["TO_PACK", "SKIPPED"])
})

it("改名等编辑不做乐观更新，以接口返回为准", async () => {
  const queryClient = new QueryClient()
  queryClient.setQueryData(qk.plan("42"), planWith([item("1", { name: "雨伞", citations: [citation] })]))
  const { fetchMock, respond } = pendingFetch()
  const saving = startEdit(queryClient, { itemId: "1", body: { name: "折叠伞" } })
  await vi.waitFor(() => expect(fetchMock).toHaveBeenCalled())
  expect(cachedItems(queryClient)[0]).toMatchObject({ name: "雨伞", citations: [citation] })
  // 服务端改名时清空引用，缓存跟着接口返回走
  respond(ok(item("1", { name: "折叠伞", origin: "USER_EDITED" })))
  await saving
  expect(cachedItems(queryClient)[0]).toMatchObject({ name: "折叠伞", origin: "USER_EDITED", citations: [] })
})

it("登录与注册直接把返回的用户写入缓存并清除旧 401，退出时保留公开城市列表缓存", async () => {
  const queryClient = new QueryClient()
  client.current = queryClient
  const cities = [{ code: "110000", name: "北京", locationId: "101010100", provinceName: "北京市", prefectureName: "北京市" }]
  queryClient.setQueryData(qk.cities, cities)
  queryClient.setQueryData(qk.plans, { items: [], total: 0, pageNo: 1, pageSize: 6 })
  // 模拟此前 /api/auth/me 返回过 401 错误态
  await queryClient.fetchQuery({
    queryKey: qk.me,
    queryFn: () => Promise.reject(new ApiError("10003", "请先登录", 401)),
    retry: false,
  }).catch(() => {})
  expect(queryClient.getQueryState(qk.me)?.status).toBe("error")

  const invalidateQueries = vi.spyOn(queryClient, "invalidateQueries")
  vi.stubGlobal("fetch", vi.fn(async () => ok({ id: "7", username: "tester" } satisfies UserVO)))
  const loginOptions = useLogin() as unknown as MutationObserverOptions<UserVO, Error, { username: string; password: string }>
  await new MutationObserver(queryClient, loginOptions).mutate({ username: "tester", password: "password123" })

  expect(queryClient.getQueryData(qk.me)).toEqual({ id: "7", username: "tester" })
  expect(queryClient.getQueryState(qk.me)?.error).toBeNull()
  expect(queryClient.getQueryData(qk.plans)).toBeUndefined()
  expect(queryClient.getQueryData(qk.cities)).toEqual(cities)
  expect(invalidateQueries).not.toHaveBeenCalledWith({ queryKey: qk.me })

  vi.stubGlobal("fetch", vi.fn(async () => ok({ id: "8", username: "new_user" } satisfies UserVO)))
  const registerOptions = useRegister() as unknown as MutationObserverOptions<UserVO, Error, { username: string; password: string }>
  await new MutationObserver(queryClient, registerOptions).mutate({ username: "new_user", password: "password123" })
  expect(queryClient.getQueryData(qk.me)).toEqual({ id: "8", username: "new_user" })

  vi.stubGlobal("fetch", vi.fn(async () => ok(null)))
  const logoutOptions = useLogout() as unknown as MutationObserverOptions<void, Error, void>
  await new MutationObserver(queryClient, logoutOptions).mutate()
  expect(queryClient.getQueryData(qk.me)).toBeUndefined()
  expect(queryClient.getQueryData(qk.cities)).toEqual(cities)
})
