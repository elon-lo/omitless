export interface Result<T> {
  errorCode: string
  errorMessage: string
  userTip: string
  data: T | null
}

export interface PageResult<T> {
  items: T[]
  total: number
  pageNo: number
  pageSize: number
}

export interface UserVO {
  id: string
  username: string
}

export interface CityInfoDTO {
  code: string
  name: string
  locationId: string
}

export interface GeoCityVO extends CityInfoDTO {
  provinceName: string
  prefectureName: string
}

export type Transportation = "AIR" | "TRAIN" | "CAR"
export type Airline = "CA" | "MU" | "CZ" | "HU" | "9C" | "3U" | "ZH" | "MF" | "SC"
export type TripPurpose = "TOURISM" | "BUSINESS" | "VISITING"
export type Accommodation = "HOTEL" | "RENTAL" | "RELATIVES" | "CAMPSITE"
export type BaggageMode = "CHECKED" | "CARRY_ON_ONLY"
export type Section = "ESSENTIAL_CARRY" | "WEARABLE" | "IN_LUGGAGE"
export type WeatherIconKey = "CLOUD" | "PARTLY_CLOUDY" | "THUNDERSTORM" | "RAIN" | "SNOW" | "SUN"
export type WeatherPartStatus = "SUCCESS" | "UNAVAILABLE"

export interface WeatherPart<T> {
  status: WeatherPartStatus
  data: T[]
}

export interface DailyWeather {
  date: string
  conditionDay: string | null
  conditionNight: string | null
  tempMin: number | null
  tempMax: number | null
  precipitationMm: number | null
  // 取值 0 到 1
  precipitationProbability: number | null
  uvIndexMax: number | null
}

export interface WeatherAlert {
  id: string
  title: string
  severity: string | null
  color: string | null
  description: string | null
  instruction: string | null
  effectiveAt: string | null
  expiresAt: string | null
}

export interface WeatherContext {
  schemaVersion: number
  provider?: string
  daily: WeatherPart<DailyWeather>
  alerts: WeatherPart<WeatherAlert>
}
// 物品类别与适用人群的取值与仓库根目录 contracts/vocabulary.json 一致
export const ITEM_CATEGORIES = [
  "ID_CARD",
  "WALLET",
  "PAYMENT_CARD",
  "CASH",
  "SMARTPHONE",
  "LAPTOP",
  "CHARGER",
  "POWERBANK",
  "CAMERA",
  "HEADPHONES",
  "WATCH",
  "OUTERWEAR",
  "TOP",
  "PANTS",
  "FOOTWEAR",
  "HAT",
  "GLASSES",
  "TOILETRIES",
  "SKINCARE",
  "TISSUE_WIPES",
  "GROOMING",
  "MEDICINE",
  "PROTECTION",
  "HEALTH_CARE",
  "WATER_BOTTLE",
  "SNACK_FOOD",
  "UTENSILS",
  "UMBRELLA",
  "CAMPING",
  "LIGHTING",
  "BABY_CARE",
  "STATIONERY",
  "KEY",
  "BACKPACK",
  "LUGGAGE",
  "BICYCLE",
  "OTHER",
] as const
export type ItemCategory = typeof ITEM_CATEGORIES[number]
export const ITEM_CATEGORY_LABELS: Record<ItemCategory, string> = {
  ID_CARD: "证件",
  WALLET: "钱包",
  PAYMENT_CARD: "银行卡",
  CASH: "现金",
  SMARTPHONE: "手机",
  LAPTOP: "电脑平板",
  CHARGER: "充电配件",
  POWERBANK: "充电宝电池",
  CAMERA: "相机",
  HEADPHONES: "耳机",
  WATCH: "手表",
  OUTERWEAR: "外套",
  TOP: "上衣",
  PANTS: "裤装",
  FOOTWEAR: "鞋袜",
  HAT: "帽子",
  GLASSES: "眼镜",
  TOILETRIES: "洗漱用品",
  SKINCARE: "护肤品",
  TISSUE_WIPES: "纸巾湿巾",
  GROOMING: "理容工具",
  MEDICINE: "药品急救",
  PROTECTION: "防护消毒",
  HEALTH_CARE: "健康器械",
  WATER_BOTTLE: "水杯水壶",
  SNACK_FOOD: "食品",
  UTENSILS: "餐具",
  UMBRELLA: "雨伞",
  CAMPING: "露营用品",
  LIGHTING: "照明",
  BABY_CARE: "母婴用品",
  STATIONERY: "书籍文具",
  KEY: "钥匙门卡",
  BACKPACK: "背包收纳",
  LUGGAGE: "行李箱",
  BICYCLE: "自行车",
  OTHER: "其他",
}
export function isItemCategory(value: string | undefined): value is ItemCategory {
  return ITEM_CATEGORIES.includes(value as ItemCategory)
}

export const ITEM_AUDIENCES = ["ALL", "ADULT", "CHILD", "INFANT", "ELDERLY"] as const
export type ItemAudience = typeof ITEM_AUDIENCES[number]
export const AUDIENCE_LABELS: Record<ItemAudience, string> = {
  ALL: "全员",
  ADULT: "成人",
  CHILD: "儿童",
  INFANT: "婴儿",
  ELDERLY: "老人",
}
// 适用人群的展示文字，查不到的取值显示原文
export function audienceLabel(audience: string[]): string {
  return audience.map(value => ITEM_AUDIENCES.includes(value as ItemAudience) ? AUDIENCE_LABELS[value as ItemAudience] : value).join("、")
}

export interface AddPackingItemDTO {
  name: string
  section: Section
  category?: ItemCategory
  quantity: number
  recommendationNote?: string
  audience: ItemAudience[]
}

export type PatchPackingItemDTO = Partial<AddPackingItemDTO> & { state?: PackingItemState }

export interface PackingItemEditDTO {
  itemId: string
  edit: PatchPackingItemDTO
}

// 批量应用的新增与修改合计 1 至 20 条，全部成功或全部回滚
export interface ApplyChangesDTO {
  adds: AddPackingItemDTO[]
  edits: PackingItemEditDTO[]
}

export interface AssistantMessageDTO {
  message: string
  requestId: string
  conversationId: string
}

// 助手只提议不写库；add 与 edit 不含推荐说明，edit 只含与当前值不同的字段
export interface AssistantProposalVO {
  type: "ADD" | "EDIT"
  itemId?: string
  currentName?: string
  add?: AddPackingItemDTO
  edit?: PatchPackingItemDTO
  reason: string
}

export interface AssistantReplyVO {
  reply: string
  proposals: AssistantProposalVO[]
}
export type PackingItemState = "TO_PACK" | "PACKED" | "SKIPPED"
export type PackingItemOrigin = "AI" | "USER" | "USER_EDITED"
export type GenerationStage = "STARTED" | "WEATHER" | "KNOWLEDGE" | "GENERATING" | "SAVING"

export const TRANSPORTATION_LABELS: Record<Transportation, string> = { AIR: "飞机", TRAIN: "火车", CAR: "自驾" }
export const AIRLINE_LABELS: Record<Airline, string> = {
  CA: "中国国际航空 CA",
  MU: "中国东方航空 MU",
  CZ: "中国南方航空 CZ",
  HU: "海南航空 HU",
  "9C": "春秋航空 9C",
  "3U": "四川航空 3U",
  ZH: "深圳航空 ZH",
  MF: "厦门航空 MF",
  SC: "山东航空 SC",
}
// 历史计划可能保存已下线的航司代码，查不到时显示原文
export function airlineLabel(code: string): string {
  return AIRLINE_LABELS[code as Airline] ?? code
}
export const SECTION_LABELS: Record<Section, string> = {
  ESSENTIAL_CARRY: "随身必备",
  WEARABLE: "身上穿戴",
  IN_LUGGAGE: "行李中",
}
export const TRIP_PURPOSE_LABELS: Record<TripPurpose, string> = {
  TOURISM: "旅游度假",
  BUSINESS: "商务出差",
  VISITING: "探亲访友",
}
export const ACTIVITY_LABELS: Record<string, string> = {
  BEACH: "海滨游泳",
  HIKING: "徒步登山",
  SNOW: "冰雪运动",
  PHOTOGRAPHY: "摄影航拍",
}
export const SPECIAL_NEED_LABELS: Record<string, string> = {
  PREGNANCY: "孕期",
  CHRONIC_MEDICATION: "长期用药",
  LIMITED_MOBILITY: "行动不便",
  MENSTRUAL_CARE: "经期",
}
export const ACCOMMODATION_LABELS: Record<Accommodation, string> = {
  HOTEL: "酒店",
  RENTAL: "民宿·公寓",
  RELATIVES: "亲友家",
  CAMPSITE: "露营",
}
export const BAGGAGE_MODE_LABELS: Record<BaggageMode, string> = {
  CHECKED: "有托运行李",
  CARRY_ON_ONLY: "仅随身行李",
}

export interface GeneratePlanDTO {
  departureCity: CityInfoDTO
  destinationCity: CityInfoDTO
  tripPurpose: TripPurpose
  adultCount: number
  childCount: number
  infantCount: number
  elderlyCount: number
  startDate: string
  travelDays: number
  transportation: Transportation
  airline?: Airline
  baggageMode?: BaggageMode
  accommodation?: Accommodation
  activityTags: string[]
  specialNeeds: string[]
  note?: string
}

export interface Citation {
  sourceId: string
  title: string
  sourceUrl: string
  section?: string
  article?: string
  page?: string
}

export interface PackingItemVO {
  id: string
  section: Section
  name: string
  category?: string
  quantity: number
  recommendationNote?: string | null
  audience: string[]
  state: PackingItemState
  origin: PackingItemOrigin
  citations: Citation[]
  sortOrder: number
}

export interface PackingPlanVO {
  id: string
  // 和风城市标识；回填不到城市的旧计划没有这两个字段
  departureLocationId?: string
  departureCityName: string
  destinationLocationId?: string
  destinationCityName: string
  tripPurpose: TripPurpose
  adultCount: number
  childCount: number
  infantCount: number
  elderlyCount: number
  accommodation?: Accommodation | null
  activityTags: string[]
  specialNeeds: string[]
  note?: string
  startDate: string
  travelDays: number
  transportation: Transportation
  airline?: string | null
  baggageMode?: BaggageMode | null
  weather?: WeatherContext
  // title 由模型按检查主题给出，早期计划的提醒没有标题
  // verified 为 false 时模型写的摘要未通过原文数字核对，text 已换成查看原文的固定文案；早期计划没有该字段，视为通过
  complianceNotices: Array<{ title?: string; text: string; citations: Citation[]; verified?: boolean | null }>
  packingTips: string[]
  // excerpt 是片段的官方原文，早期计划的来源没有
  sources: Array<{ sourceId: string; title: string; authority: string; sourceUrl: string; documentVersion?: string | null; excerpt?: string | null }>
  degradationCodes: string[]
  generationMeta: Record<string, unknown>
  createdAt: string
  updatedAt: string
  items: PackingItemVO[]
}

export interface PackingPlanSummaryVO {
  id: string
  departureCityName: string
  totalCount: number
  packedCount: number
  skippedCount: number
  destinationCityName: string
  startDate: string
  travelDays: number
  transportation: Transportation
  airline?: string | null
  createdAt: string
}

export interface SseProgress {
  requestId: string
  stage: GenerationStage
  message: string
}

export interface SseResult {
  requestId: string
  plan: PackingPlanVO
}

export interface SseError {
  requestId: string
  code: string
  message: string
  retryable: boolean
}
