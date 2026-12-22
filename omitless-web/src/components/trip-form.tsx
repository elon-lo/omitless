import { ArrowLeftRight, Car, Compass, LoaderCircle, NotebookPen, Plane, Route, Sparkles, Train, Users } from "lucide-react"
import { useRef, useState } from "react"
import type { UseQueryResult } from "@tanstack/react-query"
import { CitySearch, formatCityName } from "@/components/city-search"
import {
  ACCOMMODATION_LABELS, ACTIVITY_LABELS, AIRLINE_LABELS, BAGGAGE_MODE_LABELS, SPECIAL_NEED_LABELS, TRANSPORTATION_LABELS, TRIP_PURPOSE_LABELS,
  type Accommodation, type Airline, type BaggageMode, type GeneratePlanDTO, type GeoCityVO, type Transportation, type TripPurpose,
} from "@/lib/types"

const ACTIVITIES = Object.entries(ACTIVITY_LABELS)
const NEEDS = Object.entries(SPECIAL_NEED_LABELS)
export const TRANSPORT_ICONS = { AIR: Plane, TRAIN: Train, CAR: Car }
export const TRAVELERS =[["adult", "成人"], ["child", "儿童"], ["infant", "婴儿"], ["elderly", "老人"]] as const
// 交通方式卡片的说明：只写会核对哪类规则，不写具体限额
const TRANSPORT_HINTS: Record<Transportation, string> = { AIR: "核对民航安检规定", TRAIN: "核对铁路携带规定", CAR: "不涉及航空与铁路规则" }

export type TripFormState = {
  departureText: string; destinationText: string
  departure: string; destination: string
  adult: number; child: number; infant: number; elderly: number
  startDate: string; days: number; transportation: Transportation
  // 空字符串表示未确定或不填写，提交时省略该字段
  airline: Airline | ""; baggage: BaggageMode | ""; accommodation: Accommodation | ""
  purpose: TripPurpose; activities: string[]; needs: string[]; note: string
}

// 模板预填除出发日期外的全部出行信息，天数各不相同；城市写死城市表中的 locationId，提交前仍按城市列表校验
export type TripTemplate = {
  name: string
  departure: GeoCityVO
  destination: GeoCityVO
  values: Omit<TripFormState, "departure" | "destination" | "departureText" | "destinationText" | "startDate">
}

const TEMPLATE_CITIES = {
  beijing: { code: "110000", name: "北京", locationId: "101010100", provinceName: "北京市", prefectureName: "北京市" },
  shanghai: { code: "310000", name: "上海", locationId: "101020100", provinceName: "上海市", prefectureName: "上海市" },
  sanya: { code: "460200", name: "三亚", locationId: "101310201", provinceName: "海南省", prefectureName: "三亚市" },
  suzhou: { code: "320500", name: "苏州", locationId: "101190401", provinceName: "江苏省", prefectureName: "苏州市" },
  zhengzhou: { code: "410100", name: "郑州", locationId: "101180101", provinceName: "河南省", prefectureName: "郑州市" },
  // 城市表里有三个西安，这里是陕西西安
  xian: { code: "610100", name: "西安", locationId: "101110101", provinceName: "陕西省", prefectureName: "西安市" },
  hangzhou: { code: "330100", name: "杭州", locationId: "101210101", provinceName: "浙江省", prefectureName: "杭州市" },
  shenzhen: { code: "440300", name: "深圳", locationId: "101280601", provinceName: "广东省", prefectureName: "深圳市" },
} satisfies Record<string, GeoCityVO>

// 每个模板写全所有字段，切换模板时不残留上一个模板的城市、航司、行李方式或备注
export const TRIP_TEMPLATES: TripTemplate[] = [
  {
    name: "亲子海岛游 · 飞机",
    departure: TEMPLATE_CITIES.beijing, destination: TEMPLATE_CITIES.sanya,
    values: {
      days: 6, transportation: "AIR", airline: "CZ", baggage: "CHECKED", adult: 2, child: 1, infant: 0, elderly: 0,
      purpose: "TOURISM", activities: ["BEACH"], needs: [], accommodation: "HOTEL", note: "",
    },
  },
  {
    name: "带婴儿探亲 · 自驾",
    departure: TEMPLATE_CITIES.shanghai, destination: TEMPLATE_CITIES.suzhou,
    values: {
      days: 4, transportation: "CAR", airline: "", baggage: "", adult: 2, child: 0, infant: 1, elderly: 0,
      purpose: "VISITING", activities: [], needs: [], accommodation: "RELATIVES", note: "",
    },
  },
  {
    name: "陪老人出游 · 火车",
    departure: TEMPLATE_CITIES.zhengzhou, destination: TEMPLATE_CITIES.xian,
    values: {
      days: 8, transportation: "TRAIN", airline: "", baggage: "", adult: 1, child: 0, infant: 0, elderly: 2,
      purpose: "TOURISM", activities: ["PHOTOGRAPHY"], needs: ["LIMITED_MOBILITY"], accommodation: "HOTEL", note: "",
    },
  },
  {
    name: "单人商务出差 · 飞机",
    departure: TEMPLATE_CITIES.hangzhou, destination: TEMPLATE_CITIES.shenzhen,
    values: {
      days: 3, transportation: "AIR", airline: "CA", baggage: "CARRY_ON_ONLY", adult: 1, child: 0, infant: 0, elderly: 0,
      purpose: "BUSINESS", activities: [], needs: [], accommodation: "HOTEL", note: "需要参加一次正式会议",
    },
  },
]

// 城市显示文字与搜索选中时一致
export function applyTripTemplate(form: TripFormState, template: TripTemplate): TripFormState {
  const { departure, destination, values } = template
  return {
    ...form, ...values,
    departure: departure.locationId, departureText: formatCityName(departure),
    destination: destination.locationId, destinationText: formatCityName(destination),
  }
}

// 模板管的字段与表单完全一致才算在用，用户改了其中任何一项就不再高亮和提示；活动和特殊需求是数组，按序列化结果比较
export function activeTripTemplate(form: TripFormState) {
  return TRIP_TEMPLATES.find(template =>
    form.departure === template.departure.locationId && form.destination === template.destination.locationId
    && Object.entries(template.values).every(([key, value]) => JSON.stringify(form[key as keyof TripFormState]) === JSON.stringify(value)))
}

// 按钮小字：只写同行人和目的地，交通方式已在模板名里，出发地、航司等细节留给套用提示
export function templateTraits(template: TripTemplate) {
  const { values } = template
  const people = TRAVELERS.filter(([key]) => values[key] > 0).map(([key, label]) => `${values[key]} 位${label}`).join("、")
  return `${people}，去${template.destination.name}`
}

// 套用提示：模板填好的全部内容
export function describeTripTemplate(template: TripTemplate) {
  const { values } = template
  return [
    templateTraits(template),
    `${template.departure.name}出发`,
    `${values.days} 天`,
    values.airline && AIRLINE_LABELS[values.airline],
    values.baggage && BAGGAGE_MODE_LABELS[values.baggage],
    TRIP_PURPOSE_LABELS[values.purpose],
    ...values.activities.map(value => ACTIVITY_LABELS[value]),
    ...values.needs.map(value => SPECIAL_NEED_LABELS[value]),
    values.accommodation && `住${ACCOMMODATION_LABELS[values.accommodation]}`,
    values.note && `备注：${values.note}`,
  ].filter(Boolean).join("，")
}

export function initialTripForm(): TripFormState {
  return {
    departure: "", destination: "", departureText: "", destinationText: "",
    adult: 1, child: 0, infant: 0, elderly: 0, startDate: today(), days: 5, transportation: "AIR",
    airline: "", baggage: "", accommodation: "", purpose: "TOURISM", activities: [], needs: [], note: "",
  }
}

// 只提示必填项，同城、人数、日期范围等业务规则以 Java 返回的错误为准
export function validateTripForm(form: TripFormState, cities: GeoCityVO[]) {
  const errors: Record<string, string> = {}
  if (!cities.some(city => city.locationId === form.departure)) errors.departure = "请选择出发城市"
  if (!cities.some(city => city.locationId === form.destination)) errors.destination = "请选择目的地"
  if (!form.startDate) errors.startDate = "请选择出发日期"
  if (!form.days) errors.days = "请填写出行天数"
  return errors
}

type TripFormProps = {
  form: TripFormState
  onChange: (next: TripFormState) => void
  cityQuery: UseQueryResult<GeoCityVO[]>
  busy: boolean
  submitDisabled: boolean
  onSubmit: () => void
  onCancel: () => void
}

export function TripForm({ form, onChange, cityQuery, busy, submitDisabled, onSubmit, onCancel }: TripFormProps) {
  const cities = cityQuery.data ?? []
  const [cityRevision, setCityRevision] = useState(0)
  const [errors, setErrors] = useState<Record<string, string>>({})
  const errorRef = useRef<HTMLDivElement>(null)
  const total = form.adult + form.child + form.infant + form.elderly
  const active = activeTripTemplate(form)

  function update(next: TripFormState) {
    onChange(next)
    const remaining = validateTripForm(next, cities)
    setErrors(current => Object.fromEntries(Object.keys(current).filter(key => remaining[key]).map(key => [key, remaining[key]])))
  }
  const set = <K extends keyof TripFormState>(key: K, value: TripFormState[K]) => update({ ...form, [key]: value })
  const toggle = (key: "activities" | "needs", value: string) =>
    set(key, form[key].includes(value) ? form[key].filter(item => item !== value) : [...form[key], value])
  const fieldError = (key: string) => errors[key] && <span className="field-error" id={`${key}-error`}>{errors[key]}</span>
  const invalid = (key: string) => ({ "aria-invalid": !!errors[key] || undefined, "aria-describedby": errors[key] ? `${key}-error` : undefined })

  function submit(event: React.FormEvent) {
    event.preventDefault()
    const next = validateTripForm(form, cities)
    setErrors(next)
    if (Object.keys(next).length) {
      requestAnimationFrame(() => errorRef.current?.focus())
      return
    }
    onSubmit()
  }

  return (
    <form id="trip-form" className="trip-form" onSubmit={submit} noValidate aria-busy={busy} onKeyDown={event => {
      if (event.key === "Enter" && event.target instanceof HTMLInputElement) event.preventDefault()
    }}>
      {!!Object.keys(errors).length && (
        <div ref={errorRef} className="alert error" role="alert" tabIndex={-1}>
          <div>
            <strong>有 {Object.keys(errors).length} 处需要修改</strong>
            <ul>
              {Object.entries(errors).map(([key, message]) => (
                <li key={key}>
                  <a href={`#${key}`} onClick={event => { event.preventDefault(); document.getElementById(key)?.focus() }}>{message}</a>
                </li>
              ))}
            </ul>
          </div>
        </div>
      )}
      <fieldset disabled={busy}>
        <section>
          <div className="templates-head"><h2>示例行程</h2><p className="hint">一键填入示例，出发日期不会被改动。</p></div>
          <div className="templates" role="group" aria-label="示例行程">
            {TRIP_TEMPLATES.map(template => {
              const Icon = TRANSPORT_ICONS[template.values.transportation]
              return (
                <button type="button" className={`choice template-choice mode-${template.values.transportation.toLowerCase()}`} key={template.name}
                  aria-pressed={template === active} onClick={() => {
                    update(applyTripTemplate(form, template))
                    setCityRevision(current => current + 1)
                  }}>
                  <span className="template-icon" aria-hidden="true"><Icon className="icon" /></span>
                  <strong>{template.name}</strong><small>{templateTraits(template)}</small>
                </button>
              )
            })}
          </div>
          {active && <p className="hint spaced" role="status">已填入示例「{active.name}」：{describeTripTemplate(active)}。出发日期不会被示例改动，其他信息请按实际核对。</p>}
        </section>
        <section className="form-section">
          <h2 className="section-title"><span className="section-icon" aria-hidden="true"><Route className="icon" /></span>行程信息</h2>
          {cityQuery.isLoading && <p role="status">正在加载城市…</p>}
          {cityQuery.isError && (
            <div className="alert error" role="alert">
              城市加载失败，请重试。<button className="btn" type="button" onClick={() => cityQuery.refetch()}>重新加载城市</button>
            </div>
          )}
          {cityQuery.isSuccess && !cities.length && (
            <div className="alert error" role="alert">
              城市列表暂时为空，请重试。<button className="btn" type="button" onClick={() => cityQuery.refetch()}>重新加载城市</button>
            </div>
          )}
          <div className="route-fields spaced">
            <CitySearch
              key={`departure-${cityRevision}`} id="departure" label="出发城市" text={form.departureText} cities={cities}
              disabled={busy || !cities.length} error={errors.departure}
              onChange={(departure, departureText) => update({ ...form, departure, departureText })}
            />
            <button className="btn quiet icon-only city-swap" type="button" aria-label="交换出发城市和目的地" onClick={() => {
              update({
                ...form, departure: form.destination, destination: form.departure,
                departureText: form.destinationText, destinationText: form.departureText,
              })
              setCityRevision(current => current + 1)
            }}><ArrowLeftRight aria-hidden="true" className="icon" /></button>
            <CitySearch
              key={`destination-${cityRevision}`} id="destination" label="目的地" text={form.destinationText} cities={cities}
              disabled={busy || !cities.length} error={errors.destination}
              onChange={(destination, destinationText) => update({ ...form, destination, destinationText })}
            />
          </div>
          <div className="field-grid spaced">
            <label className="field" htmlFor="startDate">
              出发日期
              <input id="startDate" aria-label="出发日期" type="date" min={today()} value={form.startDate} {...invalid("startDate")}
                onChange={event => set("startDate", event.target.value)} />
              {fieldError("startDate")}
            </label>
            <label className="field" htmlFor="days">
              出行天数
              <input id="days" aria-label="出行天数" type="number" min={1} max={30} step={1} value={form.days} {...invalid("days")}
                onChange={event => set("days", Number(event.target.value))} />
              {fieldError("days")}
            </label>
            <p className="hint field full">
              {form.startDate && form.days >= 1 && form.days <= 30 ? `${endDate(form.startDate, form.days)} 结束 · 最长 30 天` : "请选择日期，填写 1–30 天"}
            </p>
            <fieldset className="field full">
              <legend>交通方式</legend>
              <div className="transport">
                {(Object.keys(TRANSPORTATION_LABELS) as Transportation[]).map(value => {
                  const Icon = TRANSPORT_ICONS[value]
                  return (
                    <label className={`choice transport-choice mode-${value.toLowerCase()}`} key={value}>
                      <input type="radio" name="transportation" value={value} checked={form.transportation === value}
                        onChange={() => set("transportation", value)} />
                      <span className="transport-icon" aria-hidden="true"><Icon className="icon" /></span>
                      {TRANSPORTATION_LABELS[value]}<small>{TRANSPORT_HINTS[value]}</small>
                    </label>
                  )
                })}
              </div>
            </fieldset>
            {form.transportation === "AIR" && <>
              {/* 未选时提交为空，模型按未确定处理，不替用户默认具体航司、行李方式或住宿 */}
              <label className="field">
                <span>航空公司 <span className="optional">选填</span></span>
                <select
                  className={form.airline ? undefined : "is-placeholder"}
                  value={form.airline}
                  onChange={event => set("airline", event.target.value as Airline | "")}
                >
                  <option value="">不指定或其他航司</option>
                  {(Object.keys(AIRLINE_LABELS) as Airline[]).map(value => <option key={value} value={value}>{AIRLINE_LABELS[value]}</option>)}
                </select>
                <span className="hint">未指定时，仅参考民航统一规则。</span>
              </label>
              <fieldset className="field">
                <legend>行李方式 <span className="optional">选填</span></legend>
                <div className="chips" role="group" aria-label="行李方式">
                  {(Object.keys(BAGGAGE_MODE_LABELS) as BaggageMode[]).map(value => (
                    <button
                      type="button"
                      className="choice"
                      key={value}
                      aria-pressed={form.baggage === value}
                      onClick={() => set("baggage", form.baggage === value ? "" : value)}
                    >
                      {BAGGAGE_MODE_LABELS[value]}
                    </button>
                  ))}
                </div>
              </fieldset>
            </>}
            <fieldset className="field full">
              <legend>住宿类型 <span className="optional">选填</span></legend>
              <div className="chips" role="group" aria-label="住宿类型">
                {(Object.keys(ACCOMMODATION_LABELS) as Accommodation[]).map(value => (
                  <button
                    type="button"
                    className="choice"
                    key={value}
                    aria-pressed={form.accommodation === value}
                    onClick={() => set("accommodation", form.accommodation === value ? "" : value)}
                  >
                    {ACCOMMODATION_LABELS[value]}
                  </button>
                ))}
              </div>
              <span className="hint">选民宿或亲友家可按洗衣条件精简衣物，选露营会补充露营装备。</span>
            </fieldset>
          </div>
        </section>
        <section className="form-section">
          <div className="row between"><h2 className="section-title"><span className="section-icon" aria-hidden="true"><Users className="icon" /></span>同行人</h2><span className="pill" aria-live="polite">共 {total} 人</span></div>
          <div className="people spaced">
            {TRAVELERS.map(([key, label]) => (
              <div className="field" key={key}>
                <label htmlFor={key}>{label}</label>
                <span className="stepper">
                  <button type="button" aria-label={`减少${label}人数`} disabled={form[key] <= 0} onClick={() => set(key, form[key] - 1)}>−</button>
                  <input id={key} type="number" min={0} max={20} step={1} value={form[key]} onChange={event => set(key, Number(event.target.value))} />
                  <button type="button" aria-label={`增加${label}人数`} disabled={total >= 20} onClick={() => set(key, form[key] + 1)}>+</button>
                </span>
              </div>
            ))}
          </div>
          <p className="hint spaced">至少 1 位成人或老人，合计最多 20 人。儿童指 2–14 周岁，婴儿指未满 2 周岁，老人指 60 周岁及以上。</p>
          <fieldset className="spaced">
            <legend>特殊情况 <span className="optional">选填 · 可多选</span></legend>
            <div className="chips">
              {NEEDS.map(([value, label]) => (
                <label className="choice" key={value}>
                  <input type="checkbox" checked={form.needs.includes(value)} onChange={() => toggle("needs", value)} />{label}
                </label>
              ))}
            </div>
          </fieldset>
        </section>
        <section className="form-section">
          <h2 className="section-title"><span className="section-icon" aria-hidden="true"><Compass className="icon" /></span>目的与活动</h2>
          <fieldset className="spaced">
            <legend>出行目的</legend>
            <div className="chips">
              {(Object.keys(TRIP_PURPOSE_LABELS) as TripPurpose[]).map(value => (
                <label className="choice" key={value}>
                  <input type="radio" name="purpose" value={value} checked={form.purpose === value} onChange={() => set("purpose", value)} />
                  {TRIP_PURPOSE_LABELS[value]}
                </label>
              ))}
            </div>
          </fieldset>
          <fieldset className="spaced">
            <legend>行程活动 <span className="optional">选填 · 可多选</span></legend>
            <div className="chips">
              {ACTIVITIES.map(([value, label]) => (
                <label className="choice" key={value}>
                  <input type="checkbox" checked={form.activities.includes(value)} onChange={() => toggle("activities", value)} />{label}
                </label>
              ))}
            </div>
          </fieldset>
        </section>
        <section className="form-section">
          <h2 className="section-title"><span className="section-icon" aria-hidden="true"><NotebookPen className="icon" /></span>补充说明 <span className="optional">选填</span></h2>
          <textarea className="spaced" aria-label="补充说明" maxLength={200} rows={3} placeholder="例如：需参加正式晚宴；随身带胰岛素"
            value={form.note} onChange={event => set("note", event.target.value)} />
          <p className="counter">{form.note.length} / 200</p>
        </section>
      </fieldset>
      <div className="form-foot">
        <button className="btn primary wide" disabled={busy || submitDisabled}>
          {busy ? <><LoaderCircle aria-hidden="true" className="icon spin" />AI 正在生成行李清单</> : <><Sparkles aria-hidden="true" className="icon" />AI 生成行李清单</>}
        </button>
        {busy && <button className="btn quiet wide" type="button" onClick={onCancel}>取消生成</button>}
        <p className="hint">成功后自动保存，可继续勾选和调整清单。</p>
      </div>
    </form>
  )
}

export function toRequest(form: TripFormState, cities: GeoCityVO[]): GeneratePlanDTO {
  const city = (id: string) => {
    const found = cities.find(city => city.locationId === id)!
    return { code: found.code, name: found.name, locationId: found.locationId }
  }
  const air = form.transportation === "AIR"
  return {
    departureCity: city(form.departure), destinationCity: city(form.destination), tripPurpose: form.purpose,
    adultCount: form.adult, childCount: form.child, infantCount: form.infant, elderlyCount: form.elderly,
    startDate: form.startDate, travelDays: form.days, transportation: form.transportation,
    airline: air && form.airline ? form.airline : undefined, baggageMode: air && form.baggage ? form.baggage : undefined,
    accommodation: form.accommodation || undefined, activityTags: form.activities, specialNeeds: form.needs, note: form.note || undefined,
  }
}

function localDate(value: Date) {
  return `${value.getFullYear()}-${String(value.getMonth() + 1).padStart(2, "0")}-${String(value.getDate()).padStart(2, "0")}`
}

// “今天”按北京时间算，与 Java 校验一致，不随浏览器所在时区变化；中国不实行夏令时，加 8 小时后取 UTC 日期即可
function today() {
  return new Date(Date.now() + 8 * 60 * 60 * 1000).toISOString().slice(0, 10)
}

function endDate(start: string, days: number) {
  const value = new Date(`${start}T12:00:00`)
  value.setDate(value.getDate() + days - 1)
  return localDate(value)
}
