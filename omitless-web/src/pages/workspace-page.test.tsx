import { renderToStaticMarkup } from "react-dom/server"
import { StaticRouter } from "react-router-dom/server"
import { QueryClient, QueryClientProvider, type UseQueryResult } from "@tanstack/react-query"
import { afterEach, expect, it, vi } from "vitest"
import { WorkspacePage } from "./workspace-page"
import {
  TRIP_TEMPLATES, TripForm, applyTripTemplate, initialTripForm, toRequest, validateTripForm, type TripFormState,
} from "@/components/trip-form"
import type { GeoCityVO } from "@/lib/types"

vi.mock("@/hooks/useSseStream", () => ({ useSseStream: () => ({ status: "idle" }) }))

afterEach(() => vi.useRealTimers())

function renderPage() {
  return renderToStaticMarkup(<QueryClientProvider client={new QueryClient()}><StaticRouter location="/"><WorkspacePage /></StaticRouter></QueryClientProvider>)
}

// 北京 0 点 05 分时 UTC 和西半球仍是前一天，按本地日期取会差一天
it.each(["2026-01-31", "2026-02-01", "2026-12-31"])("新建计划默认北京时间当天 %s，不增加七天", day => {
  vi.useFakeTimers()
  vi.setSystemTime(new Date(`${day}T00:05:00+08:00`))
  const html = renderPage()
  expect(html).toMatch(new RegExp(`id="startDate"[^>]*min="${day}"[^>]*value="${day}"`))
})

it("表单提供出行目的、婴儿人数、住宿与行李方式，选填胶囊默认不选", () => {
  const html = renderPage()
  expect(html).toContain('name="purpose" checked="" value="TOURISM"')
  expect(html).toContain('id="infant"')
  expect(html).toContain('role="group" aria-label="行李方式"')
  expect(html).toContain('role="group" aria-label="住宿类型"')
  for (const label of ["有托运行李", "仅随身行李", "酒店", "民宿·公寓", "亲友家", "露营"]) {
    expect(html).toContain(`aria-pressed="false">${label}</button>`)
  }
  expect(html).not.toContain("暂不确定")
  expect(html).not.toContain("可不选")
  expect(html).not.toMatch(/type="checkbox" checked=""/)
})

it("出行信息预览以票根展示，未选城市时显示占位", () => {
  const html = renderPage()
  expect(html).toContain('class="ticket-city empty"')
  expect(html).toContain('aria-label="飞机"')
  expect(html).toContain("1 成人")
  expect(html).toContain("航司未定")
  expect(html).not.toContain("case-art")
})

it("航司默认不指定并呈占位态，提交时省略航司、行李方式与住宿", () => {
  const html = renderPage()
  const airline = html.match(/<select[^>]*>(?:(?!<\/select>).)*CA<\/option>.*?<\/select>/)?.[0] ?? ""
  expect(airline).toMatch(/^<select class="is-placeholder"><option value="" selected="">不指定或其他航司<\/option>/)
  expect(airline).toContain('<option value="CA">中国国际航空 CA</option>')
  expect(renderForm({ ...initialTripForm(), airline: "CA" })).not.toContain('class="is-placeholder"')
  expect(html).not.toContain(">清除</button>")
  const request = toRequest({ ...initialTripForm(), departure: "101010100", destination: "101020100" }, CITIES)
  expect(request).toMatchObject({ airline: undefined, baggageMode: undefined, accommodation: undefined })
})

it("表单只提示必填项，同城、人数与日期范围交给 Java 校验", () => {
  const cities = [{ code: "110000", name: "北京", locationId: "101010100", provinceName: "北京市", prefectureName: "北京市" }]
  expect(validateTripForm({ ...initialTripForm(), startDate: "", days: 0 }, cities)).toEqual({
    departure: "请选择出发城市", destination: "请选择目的地", startDate: "请选择出发日期", days: "请填写出行天数",
  })
  const businessInvalid = {
    ...initialTripForm(), departure: "101010100", destination: "101010100",
    adult: 0, child: 30, startDate: "2000-01-01", days: 99,
  }
  expect(validateTripForm(businessInvalid, cities)).toEqual({})
})

const TEMPLATE_TEXTS = [
  ["亲子海岛游 · 飞机", "2 位成人、1 位儿童，去三亚", "北京出发，6 天，中国南方航空 CZ，有托运行李，旅游度假，海滨游泳，住酒店"],
  ["带婴儿探亲 · 自驾", "2 位成人、1 位婴儿，去苏州", "上海出发，4 天，探亲访友，住亲友家"],
  ["陪老人出游 · 火车", "1 位成人、2 位老人，去西安", "郑州出发，8 天，旅游度假，摄影航拍，行动不便，住酒店"],
  ["单人商务出差 · 飞机", "1 位成人，去深圳", "杭州出发，3 天，中国国际航空 CA，仅随身行李，商务出差，住酒店，备注：需要参加一次正式会议"],
]

const CITIES: GeoCityVO[] = [
  { code: "110000", name: "北京", locationId: "101010100", provinceName: "北京市", prefectureName: "北京市" },
  { code: "310000", name: "上海", locationId: "101020100", provinceName: "上海市", prefectureName: "上海市" },
  { code: "460200", name: "三亚", locationId: "101310201", provinceName: "海南省", prefectureName: "三亚市" },
  { code: "320500", name: "苏州", locationId: "101190401", provinceName: "江苏省", prefectureName: "苏州市" },
  { code: "410100", name: "郑州", locationId: "101180101", provinceName: "河南省", prefectureName: "郑州市" },
  { code: "610100", name: "西安", locationId: "101110101", provinceName: "陕西省", prefectureName: "西安市" },
  { code: "330100", name: "杭州", locationId: "101210101", provinceName: "浙江省", prefectureName: "杭州市" },
  { code: "440300", name: "深圳", locationId: "101280601", provinceName: "广东省", prefectureName: "深圳市" },
]

function template(name: string) {
  return TRIP_TEMPLATES.find(item => item.name === name)!
}

function renderForm(form: TripFormState) {
  const cityQuery = { data: [], isSuccess: true, isLoading: false, isError: false } as unknown as UseQueryResult<GeoCityVO[]>
  return renderToStaticMarkup(
    <TripForm form={form} onChange={() => {}} cityQuery={cityQuery} busy={false} submitDisabled={false} onSubmit={() => {}} onCancel={() => {}} />,
  )
}

it("新建页提供四个示例行程，名称写明交通，按钮小字写明同行人与目的地，默认都不高亮", () => {
  const html = renderPage()
  expect(TRIP_TEMPLATES.map(item => item.name)).toEqual(TEMPLATE_TEXTS.map(([name]) => name))
  for (const [name, traits] of TEMPLATE_TEXTS) {
    expect(html).toContain(`<strong>${name}</strong><small>${traits}</small>`)
  }
  expect(html).not.toContain('aria-pressed="true"')
})

it("场景模板覆盖三种交通方式，天数各不相同，预填除出发日期外的全部出行信息", () => {
  const form: TripFormState = {
    ...initialTripForm(), departure: "101010100", destination: "101020100", departureText: "北京市", destinationText: "上海市",
    startDate: "2026-11-01", days: 7, transportation: "TRAIN", airline: "MU",
    activities: ["HIKING"], needs: ["CHRONIC_MEDICATION"], note: "参加婚礼",
  }
  const city = (name: string) => {
    const { code, locationId } = CITIES.find(item => item.name === name)!
    return { code, name, locationId }
  }
  const trip = (from: string, to: string, travelDays: number) => ({ departureCity: city(from), destinationCity: city(to), startDate: "2026-11-01", travelDays })
  const request = (name: string) => toRequest(applyTripTemplate(form, template(name)), CITIES)
  expect(new Set(TRIP_TEMPLATES.map(item => item.values.days)).size).toBe(TRIP_TEMPLATES.length)
  expect(TRIP_TEMPLATES.map(item => item.values.days)).not.toContain(initialTripForm().days)
  expect(request("亲子海岛游 · 飞机")).toEqual({
    ...trip("北京", "三亚", 6), tripPurpose: "TOURISM", adultCount: 2, childCount: 1, infantCount: 0, elderlyCount: 0,
    transportation: "AIR", airline: "CZ", baggageMode: "CHECKED", accommodation: "HOTEL",
    activityTags: ["BEACH"], specialNeeds: [], note: undefined,
  })
  expect(request("带婴儿探亲 · 自驾")).toEqual({
    ...trip("上海", "苏州", 4), tripPurpose: "VISITING", adultCount: 2, childCount: 0, infantCount: 1, elderlyCount: 0,
    transportation: "CAR", airline: undefined, baggageMode: undefined, accommodation: "RELATIVES",
    activityTags: [], specialNeeds: [], note: undefined,
  })
  expect(request("陪老人出游 · 火车")).toEqual({
    ...trip("郑州", "西安", 8), tripPurpose: "TOURISM", adultCount: 1, childCount: 0, infantCount: 0, elderlyCount: 2,
    transportation: "TRAIN", airline: undefined, baggageMode: undefined, accommodation: "HOTEL",
    activityTags: ["PHOTOGRAPHY"], specialNeeds: ["LIMITED_MOBILITY"], note: undefined,
  })
  expect(request("单人商务出差 · 飞机")).toEqual({
    ...trip("杭州", "深圳", 3), tripPurpose: "BUSINESS", adultCount: 1, childCount: 0, infantCount: 0, elderlyCount: 0,
    transportation: "AIR", airline: "CA", baggageMode: "CARRY_ON_ONLY", accommodation: "HOTEL",
    activityTags: [], specialNeeds: [], note: "需要参加一次正式会议",
  })
})

it("切换模板时整组替换，不残留上一个模板的城市、航司、行李方式和备注", () => {
  const business = applyTripTemplate(initialTripForm(), template("单人商务出差 · 飞机"))
  expect(applyTripTemplate(business, template("带婴儿探亲 · 自驾"))).toMatchObject({
    transportation: "CAR", airline: "", baggage: "", note: "", purpose: "VISITING", activities: [], needs: [],
    departure: "101020100", departureText: "上海市", destination: "101190401", destinationText: "江苏省 / 苏州市",
  })
})

it("表单与模板一致时高亮该模板并提示核对，改了任一字段就不再提示", () => {
  const pressedTemplates = (html: string) => html.match(/class="choice template-choice [^"]*" aria-pressed="true"/g) ?? []
  for (const [name, traits, rest] of TEMPLATE_TEXTS) {
    const html = renderForm(applyTripTemplate(initialTripForm(), template(name)))
    expect(pressedTemplates(html)).toHaveLength(1)
    expect(html).toContain(`已填入示例「${name}」：${traits}，${rest}。出发日期不会被示例改动，其他信息请按实际核对。`)
  }
  const form = applyTripTemplate(initialTripForm(), template("亲子海岛游 · 飞机"))
  const templateHtml = renderForm(form)
  expect(templateHtml).toContain('aria-pressed="true">有托运行李</button>')
  expect(templateHtml).toContain('aria-pressed="true">酒店</button>')
  for (const edited of [{ ...form, child: 2 }, { ...form, activities: [] }, { ...form, destination: "101020100" }, { ...form, days: 7 }]) {
    const html = renderForm(edited)
    expect(pressedTemplates(html)).toHaveLength(0)
    expect(html).not.toContain("已填入示例「")
  }
})
