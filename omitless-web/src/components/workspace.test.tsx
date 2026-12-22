import { renderToStaticMarkup } from "react-dom/server"
import { StaticRouter } from "react-router-dom/server"
import { QueryClient, QueryClientProvider } from "@tanstack/react-query"
import { afterEach, describe, expect, it, vi } from "vitest"
import { Workspace } from "./workspace"
import { parseWeather, precipitationHint, uvHint } from "@/lib/weather"
import { CitationLinks } from "./citation-links"
import { EvidenceSources } from "./notice-card"
import type { DailyWeather, PackingPlanVO, WeatherAlert, WeatherContext, WeatherPart } from "@/lib/types"

const source = { sourceId: "rule-001", title: "携带规则", authority: "发布机构", sourceUrl: "https://example.com/rule" }
const sources = [source, { ...source, sourceId: "rule-002" }, { ...source, sourceId: "other-001", sourceUrl: "https://example.com/other" }]
const plan: PackingPlanVO = {
  id: "42", departureLocationId: "101010100", departureCityName: "北京", destinationLocationId: "101310201", destinationCityName: "三亚",
  tripPurpose: "TOURISM", adultCount: 1, childCount: 0, infantCount: 0, elderlyCount: 0, activityTags: [], specialNeeds: [], startDate: "2026-09-20", travelDays: 3,
  transportation: "AIR", airline: "CA", complianceNotices: [], packingTips: [], sources, degradationCodes: [], generationMeta: {},
  createdAt: "2026-09-12", updatedAt: "2026-09-12", items: [],
}

afterEach(() => vi.unstubAllGlobals())

it("整体建议在抬头的锦囊卡中展示一次并保留旧计划内容", () => {
  const tip = "确认接口与功率兼容后，可共享多口充电器；分开行动时分别准备。"
  const html = renderPlan({ ...plan, packingTips: [tip, "出发前检查天气。"] })
  expect(html.split(tip)).toHaveLength(2)
  expect(html).toContain("AI 出行锦囊")
  expect(html).toContain("出发前检查天气。")
  expect(html.indexOf(tip)).toBeLessThan(html.indexOf("行李清单"))
  expect(html).toContain("不随清单修改自动更新")
})

it("没有减负建议时不虚构已精简的成果", () => {
  expect(renderPlan(plan)).not.toContain("出行建议")
})

it("合规提醒未通过原文核对时说明已改为展示原文或删除", () => {
  const html = renderPlan({ ...plan, degradationCodes: ["NOTICE_UNVERIFIED"] })
  expect(html).toContain("部分合规提醒的 AI 摘要未通过官方原文核对，已改为展示所引原文或从计划中删除")
  expect(html).not.toContain("部分辅助信息未能获取")
})

function renderPlan(value: PackingPlanVO) {
  return renderToStaticMarkup(<QueryClientProvider client={new QueryClient()}><StaticRouter location="/"><Workspace plan={value} /></StaticRouter></QueryClientProvider>)
}

function weatherPart<T>(data: T[], status: WeatherPart<T>["status"] = "SUCCESS"): WeatherPart<T> {
  return { status, data }
}

function snapshot(overrides: Partial<WeatherContext> = {}): WeatherContext {
  return { schemaVersion: 3, provider: "qweather", daily: weatherPart([]), alerts: weatherPart([]), ...overrides }
}

function forecast(date: string, overrides: Partial<DailyWeather> = {}): DailyWeather {
  return { date, conditionDay: "多云", conditionNight: "小雨", tempMin: 18, tempMax: 26,
    precipitationMm: 1.2, precipitationProbability: 0.4, uvIndexMax: 5, ...overrides }
}

const windAlert: WeatherAlert = {
  id: "alert-1", title: "三亚市气象台发布大风蓝色预警", severity: "minor", color: "blue",
  description: "有大风", instruction: "减少户外停留",
  effectiveAt: "2026-09-20T08:00:00+08:00", expiresAt: "2026-09-20T20:00:00+08:00",
}

describe("天气卡片", () => {
  it("预警列在逐日预报上方，显示标题、级别和起止时间", () => {
    const html = renderPlan({ ...plan, weather: snapshot({
      daily: weatherPart([forecast("2026-09-20")]), alerts: weatherPart([windAlert]),
    }) })
    expect(html).toContain("三亚市气象台发布大风蓝色预警")
    expect(html).toContain("蓝色预警 · 09/20 08:00 至 09/20 20:00")
    expect(html.indexOf('class="weather-alert"')).toBeLessThan(html.indexOf('class="weather-daily-list"'))
  })

  it("预警没有颜色时显示接口给出的级别，缺少时间时注明未提供", () => {
    const html = renderPlan({ ...plan, weather: snapshot({ alerts: weatherPart([
      { ...windAlert, color: null, severity: "severe", effectiveAt: null },
    ]) }) })
    expect(html).toContain("severe · 未提供 至 09/20 20:00")
  })

  it("逐日列表显示日期、天气、最低最高温和降水，不另加覆盖徽章", () => {
    const html = renderPlan({ ...plan, weather: snapshot({ daily: weatherPart([
      forecast("2026-09-20"), forecast("2026-09-21", { conditionNight: "多云", precipitationMm: 0, precipitationProbability: 0 }),
    ]) }) })
    expect(html.match(/class="weather-daily-row"/g)).toHaveLength(2)
    expect(html).toContain("09-20")
    expect(html).toContain("多云转小雨")
    expect(html).toContain("18 ~ 26℃")
    expect(html).toContain("降水 1.2mm · 40%")
    // 预报无降水的 0 要如实显示，不能当成未提供
    expect(html).toContain("</svg>0%</span>")
    expect(html).not.toContain("覆盖")
    expect(html).not.toContain("weather-alert")
  })

  it("选中日给出紫外线与降水提示，逐日切片横向显示紫外线和降水概率", () => {
    const html = renderPlan({ ...plan, weather: snapshot({ daily: weatherPart([
      forecast("2026-09-20", { uvIndexMax: 7, precipitationProbability: 0.7 }), forecast("2026-09-21", { uvIndexMax: 2 }),
    ]) }) })
    expect(html).toContain("紫外线强，注意防晒")
    expect(html).toContain("降水可能性大，出门备好雨具")
    expect(html).toContain("UV 7")
    expect(html).toContain("70%")
  })

  it("降水两项都缺失时显示未提供", () => {
    const html = renderPlan({ ...plan, weather: snapshot({ daily: weatherPart([
      forecast("2026-09-20", { precipitationMm: null, precipitationProbability: null }),
    ]) }) })
    expect(html).toContain("降水未提供")
  })

  it.each([
    ["daily", "逐日预报暂未获取", "气象预警暂未获取"],
    ["alerts", "气象预警暂未获取", "逐日预报暂未获取"],
  ] as const)("只有 %s 没取到时只提示该项暂未获取", (failed, shown, hidden) => {
    const html = renderPlan({ ...plan, weather: snapshot({ [failed]: weatherPart([], "UNAVAILABLE") }) })
    expect(html).toContain(shown)
    expect(html).not.toContain(hidden)
  })

  it("行程日期没有预报时说明尚未进入预报范围", () => {
    const html = renderPlan({ ...plan, weather: snapshot() })
    expect(html).toContain("行程日期尚未进入预报范围")
  })

  it("旧版天气快照按天气未获取处理", () => {
    const legacy = { schemaVersion: 2, daily: { status: "SUCCESS", data: [] }, alerts: { status: "SUCCESS", data: [] } }
    const html = renderPlan({ ...plan, weather: legacy as WeatherContext })
    expect(html).toContain("逐日预报暂未获取")
    expect(html).toContain("气象预警暂未获取")
    expect(html).not.toContain("气象数据由")
  })

  it("大字温度与逐日切片的温度四舍五入为整数", () => {
    const html = renderPlan({ ...plan, weather: snapshot({ daily: weatherPart([forecast("2026-09-20", { tempMin: 21.6, tempMax: 28.4 })]) }) })
    expect(html).toContain(">28°</span>")
    expect(html).toContain("/ 22°")
    expect(html).toContain("28°/22°")
    expect(html).not.toMatch(/\d\.\d°/)
  })

  it("卡片底部署名和风天气并链接官网，新标签页打开；天气都没取到时不署名", () => {
    const html = renderPlan({ ...plan, weather: snapshot({ daily: weatherPart([forecast("2026-09-20")]) }) })
    expect(html).toContain('href="https://www.qweather.com/" target="_blank" rel="noopener noreferrer"')
    expect(html).not.toContain("qweather 提供")
    expect(html.indexOf("气象数据由")).toBeGreaterThan(html.indexOf('class="weather-daily-list"'))
    const failed = renderPlan({ ...plan, weather: snapshot({ daily: weatherPart([], "UNAVAILABLE"), alerts: weatherPart([], "UNAVAILABLE") }) })
    expect(failed).not.toContain("气象数据由")
  })

  it("行程超出预报范围时写明其余天数；四天以内不显示翻页箭头，超过四天显示", () => {
    const days = (count: number) => Array.from({ length: count }, (_, index) => forecast(`2026-09-${String(20 + index).padStart(2, "0")}`))
    const partial = renderPlan({ ...plan, travelDays: 15, weather: snapshot({ daily: weatherPart(days(10)) }) })
    expect(partial).toContain("其余 5 天暂无预报")
    expect(partial).toContain('aria-label="查看后面的日期"')
    expect(partial).toContain('data-fade="end"')
    const short = renderPlan({ ...plan, travelDays: 4, weather: snapshot({ daily: weatherPart(days(4)) }) })
    expect(short).not.toContain("天暂无预报")
    expect(short).not.toContain("查看后面的日期")
  })
})

describe("天气解析", () => {
  it.each([
    ["晴", "SUN"],
    ["多云", "PARTLY_CLOUDY"],
    ["阴", "CLOUD"],
    ["雷电", "THUNDERSTORM"],
    ["小雨", "RAIN"],
    ["小雪", "SNOW"],
    ["大雾", "PARTLY_CLOUDY"],
    ["雷阵雨", "THUNDERSTORM"],
  ])("天气描述 %s 解析为 %s", (desc, icon) => {
    const day = forecast("2026-09-20", { conditionDay: desc, conditionNight: null, tempMin: 8, tempMax: 8 })
    expect(parseWeather(snapshot({ daily: weatherPart([day]) }), 3)).toMatchObject({ temp: "8℃", desc, icon })
  })

  it.each([
    [null, null], [2, "紫外线弱，无需特别防护"], [5, "紫外线中等，外出可做基础防晒"], [7, "紫外线强，注意防晒"],
    [10, "紫外线很强，避免正午长时间暴晒"], [11, "紫外线极强，尽量减少户外暴晒"],
  ] as const)("紫外线指数 %s 的提示", (uv, hint) => {
    expect(uvHint(uv)).toBe(hint)
  })

  it.each([
    [null, null, null], [0, 0, "预报降水可能性小"], [0.3, 0, "可能有降水，留意天气变化"], [null, 0.5, "可能有降水，留意天气变化"],
    [0.6, null, "降水可能性大，出门备好雨具"], [0.1, 12, "降水可能性大，出门备好雨具"],
  ] as const)("降水概率 %s、降水量 %s 的提示", (probability, mm, hint) => {
    expect(precipitationHint(forecast("2026-09-20", { precipitationProbability: probability, precipitationMm: mm }))).toBe(hint)
  })

  it.each([
    [21.6, 28.4, "22 ~ 28℃"], [-0.4, 6.5, "0 ~ 7℃"], [17.6, 18.4, "18℃"], [null, 25.5, "26℃"],
  ] as const)("温度 %s ~ %s 显示时四舍五入为整数，取整后相同只显示一个", (tempMin, tempMax, temp) => {
    const day = forecast("2026-09-20", { tempMin, tempMax })
    expect(parseWeather(snapshot({ daily: weatherPart([day]) }), 1).temp).toBe(temp)
  })

  it("缺少天气快照时安全回退", () => {
    expect(parseWeather(undefined, 3)).toEqual({ temp: "--", desc: "天气暂未获取", icon: "CLOUD" })
  })

  it("取首日天气，预报不足行程天数时注明只含前几天", () => {
    const weather = snapshot({ daily: weatherPart([forecast("2026-09-20", { tempMin: -5, tempMax: 6 })]) })
    expect(parseWeather(weather, 1)).toMatchObject({
      temp: "-5 ~ 6℃", desc: "多云转小雨", icon: "RAIN", date: "2026-09-20",
    })
    expect(parseWeather(weather, 1).coverageLabel).toBeUndefined()
    expect(parseWeather(weather, 3).coverageLabel).toBe("仅含前 1 天预报")
    expect(parseWeather(snapshot(), 3)).toEqual({ temp: "--", desc: "行程尚未进入预报期", icon: "CLOUD" })
  })
})

describe("来源展示", () => {
  it("同一原文的多个片段只显示一次，同名不同链接仍保留", () => {
    const html = renderPlan(plan)
    expect(html).toContain("官方运输规则 · 2 份")
    expect(html.match(/class="source"/g)).toHaveLength(2)
    expect(html).toContain('class="sources" open=""')
  })

  it("多个片段引用同一文件时只显示一个编号，保留各条款提示", () => {
    const html = renderToStaticMarkup(<CitationLinks sources={sources} citations={[
      { ...sources[0], article: "第一条" }, { ...sources[1], article: "第二条" }, sources[2], sources[0],
    ]} />)
    expect(html.match(/class="cite"/g)).toHaveLength(2)
    expect(html).toContain('href="#source-0"')
    expect(html).toContain('href="#source-1"')
    expect(html).toContain("第一条")
    expect(html).toContain("第二条")
  })

  it("角标按来源编号从小到大显示，与引用顺序无关", () => {
    const html = renderToStaticMarkup(<CitationLinks sources={sources} citations={[sources[2], sources[0]]} />)
    expect(html.indexOf('href="#source-0"')).toBeLessThan(html.indexOf('href="#source-1"'))
  })

  it("同一链接的不同文档版本不能合并", () => {
    const html = renderPlan({ ...plan, sources: [
      { ...source, documentVersion: "v1" }, { ...source, sourceId: "rule-v2", documentVersion: "v2" },
    ] })
    expect(html).toContain("官方运输规则 · 2 份")
    expect(html).toContain("v1")
    expect(html).toContain("v2")
  })

  it("合并后的第二个片段仍能展开并定位到同一来源", () => {
    const details = { open: false }
    const target = { closest: vi.fn(() => details), scrollIntoView: vi.fn(), focus: vi.fn() }
    const getElementById = vi.fn(() => target)
    vi.stubGlobal("document", { getElementById })
    const links = CitationLinks({ sources, citations: [sources[1]] })
    const preventDefault = vi.fn()
    links.props.children[0].props.onClick({ preventDefault })
    expect(getElementById).toHaveBeenCalledWith("source-0")
    expect(details.open).toBe(true)
    expect(target.focus).toHaveBeenCalledOnce()
    expect(preventDefault).toHaveBeenCalledOnce()
  })
})

it("全部跳过时不会宣称全部准备完成", () => {
  const html = renderPlan({ ...plan, items: [{
    id: "1", name: "雨伞", quantity: 1, audience: ["ALL"], section: "IN_LUGGAGE",
    state: "SKIPPED", origin: "AI", citations: [], sortOrder: 0,
  }] })
  expect(html).not.toContain("全部准备完成")
  expect(html).toContain("全部已处理")
  expect(html).toContain("已跳过 1 项")
  expect(html).not.toContain("推荐理由")
  expect(html).toContain("恢复待准备")
  expect(html).toContain('class="pill">已跳过</span>')
  expect(html).toContain("已跳过 (1)")
  expect(html).toContain('aria-valuenow="100"')
  // 环内写明“已处理”口径，与左侧“已装好”计数区分
  expect(html).toMatch(/100%<\/span><span[^>]*>已处理<\/span>/)
})

it("物品下方保留数量条件与复用理由，无来源时隐藏运输规则列表", () => {
  const html = renderPlan({ ...plan, sources: [], items: [{
    id: "1", name: "多口充电器", quantity: 1, audience: ["ADULT", "ELDERLY"], section: "IN_LUGGAGE",
    recommendationNote: "全组共享，按设备数量调整；接口和功率兼容时替代多个单口充电器",
    state: "TO_PACK", origin: "AI", citations: [], sortOrder: 0,
  }] })
  expect(html).toContain("全组共享，按设备数量调整")
  expect(html).toContain("推荐说明：")
  expect(html).toContain("接口和功率兼容时替代多个单口充电器")
  expect(html).not.toContain('class="sources"')
  // 人群按枚举展示为中文，不暴露枚举名
  expect(html).toContain("成人、老人")
  expect(html).not.toContain("ELDERLY")
})

it("物品引用能对上来源时显示可展开的官方依据，对不上时不显示", () => {
  const item = { id: "1", name: "充电宝", quantity: 1, audience: ["ALL"], section: "ESSENTIAL_CARRY" as const,
    state: "TO_PACK" as const, origin: "AI" as const, sortOrder: 0 }
  const cited = renderPlan({ ...plan, items: [{ ...item, citations: [{ ...source, section: "第三条" }] }] })
  expect(cited).toContain("官方依据 · 发布机构")
  expect(cited).toContain('aria-expanded="false"')
  const unmatched = renderPlan({ ...plan, items: [{ ...item, citations: [{ ...source, sourceId: "missing" }] }] })
  expect(unmatched).not.toContain("官方依据")
})

describe("航程横幅标签本地化与原型对齐", () => {
  it("活动标签与特殊需求正确映射为中文，不暴露英文枚举", () => {
    const html = renderPlan({
      ...plan,
      activityTags: ["BEACH", "HIKING", "SNOW", "PHOTOGRAPHY"],
      specialNeeds: ["PREGNANCY"],
    })
    expect(html).toContain("海滨游泳 · 徒步登山 · 冰雪运动 · 摄影航拍")
    expect(html).toContain("孕期")
    expect(html).not.toContain("🎯")
    expect(html).not.toContain("🌿")
    expect(html).not.toContain("BEACH")
    expect(html).not.toContain("HIKING")
    expect(html).not.toContain("PREGNANCY")
  })

  it("展示出行目的、婴儿人数、住宿与行李方式", () => {
    const html = renderPlan({
      ...plan, tripPurpose: "VISITING", infantCount: 1, accommodation: "CAMPSITE", baggageMode: "CARRY_ON_ONLY",
    })
    expect(html).toContain("探亲访友")
    expect(html).toContain("1 成人 · 1 婴儿")
    expect(html).toContain("露营")
    expect(html).toContain("中国国际航空 CA · 仅随身行李")
    expect(renderPlan(plan)).not.toContain("婴儿")
  })

  it("历史计划中的已下线标签与航司原样展示，不报错", () => {
    const html = renderPlan({ ...plan, airline: "OTHER", activityTags: ["LEISURE"], specialNeeds: ["INFANT"] })
    expect(html).toContain("OTHER")
    expect(html).toContain("LEISURE")
    expect(html).toContain("INFANT")
  })

  it("航司标签使用 SVG 图标，保留全称与二字代码", () => {
    const caHtml = renderPlan({ ...plan, transportation: "AIR", airline: "CA" })
    expect(caHtml).toContain("中国国际航空 CA")
    expect(caHtml).not.toContain("✈️")
    expect(caHtml).not.toContain("飞机 ·")

    const muHtml = renderPlan({ ...plan, transportation: "AIR", airline: "MU" })
    expect(muHtml).toContain("中国东方航空 MU")
    expect(muHtml).not.toContain("飞机 · 东航")
  })
})

describe("工作台右侧栏", () => {
  it("合规通告展示规则提醒并关联来源条款", () => {
    const html = renderPlan({
      ...plan,
      complianceNotices: [
        {
          title: "充电宝与锂电池携带及使用限制",
          text: "充电宝必须随身携带，严禁托运",
          citations: [{ sourceId: "rule-001", title: "携带规则", sourceUrl: "https://caac.gov.cn/rule", section: "第四条" }],
        },
      ],
    })

    expect(html).toContain("<h2>合规提醒</h2>")
    expect(html).not.toContain("站内核验")
    expect(html).toContain("充电宝与锂电池携带及使用限制")
    expect(html).not.toContain("🔋")
    expect(html).toContain("充电宝必须随身携带，严禁托运")
    expect(html).toContain('class="notice-item"')
    expect(html).toContain("查看依据")
    expect(html).toContain('aria-haspopup="dialog"')
    expect(html).toContain('class="evidence-dialog"')
    expect(html.split('class="sidebar-card notice-card"')[1].split("</aside>")[0]).not.toContain("<a ")
  })

  it("提醒标题取模型给出的 title，早期没有标题的提醒按序号显示", () => {
    const html = renderPlan({ ...plan, complianceNotices: [
      { title: "随身化妆品与液体限制", text: "随身携带化妆品每瓶不得超过 100 毫升", citations: [source] },
      { text: "请按承运方要求核对行李", citations: [] },
    ] })
    const card = html.split('class="sidebar-card notice-card"')[1].split("</section>")[0]
    expect(card).toContain("随身化妆品与液体限制")
    expect(card).toContain('aria-label="查看「随身化妆品与液体限制」的依据"')
    expect(card).toContain("合规提醒 2")
  })

  it("每条提醒原样展示，前端不按正文猜主题或合并", () => {
    const notices = [
      { title: "充电宝与锂电池携带及使用限制", text: "充电宝和备用锂电池只能随身携带，不得托运。", citations: [source] },
      { title: "充电宝 3C 标识与召回检查", text: "禁止携带没有3C标识或被召回的充电宝。", citations: [sources[1]] },
    ]
    const html = renderPlan({ ...plan, complianceNotices: notices })
    const card = html.split('class="sidebar-card notice-card"')[1].split("</section>")[0]
    expect(card.match(/class="notice-item"/g)).toHaveLength(2)
    for (const notice of notices) {
      expect(card).toContain(notice.title)
      expect(card).toContain(notice.text)
    }
  })

  it("核验弹窗为每个被引来源展示官方原文和原文链接，早期来源没有原文时只给链接", () => {
    const excerpt = "充电宝、锂电池禁止作为行李托运"
    const html = renderToStaticMarkup(<EvidenceSources
      sources={[{ ...source, excerpt }, { ...sources[2] }]}
      citations={[{ ...source, section: "第三条" }, sources[2]]}
    />)
    expect(html.match(/class="evidence-excerpt"/g)).toHaveLength(1)
    expect(html).toContain(excerpt)
    expect(html).toContain("第三条")
    expect(html.match(/class="evidence-link"/g)).toHaveLength(2)
    expect(html).toContain('href="https://example.com/rule" target="_blank" rel="noopener noreferrer"')
    expect(html).toContain('href="https://example.com/other"')
  })

  it("摘要未通过核对的提醒直接展开所引原文，不提供核验弹窗，也不计入可核验条数", () => {
    const excerpt = "充电宝、锂电池禁止作为行李托运"
    const html = renderPlan({ ...plan, sources: [{ ...source, excerpt }], complianceNotices: [
      { title: "充电宝不得托运", text: "充电宝和备用锂电池只能随身携带，不得托运。", citations: [source] },
      { title: "充电宝额定能量限制", text: "AI 摘要未通过官方原文核对，请直接查看下方所引原文。", citations: [source], verified: false },
    ] })
    const card = html.split('class="sidebar-card notice-card"')[1].split("</section>")[0]
    const [verified, degraded] = card.split('class="notice-item"').slice(1)
    expect(verified).toContain("查看依据")
    expect(verified).not.toContain("evidence-excerpt")
    expect(degraded).toContain("请看原文")
    expect(degraded).not.toContain("查看依据")
    expect(degraded).toContain(excerpt)
    expect(degraded).toContain('href="https://example.com/rule"')
    expect(html).toContain("条可对照原文核验")
    expect(html.replace(/<[^>]+>/g, "")).toContain("其中 1 条可对照原文核验，1 条请直接查看原文。")
  })

  it("合规提醒概览的提醒标签用交通方式色，未通过核对的提醒用琥珀色并加图标", () => {
    const html = renderPlan({ ...plan, transportation: "TRAIN", complianceNotices: [
      { title: "动车禁烟", text: "动车组列车全列禁烟。", citations: [source] },
      { title: "充电宝额定能量限制", text: "AI 摘要未通过官方原文核对，请直接查看下方所引原文。", citations: [source], verified: false },
    ] })
    const radar = html.split("合规提醒概览")[0].split("<section").at(-1)!
    expect(radar).toContain("mode-train")
    const chips = html.split("合规提醒概览")[1].split("</section>")[0]
    expect(chips).toMatch(/bg-mode\/15[^"]*">动车禁烟/)
    expect(chips).toMatch(/bg-amber\/15[^"]*"><svg[^]*?充电宝额定能量限制<span class="sr-only">（摘要未通过原文核对）<\/span>/)
  })

  it("没有引用时不宣称官方依据，铁路行程同样使用合规提醒标题", () => {
    const html = renderPlan({ ...plan, transportation: "TRAIN", complianceNotices: [{ text: "请核对随身行李", citations: [] }] })
    expect(html).toContain("<h2>合规提醒</h2>")
    expect(html).toContain("合规提醒概览</h2>")
    expect(html).not.toContain("官方依据")
    expect(html).not.toContain("查看依据")
  })
})
