import { renderToStaticMarkup } from "react-dom/server"
import { describe, expect, it, vi } from "vitest"
import { CitySearch, formatCityName } from "./city-search"
import type { GeoCityVO } from "@/lib/types"

const mockCities: GeoCityVO[] = [
  {
    code: "110000",
    locationId: "101010100",
    name: "北京",
    provinceName: "北京市",
    prefectureName: "北京市",
  },
  {
    code: "110108",
    locationId: "101010200",
    name: "海淀",
    provinceName: "北京市",
    prefectureName: "北京市",
  },
  {
    code: "310000",
    locationId: "101020100",
    name: "上海",
    provinceName: "上海市",
    prefectureName: "上海市",
  },
]

describe("CitySearch 组件", () => {
  it("默认渲染符合 Combobox 无障碍属性契约", () => {
    const html = renderToStaticMarkup(
      <CitySearch
        id="departure"
        label="出发城市"
        text="北京"
        cities={mockCities}
        disabled={false}
        onChange={vi.fn()}
      />
    )
    expect(html).toContain('role="combobox"')
    expect(html).toContain('aria-autocomplete="list"')
    expect(html).toContain('aria-expanded="false"')
    expect(html).toContain('placeholder="输入省、市或区县名称"')
    expect(html).toContain('aria-label="搜索出发城市"')
  })

  it("存在错误信息时渲染 aria-invalid 与错误文本", () => {
    const html = renderToStaticMarkup(
      <CitySearch
        id="destination"
        label="目的地"
        text=""
        cities={mockCities}
        disabled={false}
        error="请选择目的地"
        onChange={vi.fn()}
      />
    )
    expect(html).toContain('aria-invalid="true"')
    expect(html).toContain('aria-describedby="destination-error"')
    expect(html).toContain('id="destination-error"')
    expect(html).toContain("请选择目的地")
  })

  it("包含 city-search-box 相对定位容器用于约束下拉宽度", () => {
    const html = renderToStaticMarkup(
      <CitySearch
        id="departure"
        label="出发城市"
        text=""
        cities={mockCities}
        disabled={false}
        onChange={vi.fn()}
      />
    )
    expect(html).toContain('class="city-search-box"')
  })

  describe("formatCityName 城市展示精简规则", () => {
    it("直辖市本级去重，仅显示直辖市名称", () => {
      expect(formatCityName(mockCities[0])).toBe("北京市")
      expect(formatCityName(mockCities[2])).toBe("上海市")
    })

    it("直辖市区县显示省份与区县，不重复地级市层级", () => {
      expect(formatCityName(mockCities[1])).toBe("北京市 / 海淀")
    })

    it("地级市同名时省略三级重复，普通区县完整显示", () => {
      const guangzhou: GeoCityVO = {
        code: "440100",
        locationId: "101280101",
        name: "广州",
        provinceName: "广东省",
        prefectureName: "广州市",
      }
      const nanshan: GeoCityVO = {
        code: "440305",
        locationId: "101280604",
        name: "南山区",
        provinceName: "广东省",
        prefectureName: "深圳市",
      }
      expect(formatCityName(guangzhou)).toBe("广东省 / 广州市")
      expect(formatCityName(nanshan)).toBe("广东省 / 深圳市 / 南山区")
    })
  })
})
