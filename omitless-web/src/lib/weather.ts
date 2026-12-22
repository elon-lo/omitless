import type { DailyWeather, WeatherAlert, WeatherContext, WeatherIconKey } from "@/lib/types"

export interface ParsedWeather {
  temp: string
  desc: string
  icon: WeatherIconKey
  date?: string
  coverageLabel?: string
}

// 只解析 v3 快照（逐日预报与预警），其他结构一律按天气未获取处理
export function weatherSnapshot(weather?: WeatherContext | null): WeatherContext | undefined {
  return weather?.schemaVersion === 3 ? weather : undefined
}

export function parseWeather(weather: WeatherContext | null | undefined, travelDays: number): ParsedWeather {
  const daily = weatherSnapshot(weather)?.daily
  if (daily?.status !== "SUCCESS") return { temp: "--", desc: "天气暂未获取", icon: "CLOUD" }
  const first = daily.data[0]
  if (!first) return { temp: "--", desc: "行程尚未进入预报期", icon: "CLOUD" }
  const condition = dailyCondition(first)
  return {
    temp: formatTemperature(first),
    desc: condition,
    icon: weatherIconForText(condition),
    date: first.date,
    // 导出图只展示首日，预报不足行程天数时注明只含前几天，取齐时不提示
    coverageLabel: daily.data.length < travelDays ? `仅含前 ${daily.data.length} 天预报` : undefined,
  }
}

export function dailyCondition(day: DailyWeather): string {
  const { conditionDay, conditionNight } = day
  if (conditionDay && conditionNight && conditionDay !== conditionNight) return `${conditionDay}转${conditionNight}`
  return conditionDay ?? conditionNight ?? "天气描述未提供"
}

// 和风天气返回的温度带小数，只在显示时四舍五入为整数，存储保持原值；缺失显示 --
export function displayTemperature(value: number | null): string {
  return value === null ? "--" : String(Math.round(value))
}

export function formatTemperature(day: DailyWeather): string {
  const min = day.tempMin === null ? null : displayTemperature(day.tempMin)
  const max = day.tempMax === null ? null : displayTemperature(day.tempMax)
  if (min !== null && max !== null) {
    if (min === max) return `${min}℃`
    return `${min} ~ ${max}℃`
  }
  if (min !== null) return `${min}℃`
  if (max !== null) return `${max}℃`
  return "--"
}

// 降水量为 0 也要显示，表示预报无降水；两项都缺失才是未提供
export function formatPrecipitation(day: DailyWeather): string {
  const parts = [
    day.precipitationMm !== null ? `${day.precipitationMm}mm` : null,
    day.precipitationProbability !== null ? `${Math.round(day.precipitationProbability * 100)}%` : null,
  ].filter(Boolean)
  return parts.length ? `降水 ${parts.join(" · ")}` : "降水未提供"
}

// 紫外线按世界卫生组织的指数分级给出提示，缺失时不提示
export function uvHint(uv: number | null): string | null {
  if (uv === null) return null
  if (uv <= 2) return "紫外线弱，无需特别防护"
  if (uv <= 5) return "紫外线中等，外出可做基础防晒"
  if (uv <= 7) return "紫外线强，注意防晒"
  if (uv <= 10) return "紫外线很强，避免正午长时间暴晒"
  return "紫外线极强，尽量减少户外暴晒"
}

// 按降水概率与降水量给出提示；两项都缺失时不提示，预报无降水时如实说明
export function precipitationHint(day: DailyWeather): string | null {
  const { precipitationMm: mm, precipitationProbability: probability } = day
  if (mm === null && probability === null) return null
  if ((probability ?? 0) >= 0.6 || (mm ?? 0) >= 10) return "降水可能性大，出门备好雨具"
  if ((probability ?? 0) >= 0.3 || (mm ?? 0) > 0) return "可能有降水，留意天气变化"
  return "预报降水可能性小"
}

export function weatherIconForText(text: string): WeatherIconKey {
  if (text.includes("雷")) return "THUNDERSTORM"
  if (text.includes("雨")) return "RAIN"
  if (text.includes("雪")) return "SNOW"
  if (text.includes("阴")) return "CLOUD"
  if (text.includes("多云")) return "PARTLY_CLOUDY"
  if (text.includes("晴")) return "SUN"
  return "PARTLY_CLOUDY"
}

const ALERT_COLORS: Record<string, string> = { blue: "蓝色", yellow: "黄色", orange: "橙色", red: "红色", white: "白色" }

export function alertLevel(alert: WeatherAlert): string {
  if (alert.color && ALERT_COLORS[alert.color]) return `${ALERT_COLORS[alert.color]}预警`
  return alert.severity ?? "级别未提供"
}

export function formatAlertTime(value: string | null): string {
  if (!value || Number.isNaN(Date.parse(value))) return "未提供"
  return new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai", month: "2-digit", day: "2-digit", hour: "2-digit", minute: "2-digit", hour12: false,
  }).format(new Date(value))
}
