import type { ReactNode } from "react"
import { TRANSPORT_ICONS } from "@/components/trip-form"
import { TRANSPORTATION_LABELS, type Transportation } from "@/lib/types"

// 行程票根：创建页预览、登录页示意和历史页空状态共用；传入 children 时在撕线下方显示存根
export function TripTicket({ departure, destination, transportation, meta, className = "", children }: {
  departure?: string
  destination?: string
  transportation: Transportation
  meta: [ReactNode, ReactNode, ReactNode]
  className?: string
  children?: ReactNode
}) {
  const ModeIcon = TRANSPORT_ICONS[transportation]
  return (
    <div className={`ticket ${className}`}>
      <div className={`ticket-main mode-${transportation.toLowerCase()}`}>
        <div className="ticket-route">
          <span className={`ticket-city${departure ? "" : " empty"}`} title={departure}>{departure ?? "出发地"}</span>
          <span className="ticket-track">
            {/* key 随出行方式变化，切换时重新挂载以播放弹入动画 */}
            <span className={`ticket-mode ${transportation.toLowerCase()}`} key={transportation} role="img" aria-label={TRANSPORTATION_LABELS[transportation]}>
              <ModeIcon aria-hidden="true" className="icon" />
            </span>
          </span>
          <span className={`ticket-city${destination ? "" : " empty"}`} title={destination}>{destination ?? "目的地"}</span>
        </div>
        <div className="ticket-dates"><span>{meta[0]}</span><span className="ticket-days num">{meta[1]}</span><span>{meta[2]}</span></div>
      </div>
      {children && <div className="ticket-stub">{children}</div>}
    </div>
  )
}
