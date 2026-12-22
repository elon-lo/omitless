import { renderToStaticMarkup } from "react-dom/server"
import { describe, expect, it } from "vitest"
import { CATEGORY_ICONS, ItemIcon, SectionIcon, TransportIcon, WeatherIcon } from "./packing-icons"
import { ITEM_CATEGORIES, type ItemCategory, type WeatherIconKey } from "@/lib/types"

describe("物品按类别配图标（Lucide 线性）", () => {
  it.each<[ItemCategory, string]>([
    ["ID_CARD", "lucide-id-card"],
    ["WALLET", "lucide-wallet"],
    ["SMARTPHONE", "lucide-smartphone"],
    ["CHARGER", "lucide-plug"],
    ["POWERBANK", "lucide-battery-charging"],
    ["TOP", "lucide-shirt"],
    ["PANTS", "lucide-pants"],
    ["FOOTWEAR", "lucide-footprints"],
    ["HAT", "lucide-hat"],
    ["GLASSES", "lucide-glasses"],
    ["SKINCARE", "lucide-droplets"],
    ["MEDICINE", "lucide-pill"],
    ["BABY_CARE", "lucide-baby"],
    ["UMBRELLA", "lucide-umbrella"],
    ["OTHER", "lucide-package"],
  ])("类别 %s 渲染 %s", (category, className) => {
    expect(renderToStaticMarkup(<ItemIcon category={category} />)).toContain(className)
  })

  it("同一大类下的细分物品图标互不相同", () => {
    for (const group of [["TOP", "PANTS", "FOOTWEAR", "HAT", "GLASSES"], ["SMARTPHONE", "CHARGER", "POWERBANK", "HEADPHONES"], ["ID_CARD", "WALLET", "PAYMENT_CARD", "CASH"]] as ItemCategory[][]) {
      expect(new Set(group.map(category => CATEGORY_ICONS[category])).size).toBe(group.length)
    }
  })

  it("每个类别都有图标", () => {
    expect(Object.keys(CATEGORY_ICONS).sort()).toEqual([...ITEM_CATEGORIES].sort())
  })

  it.each([undefined, "", "DOCUMENT", "GENERAL_ITEM", "constructor", "__proto__"])("缺失或词表外的类别 %s 显示通用图标", category => {
    expect(renderToStaticMarkup(<ItemIcon category={category} />)).toContain("lucide-package")
  })

  it("类别不会作为属性泄漏到 SVG", () => {
    expect(renderToStaticMarkup(<ItemIcon category="UMBRELLA" />)).not.toContain('category="UMBRELLA"')
  })

  it("输出本地 Lucide 线性 SVG，1.8 细线描边规范，装饰图标不重复播报", () => {
    for (const element of [<ItemIcon category="UMBRELLA" />, <ItemIcon />, <SectionIcon section="IN_LUGGAGE" />, <TransportIcon transportation="AIR" />, <WeatherIcon icon="PARTLY_CLOUDY" />]) {
      const html = renderToStaticMarkup(element)
      expect(html).toContain('stroke="currentColor"')
      expect(html).toContain('stroke-width="1.8"')
      expect(html).toContain('aria-hidden="true"')
      expect(html).not.toContain("<image")
      expect(html).not.toContain("<use")
    }
  })

  it.each<[WeatherIconKey, string]>([
    ["CLOUD", "lucide-cloud"],
    ["PARTLY_CLOUDY", "lucide-cloud-sun"],
    ["THUNDERSTORM", "lucide-cloud-lightning"],
    ["RAIN", "lucide-cloud-rain"],
    ["SNOW", "lucide-snowflake"],
    ["SUN", "lucide-sun"],
  ])("天气语义键 %s 映射到对应 SVG", (icon, className) => {
    expect(renderToStaticMarkup(<WeatherIcon icon={icon} />)).toContain(className)
  })
})
