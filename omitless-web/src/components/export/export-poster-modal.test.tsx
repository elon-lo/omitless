import { renderToStaticMarkup } from "react-dom/server"
import { describe, expect, it } from "vitest"
import { SocialPoster, formatTripNumber } from "./social-poster"
import { ChecklistLongImage } from "./checklist-long-image"
import { ExportPosterModal } from "./export-poster-modal"
import type { PackingPlanVO } from "@/lib/types"

const mockPlan: PackingPlanVO = {
  id: "plan-test-12345678",
  departureLocationId: "101010100",
  departureCityName: "北京",
  destinationLocationId: "101310201",
  destinationCityName: "三亚",
  tripPurpose: "TOURISM",
  adultCount: 2,
  childCount: 1,
  infantCount: 0,
  elderlyCount: 0,
  activityTags: ["BEACH"],
  specialNeeds: [],
  startDate: "2026-09-24",
  travelDays: 5,
  transportation: "AIR",
  airline: "CA",
  complianceNotices: [
    {
      text: "充电宝必须随身携带，额定能量严禁超过160Wh",
      citations: [],
    },
  ],
  packingTips: ["海边紫外线极强，务必携带防晒霜和墨镜。"],
  sources: [
    {
      sourceId: "caac-001",
      title: "民航旅客携带锂电池规定",
      authority: "中国民航局",
      sourceUrl: "https://example.com/caac",
    },
  ],
  degradationCodes: [],
  generationMeta: {},
  createdAt: "2026-09-22",
  updatedAt: "2026-09-22",
  items: [
    {
      id: "item-1",
      name: "充电宝 (20000mAh)",
      quantity: 1,
      audience: ["ALL"],
      category: "POWERBANK",
      section: "ESSENTIAL_CARRY",
      state: "PACKED",
      origin: "AI",
      citations: [],
      sortOrder: 1,
      recommendationNote: "民航规定必须随身携带，标识须清晰",
    },
    {
      id: "item-2",
      name: "儿童防晒霜",
      quantity: 1,
      audience: ["CHILD"],
      section: "ESSENTIAL_CARRY",
      state: "TO_PACK",
      origin: "AI",
      citations: [],
      sortOrder: 2,
      recommendationNote: "温和配方",
    },
    {
      id: "item-3",
      name: "备用长裤",
      quantity: 1,
      audience: ["ADULT"],
      section: "IN_LUGGAGE",
      state: "SKIPPED",
      origin: "AI",
      citations: [],
      sortOrder: 3,
      recommendationNote: "三亚气候较热，可不带",
    },
  ],
}

describe("SocialPoster 社交海报组件", () => {
  it("两种导出均按类别配图标，并按枚举展示人群", () => {
    const plan = { ...mockPlan, items: [{ ...mockPlan.items[0], name: "折叠伞", category: "UMBRELLA", audience: ["ADULT", "CHILD"] }] }
    for (const Component of [SocialPoster, ChecklistLongImage]) {
      const html = renderToStaticMarkup(<Component plan={plan} />)
      expect(html).toContain("lucide-umbrella")
      expect(html).toContain("成人、儿童")
      expect(html).not.toContain("CHILD")
      const unknown = { ...plan, items: [{ ...plan.items[0], category: undefined }] }
      expect(renderToStaticMarkup(<Component plan={unknown} />)).toContain("lucide-package")
    }
  })
  it("正确渲染航线、日期、完成率，且不宣称经过官方核验", () => {
    const html = renderToStaticMarkup(<SocialPoster plan={mockPlan} theme="paper" />)

    // 航线路线
    expect(html).toContain("北京")
    expect(html).toContain("三亚")
    expect(html).toContain("<span>5 天</span>")
    expect(html).toContain("2 成人 · 1 儿童")

    // AI 生成的清单不得冒称官方核验
    expect(html).not.toContain("核验")
    expect(html).not.toContain("Compliance")

    // 装备展示
    expect(html).toContain("充电宝 (20000mAh)")
    expect(html).toContain("儿童防晒霜")

    // 隐藏已跳过物品时，不渲染备用长裤
    expect(html).not.toContain("备用长裤")

    // 装箱百分比必须为整数，杜绝长浮点数 (2/3 = 66.6666...% -> 67%)
    expect(html).toContain("67%")
    expect(html).not.toMatch(/\d+\.\d+%/)

    // 清单编号与参考声明，拒绝 HASH 技术黑话，也不用易与民航行程单混淆的“行程单号”
    expect(html).toContain("清单编号：OL-2609-5678 · 以官方最新规定为准")
    expect(html).not.toContain("行程单")
    expect(html).not.toContain("HASH:")
    expect(html).not.toContain("0 遗漏合规计划")
    // 雪花 ID 只露出后 4 位，短 id 补零
    expect(formatTripNumber("1849203746518302721", "2026-09-24")).toBe("OL-2609-2721")
    expect(formatTripNumber("42", "2026-09-24")).toBe("OL-2609-0042")
  })

  it("显示已跳过的物品时标为已跳过，只署实际引用的机构，自驾不写运输规则来源", () => {
    const onlySkipped = { ...mockPlan, items: [mockPlan.items[2]] }
    const html = renderToStaticMarkup(<SocialPoster plan={onlySkipped} hideSkipped={false} />)
    expect(html).toContain("备用长裤")
    expect(html).toContain("已跳过")
    expect(html).not.toContain("待打包")
    expect(html).toContain("依据：中国民航局")

    const car = { ...mockPlan, transportation: "CAR" as const, airline: undefined }
    expect(renderToStaticMarkup(<SocialPoster plan={car} />)).not.toContain("依据：")
  })

  it("两种导出的同行人与交通文案和计划页一致，人数为 0 的人群不显示", () => {
    // 至少 1 位成人或老人即可，没有成人的计划不能印出“0 成人”
    const elderlyOnly = { ...mockPlan, adultCount: 0, childCount: 0, elderlyCount: 2, transportation: "TRAIN" as const, airline: undefined }
    const noAirline = { ...mockPlan, airline: undefined }
    for (const Component of [SocialPoster, ChecklistLongImage]) {
      const html = renderToStaticMarkup(<Component plan={elderlyOnly} />)
      expect(html).toContain("2 老人")
      expect(html).not.toMatch(/0\s*成人/)
      expect(html).toContain("铁路出行")
      expect(renderToStaticMarkup(<Component plan={noAirline} />)).toContain("民航出行")
    }
  })

  it("天气未获取时不署名数据来源", () => {
    const html = renderToStaticMarkup(<SocialPoster plan={mockPlan} />)
    expect(html).toContain("出发前请自行查看天气")
    expect(html).not.toContain("和风天气")
  })

  it("支持 clean 纯白与 slate 深色质感配色主题", () => {
    const cleanHtml = renderToStaticMarkup(<SocialPoster plan={mockPlan} theme="clean" />)
    expect(cleanHtml).toContain("bg-[#FFFFFF]")

    const slateHtml = renderToStaticMarkup(<SocialPoster plan={mockPlan} theme="slate" />)
    expect(slateHtml).toContain("bg-[#121E19]")
  })

  it("导出天气时保留代表日期与覆盖提示", () => {
    const structuredPlan = {
      ...mockPlan,
      weather: {
        schemaVersion: 3,
        provider: "qweather",
        daily: {
          status: "SUCCESS" as const,
          data: [{ date: "2026-09-24", conditionDay: "多云", conditionNight: null, tempMin: 19, tempMax: 24, precipitationMm: null, precipitationProbability: null, uvIndexMax: null }],
        },
        alerts: { status: "SUCCESS" as const, data: [] },
      },
    }
    const poster = renderToStaticMarkup(<SocialPoster plan={structuredPlan} />)
    const longImage = renderToStaticMarkup(<ChecklistLongImage plan={structuredPlan} />)
    expect(poster).toContain("2026-09-24")
    expect(poster).toContain("19 ~ 24℃")
    expect(poster).not.toContain("2026-09-24 19 ~ 24℃")
    expect(poster).toContain("仅含前 1 天预报")
    expect(longImage).toContain("2026-09-24")
    expect(longImage).toContain("仅含前 1 天预报")
    expect(poster).not.toContain("实时天气")
    expect(poster).toContain("数据来源 · 和风天气")
    expect(poster).not.toContain("qweather")
  })
})

describe("ChecklistLongImage 完整防漏长图组件", () => {
  it("完整渲染所有有效分区、物品详细说明与合规通告", () => {
    const html = renderToStaticMarkup(<ChecklistLongImage plan={mockPlan} theme="paper" hideSkipped={false} />)

    // 分区与标题
    expect(html).toContain("随身必备")
    expect(html).toContain("行李中")

    // 顶部清单编号与离线提示
    expect(html).toContain("清单编号：OL-2609-5678 · 离线也能查看")

    // 物品及建议说明
    expect(html).toContain("充电宝 (20000mAh)")
    expect(html).toContain("民航规定必须随身携带，标识须清晰")
    expect(html).toContain("儿童防晒霜")
    expect(html).toContain("备用长裤")

    // 合规通告与避坑提示
    expect(html).toContain("充电宝必须随身携带，额定能量严禁超过160Wh")
    expect(html).toContain("海边紫外线极强，务必携带防晒霜和墨镜。")

    // 底部标识与进度：百分比含已跳过，按“已处理”口径，分项计数与之自洽
    expect(html).toContain("已处理 67%（共 3 项）")
    expect(html).toContain("已装好 1 项 · 待准备 1 项 · 已跳过 1 项")
    expect(html).not.toMatch(/\d+\.\d+%/)
    expect(html).toContain("Omitless")
    expect(html).not.toContain("安检验讫凭证")
    expect(html).toContain("由 AI 依据公开出行规定生成，仅供参考")
    expect(html).toContain("以官方最新规定为准 · 轻松启程")
    expect(html).not.toContain("核验")
    expect(html).not.toContain("避坑笔记")
  })

  it("勾选隐藏已跳过物品时过滤 SKIPPED 项", () => {
    const html = renderToStaticMarkup(<ChecklistLongImage plan={mockPlan} theme="paper" hideSkipped={true} />)
    expect(html).toContain("充电宝 (20000mAh)")
    expect(html).not.toContain("备用长裤")
  })
})

describe("ExportPosterModal 导出弹窗", () => {
  it("未打开时不渲染任何内容", () => {
    const html = renderToStaticMarkup(
      <ExportPosterModal isOpen={false} onClose={() => {}} plan={mockPlan} />
    )
    expect(html).toBe("")
  })

  it("打开时渲染弹窗骨架、模态切换与操作按钮", () => {
    const html = renderToStaticMarkup(
      <ExportPosterModal isOpen={true} onClose={() => {}} plan={mockPlan} />
    )
    expect(html).toContain("导出分享海报与清单长图")
    expect(html).toContain("分享海报")
    expect(html).not.toContain("3:4")
    expect(html).toContain("清单长图")
    expect(html).toContain("雅致米白")
    expect(html).toContain("纯白极简")
    expect(html).toContain("深邃质感")
    expect(html).toContain("保存图片")
    expect(html).toContain("复制到剪贴板")
  })

  it("用原生 dialog 承载，导出结果显示在弹窗内的状态区", () => {
    const html = renderToStaticMarkup(
      <ExportPosterModal isOpen={true} onClose={() => {}} plan={mockPlan} />
    )
    // 模态的焦点、Esc 与背景 inert 交给浏览器的 showModal，不再手写 role="dialog" 遮罩
    expect(html).toMatch(/^<dialog[^>]*aria-labelledby="export-modal-title"/)
    expect(html).not.toContain('role="dialog"')
    // toast 会被 top layer 的遮罩挡住，导出提示改在常驻的状态区里，平时显示保存建议
    expect(html).toMatch(/role="status"[^]*建议保存到手机/)
  })
})
