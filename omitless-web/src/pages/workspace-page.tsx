import { Backpack, Luggage, Shirt } from "lucide-react"
import { useEffect, useRef, useState } from "react"
import { useNavigate } from "react-router-dom"
import { useQuery, useQueryClient } from "@tanstack/react-query"
import { GenerationProgress } from "@/components/generation-progress"
import { TRAVELERS, TripForm, initialTripForm, toRequest, type TripFormState } from "@/components/trip-form"
import { TripTicket } from "@/components/trip-ticket"
import { useSseStream } from "@/hooks/useSseStream"
import { api } from "@/lib/api"
import { CITIES_STALE_TIME, qk } from "@/lib/query"
import {
  ACTIVITY_LABELS, AIRLINE_LABELS, BAGGAGE_MODE_LABELS, TRANSPORTATION_LABELS, TRIP_PURPOSE_LABELS, type GeoCityVO,
} from "@/lib/types"

// 第四项是图标块取色，与计划页三个分区的颜色一致
const PREVIEW_PARTS = [
  [Backpack, "随身必备", "关键物品，随时拿得到", "var(--brand)"],
  [Shirt, "身上穿戴", "出发当天，舒适地穿戴", "var(--sky)"],
  [Luggage, "行李中", "各归其位，留一点余量", "var(--amber)"],
] as const

export function WorkspacePage() {
  const stream = useSseStream()
  const client = useQueryClient()
  const navigate = useNavigate()
  const cityQuery = useQuery({ queryKey: qk.cities, queryFn: api.listCities, staleTime: CITIES_STALE_TIME })
  const cities = cityQuery.data ?? []
  const [form, setForm] = useState<TripFormState>(initialTripForm)
  const [cancelled, setCancelled] = useState(false)
  const asideRef = useRef<HTMLElement>(null)
  const busy = stream.status === "connecting" || stream.status === "streaming"
  const failed = stream.status === "failed"

  // 单列布局下状态卡片在长表单下方，失败或取消后滚到卡片，免得按钮恢复原样却看不到原因；宽屏侧栏本就可见，nearest 不会滚动
  useEffect(() => {
    if (failed || cancelled) asideRef.current?.scrollIntoView({ block: "nearest" })
  }, [failed, cancelled])

  // 结果已在服务端保存，替换当前历史记录跳到计划页，刷新或返回都不会回到生成中的表单
  useEffect(() => {
    if (!stream.plan) return
    client.setQueryData(qk.plan(stream.plan.id), stream.plan)
    void client.invalidateQueries({ queryKey: qk.plans })
    navigate(`/plans/${stream.plan.id}`, { replace: true, state: { elapsedMs: stream.elapsedMs } })
  }, [stream.plan, stream.elapsedMs, client, navigate])

  function cancel() {
    stream.abort()
    setCancelled(true)
  }

  return <>
    <header className="page-head">
      <p className="overline"><span className="pill green">AI 智能行李规划</span></p>
      <h1>让 AI 为你的下一站准备行李</h1>
      <p>结合目的地天气、出行方式与同行人需求，生成专属行李清单，并提供运输规则参考。</p>
    </header>
    <div className="workspace-grid">
      <TripForm
        form={form}
        onChange={setForm}
        cityQuery={cityQuery}
        busy={busy}
        submitDisabled={stream.status === "failed" && !stream.error?.retryable}
        onSubmit={() => {
          setCancelled(false)
          void stream.start(toRequest(form, cities))
        }}
        onCancel={cancel}
      />
      <aside className="workspace-aside" ref={asideRef}>
        {busy || stream.error || cancelled
          ? <GenerationProgress stream={stream} cancelled={cancelled} transportation={form.transportation} onCancel={cancel} />
          : <TripPreview form={form} cities={cities} />}
      </aside>
    </div>
  </>
}

function formatDay(date: Date) {
  return `${date.getMonth() + 1}月${date.getDate()}日 周${"日一二三四五六"[date.getDay()]}`
}

// 出行信息预览：票根随表单实时更新
function TripPreview({ form, cities }: { form: TripFormState; cities: GeoCityVO[] }) {
  const cityName = (id: string) => cities.find(city => city.locationId === id)?.name
  const departure = cityName(form.departure)
  const destination = cityName(form.destination)
  const start = new Date(`${form.startDate}T00:00:00`)
  const hasDate = !Number.isNaN(start.getTime())
  const end = new Date(start)
  end.setDate(start.getDate() + form.days - 1)
  const people = TRAVELERS.filter(([key]) => form[key] > 0).map(([key, label]) => `${form[key]} ${label}`).join(" · ")
  const transport = form.transportation === "AIR"
    ? [form.airline ? AIRLINE_LABELS[form.airline] : "航司未定", form.baggage && BAGGAGE_MODE_LABELS[form.baggage]].filter(Boolean).join(" · ")
    : TRANSPORTATION_LABELS[form.transportation]
  const purpose = [TRIP_PURPOSE_LABELS[form.purpose], ...form.activities.map(code => ACTIVITY_LABELS[code] ?? code)].join(" · ")
  return (
    <section className={`card preview mode-${form.transportation.toLowerCase()}`}>
      <div className="preview-top">
        <span className="pill">出行信息预览</span>
        <TripTicket
          departure={departure}
          destination={destination}
          transportation={form.transportation}
          meta={[
            hasDate ? formatDay(start) : "出发日期",
            form.days > 0 ? `${form.days} 天` : "— 天",
            hasDate && form.days > 0 ? `至 ${formatDay(end)}` : "",
          ]}
        >
          <dl className="ticket-rows">
            <div><dt>同行</dt><dd className={people ? undefined : "empty"}>{people || "还没填写同行人"}</dd></div>
            <div><dt>交通</dt><dd>{transport}</dd></div>
            <div><dt>目的</dt><dd>{purpose}</dd></div>
          </dl>
        </TripTicket>
      </div>
      <div className="preview-bottom">
        <h3>准备好出行信息，交给 AI 规划</h3>
        <p>结合目的地天气、同行需求和运输规则，整理你需要带的东西。</p>
        {PREVIEW_PARTS.map(([Icon, label, text, tone]) => (
          <div className="preview-part" key={label}>
            <span className="preview-part-icon" style={{ "--tone": tone } as React.CSSProperties} aria-hidden="true"><Icon className="icon" /></span>
            <div>{label}<small>{text}</small></div>
          </div>
        ))}
      </div>
    </section>
  )
}
