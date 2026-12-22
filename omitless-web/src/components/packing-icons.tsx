import type { LucideIcon, LucideProps } from "lucide-react"
import {
  Baby,
  Backpack,
  Banknote,
  Bath,
  BatteryCharging,
  Bike,
  BookOpen,
  Camera,
  Car,
  Cloud,
  CloudLightning,
  CloudRain,
  CloudSun,
  Coffee,
  Cookie,
  CreditCard,
  Droplets,
  Flashlight,
  Footprints,
  Glasses,
  Headphones,
  IdCard,
  Key,
  Laptop,
  Luggage,
  Package,
  Pill,
  Plane,
  Plug,
  Scissors,
  Scroll,
  ShieldAlert,
  Shirt,
  Smartphone,
  Snowflake,
  Sun,
  Tent,
  Thermometer,
  Train,
  Umbrella,
  Utensils,
  Wallet,
  Watch,
  createLucideIcon,
} from "lucide-react"
import { isItemCategory, type ItemCategory, type Section, type Transportation, type WeatherIconKey } from "@/lib/types"

export const Pants = createLucideIcon("Pants", [
  ["path", { d: "M4 4h16v3l-2 13h-4l-2-10-2 10H6L4 7z", key: "pants-body" }],
  ["path", { d: "M4 8h16", key: "pants-belt" }],
  ["path", { d: "M12 8v3", key: "pants-fly" }],
])

const Hat = createLucideIcon("Hat", [
  ["path", { d: "M6 14 8 5h8l2 9", key: "hat-crown" }],
  ["ellipse", { cx: "12", cy: "15", rx: "10", ry: "4", key: "hat-brim" }],
  ["path", { d: "M7 10h10", key: "hat-band" }],
])

export const CATEGORY_ICONS: Record<ItemCategory, LucideIcon> = {
  ID_CARD: IdCard,
  WALLET: Wallet,
  PAYMENT_CARD: CreditCard,
  CASH: Banknote,
  SMARTPHONE: Smartphone,
  LAPTOP: Laptop,
  CHARGER: Plug,
  POWERBANK: BatteryCharging,
  CAMERA: Camera,
  HEADPHONES: Headphones,
  WATCH: Watch,
  OUTERWEAR: Shirt,
  TOP: Shirt,
  PANTS: Pants,
  FOOTWEAR: Footprints,
  HAT: Hat,
  GLASSES: Glasses,
  TOILETRIES: Bath,
  SKINCARE: Droplets,
  TISSUE_WIPES: Scroll,
  GROOMING: Scissors,
  MEDICINE: Pill,
  PROTECTION: ShieldAlert,
  HEALTH_CARE: Thermometer,
  WATER_BOTTLE: Coffee,
  SNACK_FOOD: Cookie,
  UTENSILS: Utensils,
  UMBRELLA: Umbrella,
  CAMPING: Tent,
  LIGHTING: Flashlight,
  BABY_CARE: Baby,
  STATIONERY: BookOpen,
  KEY: Key,
  BACKPACK: Backpack,
  LUGGAGE: Luggage,
  BICYCLE: Bike,
  OTHER: Package,
}

const sectionIcons: Record<Section, LucideIcon> = {
  ESSENTIAL_CARRY: Backpack,
  WEARABLE: Shirt,
  IN_LUGGAGE: Luggage,
}

const transportIcons: Record<Transportation, LucideIcon> = {
  AIR: Plane,
  TRAIN: Train,
  CAR: Car,
}

const weatherIcons: Record<WeatherIconKey, LucideIcon> = {
  CLOUD: Cloud,
  PARTLY_CLOUDY: CloudSun,
  THUNDERSTORM: CloudLightning,
  RAIN: CloudRain,
  SNOW: Snowflake,
  SUN: Sun,
}

type DisplayProps = LucideProps

// 词表外的类别（例如更新后的新类别）显示通用图标；先查词表，避免 constructor 等原型属性被当成图标
export function ItemIcon({ category, className, ...props }: DisplayProps & { category?: string }) {
  const Icon = isItemCategory(category) ? CATEGORY_ICONS[category] : Package
  return <Icon size={24} strokeWidth={1.8} className={`icon ${className ?? ""}`.trim()} aria-hidden="true" focusable="false" {...props} />
}

export function SectionIcon({ section, className, ...props }: DisplayProps & { section: Section }) {
  const Icon = sectionIcons[section]
  return <Icon size={24} strokeWidth={1.8} className={`icon ${className ?? ""}`.trim()} aria-hidden="true" focusable="false" {...props} />
}

export function TransportIcon({ transportation, className, ...props }: DisplayProps & { transportation: Transportation }) {
  const Icon = transportIcons[transportation]
  return <Icon size={20} strokeWidth={1.8} className={`icon ${className ?? ""}`.trim()} aria-hidden="true" focusable="false" {...props} />
}

export function WeatherIcon({ icon, className, ...props }: DisplayProps & { icon: WeatherIconKey }) {
  const Icon = weatherIcons[icon]
  return <Icon size={24} strokeWidth={1.8} className={`icon ${className ?? ""}`.trim()} aria-hidden="true" focusable="false" {...props} />
}
