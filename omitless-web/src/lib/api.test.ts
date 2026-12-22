import { afterEach, describe, expect, it, vi } from "vitest"
import { api, hasSessionHint } from "./api"
import type { AddPackingItemDTO } from "./types"

afterEach(() => vi.unstubAllGlobals())

it.each<AddPackingItemDTO["category"]>(["OTHER", "UMBRELLA"])("新增物品请求原样发送 %s 类别与人群数组", async category => {
  const body: AddPackingItemDTO = {
    name: "雨伞", section: "IN_LUGGAGE", category, quantity: 1, audience: ["ADULT", "CHILD"], recommendationNote: "下雨备用",
  }
  const saved = { ...body, id: "7", state: "TO_PACK", origin: "USER", citations: [], sortOrder: 0 }
  const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(new Response(JSON.stringify({ errorCode: "200", data: saved })))
  vi.stubGlobal("fetch", fetchMock)

  expect(await api.addItem("42", body)).toEqual(saved)

  expect(fetchMock).toHaveBeenCalledOnce()
  expect(fetchMock).toHaveBeenCalledWith("/api/plans/42/items", expect.objectContaining({ method: "POST", credentials: "include" }))
  const sent = JSON.parse(fetchMock.mock.calls[0][1]!.body as string)
  expect(sent).toEqual(body)
})

it("修改物品使用 POST 只发送变更字段", async () => {
  const fetchMock = vi.fn<typeof fetch>().mockResolvedValue(new Response(JSON.stringify({ errorCode: "200", data: { id: "7" } })))
  vi.stubGlobal("fetch", fetchMock)

  await api.editItem("42", "7", { state: "PACKED" })

  expect(fetchMock).toHaveBeenCalledWith("/api/plans/42/items/7", expect.objectContaining({ method: "POST", credentials: "include" }))
  expect(JSON.parse(fetchMock.mock.calls[0][1]!.body as string)).toEqual({ state: "PACKED" })
})

it("助手消息与批量应用都用 POST 发往计划下的接口", async () => {
  // 响应体只能读一次，每次调用新建
  const fetchMock = vi.fn<typeof fetch>().mockImplementation(async () => new Response(JSON.stringify({ errorCode: "200", data: {} })))
  vi.stubGlobal("fetch", fetchMock)
  const message = { message: "防晒的都不带了", requestId: "r-1", conversationId: "c-1" }
  const changes = { adds: [], edits: [{ itemId: "7", edit: { state: "SKIPPED" as const } }] }

  await api.assistantMessage("42", message)
  await api.applyChanges("42", changes)

  expect(fetchMock).toHaveBeenNthCalledWith(1, "/api/plans/42/assistant/messages", expect.objectContaining({ method: "POST", credentials: "include" }))
  expect(JSON.parse(fetchMock.mock.calls[0][1]!.body as string)).toEqual(message)
  expect(fetchMock).toHaveBeenNthCalledWith(2, "/api/plans/42/items/batch", expect.objectContaining({ method: "POST", credentials: "include" }))
  expect(JSON.parse(fetchMock.mock.calls[1][1]!.body as string)).toEqual(changes)
})

it("从城市接口获取同码地区的独立选项", async () => {
  const cities = [
    { code: "710000", name: "台北", locationId: "101320101", provinceName: "台湾省", prefectureName: "台北市" },
    { code: "710000", name: "高雄", locationId: "101340201", provinceName: "台湾省", prefectureName: "高雄市" },
  ]
  vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({ errorCode: "200", data: cities }))))
  expect(await api.listCities()).toEqual(cities)
  expect(fetch).toHaveBeenCalledWith("/api/cities", expect.objectContaining({ credentials: "include" }))
})

describe("认证错误反馈", () => {
  it("登录失败留在表单内，业务请求失效清除会话提示位并保留返回地址", async () => {
    const store: Record<string, string> = {}
    const assign = vi.fn()
    vi.stubGlobal("window", {
      location: { pathname: "/plans/42", assign },
      localStorage: {
        getItem: (key: string) => store[key] ?? null,
        setItem: (key: string, value: string) => { store[key] = value },
        removeItem: (key: string) => { delete store[key] },
      },
    })
    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({
      errorCode: "200", errorMessage: "成功", userTip: "", data: { id: "7", username: "test_user" },
    }))))
    expect(hasSessionHint()).toBe(false)
    expect(await api.login("test_user", "good_password")).toEqual({ id: "7", username: "test_user" })
    expect(hasSessionHint()).toBe(true)

    vi.stubGlobal("fetch", vi.fn(async () => new Response(JSON.stringify({
      errorCode: "10003", errorMessage: "未登录", userTip: "登录状态已失效", data: null,
    }), { status: 401 })))
    await expect(api.login("test_user", "test_password")).rejects.toMatchObject({ httpStatus: 401 })
    expect(assign).not.toHaveBeenCalled()
    expect(hasSessionHint()).toBe(true)

    await expect(api.getPlan("42")).rejects.toMatchObject({ httpStatus: 401 })
    expect(hasSessionHint()).toBe(false)
    expect(assign).toHaveBeenCalledWith(expect.stringContaining("from=%2Fplans%2F42"))
    expect(fetch).toHaveBeenCalledWith("/api/plans/42", expect.objectContaining({ credentials: "include" }))
  })
})
