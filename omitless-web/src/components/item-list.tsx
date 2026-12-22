import { Check, ChevronDown, Plus, ShieldCheck, Sparkles, UsersRound } from "lucide-react"
import { useState } from "react"
import { useMutationState } from "@tanstack/react-query"
import { toast } from "sonner"
import { CitationLinks } from "@/components/citation-links"
import { EvidenceSources } from "@/components/notice-card"
import { ItemIcon, SectionIcon } from "@/components/packing-icons"
import { editItemKey, useAddItem, useEditItem, type EditItemVariables } from "@/hooks/useQueries"
import { ApiError } from "@/lib/api"
import { AUDIENCE_LABELS, ITEM_CATEGORIES, ITEM_CATEGORY_LABELS, SECTION_LABELS, audienceLabel, isItemCategory, type ItemAudience, type ItemCategory, type PackingItemState, type PackingItemVO, type PackingPlanVO, type Section } from "@/lib/types"

const SECTIONS: Section[] = ["ESSENTIAL_CARRY", "WEARABLE", "IN_LUGGAGE"]
// 三个分区各用一种色相区分：随身松林绿、穿戴天青、行李琥珀；分区名统一用 SECTION_LABELS
const SECTION_META: Record<Section, { desc: string; tone: string; bar: string }> = {
  ESSENTIAL_CARRY: {
    desc: "关键物品与高频应急品，随时拿得到",
    tone: "bg-brand/10 text-brand border-brand/20", bar: "bg-brand",
  },
  WEARABLE: {
    desc: "出发当天舒适穿戴，兼顾途中温差与目的地气候",
    tone: "bg-sky/10 text-sky border-sky/20", bar: "bg-sky",
  },
  IN_LUGGAGE: {
    desc: "各归其位留有余量，大件衣物与日用品装入箱包",
    tone: "bg-amber/10 text-amber border-amber/20", bar: "bg-amber",
  },
}
const FILTERS = [["all", "全部"], ["TO_PACK", "待准备"], ["PACKED", "已装好"], ["SKIPPED", "已跳过"]] as const

export function ItemList({ planId, items, sources, travelers }: { planId: string; items: PackingItemVO[]; sources: PackingPlanVO["sources"]; travelers: Pick<PackingPlanVO, "adultCount" | "childCount" | "infantCount" | "elderlyCount"> }) {
  const edit = useEditItem(planId)
  // 正在保存的物品只锁自己；同一项仍要等上一次保存完成，避免响应乱序覆盖
  const savingIds = useMutationState({
    filters: { mutationKey: editItemKey(planId), status: "pending" },
    select: mutation => (mutation.state.variables as EditItemVariables).itemId,
  })
  const [filter, setFilter] = useState<"all" | PackingItemState>("all")
  const [sectionView, setSectionView] = useState<"ALL" | Section>("ALL")
  const [editing, setEditing] = useState<string | null>(null)
  const [adding, setAdding] = useState<Section | null>(null)
  const [stateError, setStateError] = useState("")
  // 本次出行实际存在的人群，按成人、儿童、婴儿、老人的固定顺序
  const audiences = ([["ADULT", travelers.adultCount], ["CHILD", travelers.childCount], ["INFANT", travelers.infantCount], ["ELDERLY", travelers.elderlyCount]] as const)
    .filter(([, count]) => count > 0).map(([group]) => group as ItemAudience)

  function changeState(item: PackingItemVO, state: PackingItemState) {
    setStateError("")
    // 勾选很频繁，成功不弹提示，只在失败时提示；mutate 的回调只跟最后一次调用，并发勾选时用 mutateAsync 才能每次失败都提示
    void edit.mutateAsync({ itemId: item.id, body: { state } })
      .catch(() => setStateError("状态未保存，请检查网络后重试。原状态已保留。"))
  }

  const stateCount = (value: (typeof FILTERS)[number][0]) => value === "all" ? items.length : items.filter(item => item.state === value).length

  return <div className="space-y-5">
    <div className="flex items-end justify-between gap-3 flex-wrap">
      <div>
        <h2 className="text-xl font-bold tracking-tight text-neutral-900 dark:text-white">行李清单</h2>
        <p className="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">按分区逐项准备，装好就勾选</p>
      </div>
      <button
        type="button"
        className="btn primary"
        onClick={() => { setAdding(sectionView === "ALL" ? "IN_LUGGAGE" : sectionView); setEditing(null) }}
      >
        <Plus aria-hidden="true" className="icon" />添加物品
      </button>
    </div>

    {/* 分区切换与状态筛选 */}
    <div className="flex items-center justify-between gap-3 flex-wrap">
      <div className="inline-flex p-1 rounded-2xl bg-black/[0.04] dark:bg-white/[0.06] border border-black/[0.05] dark:border-white/[0.08] backdrop-blur-xl max-w-full overflow-x-auto no-scrollbar" aria-label="清单分区切换">
        {(["ALL", ...SECTIONS] as const).map(value => {
          const active = sectionView === value
          return (
            <button
              key={value}
              type="button"
              aria-pressed={active}
              onClick={() => setSectionView(value)}
              className={`px-3 py-1.5 pointer-coarse:min-h-11 rounded-xl text-xs font-semibold whitespace-nowrap transition duration-200 cursor-pointer ${active
                ? "bg-white dark:bg-white/20 text-neutral-900 dark:text-white shadow-sm"
                : "text-neutral-500 hover:text-neutral-900 dark:hover:text-white"}`}
            >
              {value === "ALL" ? "全部分区" : SECTION_LABELS[value]}
            </button>
          )
        })}
      </div>
      <div className="flex items-center gap-1.5 text-[13px] flex-wrap" aria-label="清单状态筛选">
        {FILTERS.map(([value, label]) => {
          const active = filter === value
          return (
            <button
              key={value}
              type="button"
              aria-pressed={active}
              onClick={() => setFilter(value)}
              className={`px-3 py-1.5 pointer-coarse:min-h-11 rounded-full border transition cursor-pointer tabular-nums ${active
                ? "bg-brand/10 text-brand border-brand font-bold"
                : "border-transparent text-neutral-500 font-medium hover:bg-black/5 dark:hover:bg-white/5"}`}
            >
              {label} ({stateCount(value)})
            </button>
          )
        })}
      </div>
    </div>
    {stateError && <p className="alert error !mb-0" role="alert">{stateError}</p>}

    {/* 分区卡片流 */}
    {SECTIONS.filter(section => sectionView === "ALL" || sectionView === section).map(section => {
      const meta = SECTION_META[section]
      const sectionItems = items.filter(item => item.section === section)
      const visible = sectionItems.filter(item => filter === "all" || filter === item.state || editing === item.id)
      const packedCount = sectionItems.filter(item => item.state === "PACKED").length

      return (
        <article key={section} className="relative overflow-hidden rounded-[28px] glass-panel p-4 sm:p-6 transition" id={`sec-${section.toLowerCase()}`}>
          <div className={`absolute left-0 top-6 bottom-6 w-1 rounded-r-full ${meta.bar} opacity-70`} aria-hidden="true" />
          <div className="flex items-center justify-between gap-3 mb-4 pb-3 border-b border-black/[0.04] dark:border-white/[0.06]">
            <div className="flex items-center gap-3 min-w-0">
              <div className={`shrink-0 w-10 h-10 rounded-2xl border flex items-center justify-center ${meta.tone}`} aria-hidden="true">
                <SectionIcon section={section} className="!w-5 !h-5" />
              </div>
              <div className="min-w-0">
                <h3 className="text-base font-bold text-neutral-900 dark:text-white flex items-center gap-2 flex-wrap">
                  <span>{SECTION_LABELS[section]}</span>
                  <span className="text-xs font-semibold px-2 py-0.5 rounded-full bg-black/5 dark:bg-white/10 text-neutral-500 dark:text-neutral-400 tabular-nums">
                    {sectionItems.length} 件
                  </span>
                </h3>
                <p className="text-xs text-neutral-500 dark:text-neutral-400 mt-0.5">{meta.desc}</p>
              </div>
            </div>
            <span className={`shrink-0 text-[11px] font-semibold px-2.5 py-1 rounded-full border tabular-nums ${meta.tone}`}>
              已装好 {packedCount} / {sectionItems.length} 项
            </span>
          </div>

          <ul className="space-y-3">
            {visible.map(item => (
              <li key={item.id}>
                {editing === item.id ? (
                  <ItemEditor planId={planId} item={item} section={section} audiences={audiences} onClose={() => setEditing(null)} />
                ) : (
                  <PackingCard
                    item={item}
                    sources={sources}
                    pending={savingIds.includes(item.id)}
                    onState={state => changeState(item, state)}
                    onEdit={() => { setEditing(item.id); setAdding(null) }}
                  />
                )}
              </li>
            ))}
          </ul>

          {visible.length === 0 && (
            <p className="py-8 text-center text-xs text-neutral-400 font-medium">
              {sectionItems.length === 0 ? "这个分区还没有物品" : "这个分区没有符合筛选的物品"}
            </p>
          )}

          {adding === section ? (
            <ItemEditor planId={planId} section={section} audiences={audiences} onClose={() => { setAdding(null); setFilter("all") }} />
          ) : (
            <button
              type="button"
              className="w-full mt-4 py-2.5 rounded-[18px] border border-dashed border-black/10 dark:border-white/15 text-xs font-semibold text-brand hover:bg-brand/5 hover:border-brand/40 transition cursor-pointer inline-flex items-center justify-center gap-1"
              onClick={() => { setAdding(section); setEditing(null) }}
            >
              <Plus aria-hidden="true" className="w-3.5 h-3.5" />添加到{SECTION_LABELS[section]}
            </button>
          )}
        </article>
      )
    })}
  </div>
}

const ORIGIN_LABELS: Record<PackingItemVO["origin"], string> = { AI: "AI 推荐", USER: "我添加的", USER_EDITED: "已调整" }

// 物品行卡：弹簧复选框、类别图标、数量与人群标签、推荐说明和官方依据透镜
function PackingCard({ item, sources, pending, onState, onEdit }: {
  item: PackingItemVO
  sources: PackingPlanVO["sources"]
  pending: boolean
  onState: (state: PackingItemState) => void
  onEdit: () => void
}) {
  const isPacked = item.state === "PACKED"
  const isSkipped = item.state === "SKIPPED"
  return (
    <div className={`group relative rounded-[20px] border p-3.5 sm:p-4 transition duration-300 ${isPacked
      ? "bg-neutral-50/70 dark:bg-white/[0.02] border-black/[0.04] dark:border-white/[0.04] opacity-80"
      : isSkipped
      ? "bg-neutral-100/40 dark:bg-white/[0.01] border-dashed border-black/10 dark:border-white/10 opacity-60"
      : "glass-card border-black/[0.07] dark:border-white/[0.1] hover:border-black/15 dark:hover:border-white/20 hover:shadow-lg hover:-translate-y-0.5"}`}
    >
      {/* 窄屏首行只放勾选、名称和操作，标签与说明各占整行；宽屏时勾选、图标和操作竖跨两行，名称与标签同行 */}
      <div className="grid grid-cols-[auto_minmax(0,1fr)_auto] sm:grid-cols-[auto_auto_minmax(0,1fr)_auto] items-center sm:items-start gap-x-3 gap-y-2 sm:gap-x-3.5 sm:gap-y-1.5">
        {/* 复选框只画 24px，外层 label 的 ::before 向四周各扩 10px，点在周围也能勾选 */}
        <label className="relative col-1 row-1 sm:row-[1/3] w-6 h-6 sm:mt-0.5 before:absolute before:-inset-2.5">
          <input
            type="checkbox"
            className={`peer appearance-none !w-6 !h-6 !min-h-0 !p-0 rounded-full border transition duration-300 cursor-pointer active:scale-90 disabled:cursor-not-allowed ${isPacked
              ? "bg-brand border-brand shadow-sm shadow-brand/25 animate-spring-bounce"
              : isSkipped
              ? "border-neutral-300 dark:border-neutral-600 bg-neutral-200 dark:bg-neutral-800"
              : "border-neutral-300 dark:border-neutral-600 hover:border-brand bg-white/60 dark:bg-white/5"}`}
            checked={isPacked}
            disabled={pending || isSkipped}
            aria-label={`${item.name}：${isPacked ? "标记待准备" : "标记已装好"}`}
            onChange={event => onState(event.target.checked ? "PACKED" : "TO_PACK")}
          />
          {isPacked && <Check aria-hidden="true" strokeWidth={2.5} className="absolute inset-0 m-auto w-3.5 h-3.5 text-on-brand pointer-events-none" />}
        </label>

        {/* 类别图标块用所在分区的颜色；窄屏不显示，把宽度让给名称 */}
        <div className={`hidden sm:flex sm:col-2 sm:row-[1/3] w-9 h-9 rounded-2xl border items-center justify-center ${SECTION_META[item.section].tone}`} aria-hidden="true">
          <ItemIcon category={item.category} className="!w-4 !h-4" />
        </div>

        {/* 窄屏时这层不生成盒子，名称和标签直接按上面的网格排 */}
        <div className="contents sm:flex sm:col-3 sm:row-1 sm:items-center sm:gap-2 sm:flex-wrap sm:min-w-0">
          <span className={`col-2 row-1 min-w-0 text-[15px] font-semibold tracking-tight transition ${isPacked || isSkipped ? "line-through text-neutral-400 dark:text-neutral-500" : "text-neutral-900 dark:text-white"}`}>
            {item.name}
          </span>
          <div className="col-span-full row-2 flex items-center gap-2 flex-wrap">
            <span className="inline-flex items-center rounded-lg bg-black/[0.03] dark:bg-white/[0.06] border border-black/[0.05] dark:border-white/[0.08] px-1.5 py-0.5 text-[11px] font-semibold tabular-nums text-neutral-700 dark:text-neutral-300">
              ×{item.quantity}
            </span>
            <span className="inline-flex items-center gap-1 text-[11px] px-2 py-0.5 rounded-full bg-neutral-100 dark:bg-white/[0.08] text-neutral-600 dark:text-neutral-300 font-medium">
              <UsersRound aria-hidden="true" className="w-3 h-3 text-neutral-400" />{audienceLabel(item.audience)}
            </span>
            {/* AI 生成的标记用晚霞紫，与官方依据的品牌绿区分开 */}
            <span className={`inline-flex items-center gap-0.5 text-[11px] font-medium px-1.5 py-0.5 rounded-md border ${item.origin === "AI"
              ? "bg-violet/10 text-violet border-violet/20"
              : "bg-neutral-100 dark:bg-white/[0.08] text-neutral-500 border-transparent"}`}
            >
              {item.origin === "AI" && <Sparkles aria-hidden="true" className="w-2.5 h-2.5" />}
              {ORIGIN_LABELS[item.origin]}
            </span>
            {isSkipped && <span className="pill">已跳过</span>}
          </div>
        </div>

        <div className="col-span-full row-3 sm:col-3 sm:row-2 min-w-0 empty:hidden">
          {item.recommendationNote && (
            <p className="text-xs leading-relaxed text-neutral-600 dark:text-neutral-400">
              <strong className="font-semibold text-neutral-700 dark:text-neutral-300">推荐说明：</strong>{item.recommendationNote}
              <CitationLinks citations={item.citations} sources={sources} />
            </p>
          )}
          {!item.recommendationNote && <CitationLinks citations={item.citations} sources={sources} />}
          <ItemEvidence item={item} sources={sources} />
        </div>

        <div className="col-3 row-1 sm:col-4 sm:row-[1/3] flex items-center gap-1 opacity-100 sm:opacity-0 sm:group-hover:opacity-100 sm:group-focus-within:opacity-100 transition-opacity duration-200">
          <button
            type="button"
            disabled={pending}
            onClick={() => onState(isSkipped ? "TO_PACK" : "SKIPPED")}
            className="btn quiet text-[13px]"
          >
            {isSkipped ? "恢复待准备" : "跳过"}
          </button>
          <button
            type="button"
            disabled={pending}
            onClick={onEdit}
            className="btn quiet text-[13px]"
          >
            编辑
          </button>
        </div>
      </div>
    </div>
  )
}

// 物品引用的官方原文在卡片内原位展开；引用对不上任何来源时不显示
function ItemEvidence({ item, sources }: { item: PackingItemVO; sources: PackingPlanVO["sources"] }) {
  const [open, setOpen] = useState(false)
  const cited = item.citations.flatMap(citation => {
    const source = sources.find(value => value.sourceId === citation.sourceId)
    return source ? [{ citation, source }] : []
  })
  if (cited.length === 0) return null
  const lensId = `evidence-${item.id}`
  return (
    <div className="mt-3">
      {/* 按钮只有 24px 高，::before 上下各扩 10px 让点击区到 44px；上方留 12px，不压住推荐说明里的引用链接 */}
      <button
        type="button"
        aria-expanded={open}
        aria-controls={lensId}
        onClick={() => setOpen(value => !value)}
        className="relative before:absolute before:inset-x-0 before:-inset-y-2.5 inline-flex items-center gap-1.5 px-2.5 py-1 rounded-full text-[11px] font-medium bg-brand/10 hover:bg-brand/15 text-brand border border-brand/20 transition cursor-pointer"
      >
        <ShieldCheck aria-hidden="true" className="w-3.5 h-3.5 shrink-0" />
        <span>官方依据{cited[0].source.authority ? ` · ${cited[0].source.authority}` : ""}</span>
        <ChevronDown aria-hidden="true" className={`w-3 h-3 shrink-0 transition-transform duration-300 ${open ? "rotate-180" : ""}`} />
      </button>
      {open && (
        <div id={lensId} className="mt-2.5 animate-lens-in">
          <EvidenceSources citations={cited.map(({ citation }) => citation)} sources={sources} />
        </div>
      )}
    </div>
  )
}

function ItemEditor({ planId, item, section, audiences, onClose }: { planId: string; item?: PackingItemVO; section: Section; audiences: ItemAudience[]; onClose: () => void }) {
  const edit = useEditItem(planId)
  const add = useAddItem(planId)
  const [draft, setDraft] = useState({
    name: item?.name ?? "", quantity: item?.quantity ?? 1, recommendationNote: item?.recommendationNote ?? "", section,
    audience: (item?.audience ?? ["ALL"]) as ItemAudience[],
    // 改名保留原类别，词表外的旧类别按其他处理
    category: (isItemCategory(item?.category) ? item.category : "OTHER") as ItemCategory,
  })
  const [noteEdited, setNoteEdited] = useState(false)
  const [error, setError] = useState("")
  const pending = edit.isPending || add.isPending
  const set = <K extends keyof typeof draft>(key: K, value: (typeof draft)[K]) => setDraft(current => ({ ...current, [key]: value }))
  function changeName(name: string) {
    if (item && draft.name.trim() === item.name && name.trim() !== item.name && !noteEdited) {
      setDraft(current => ({ ...current, name, recommendationNote: "" }))
    } else set("name", name)
  }
  function changeAudience(value: ItemAudience, checked: boolean) {
    if (value === "ALL") {
      set("audience", checked ? ["ALL"] : [])
      return
    }
    const selected = draft.audience.includes("ALL") ? [] : draft.audience
    const next = audiences.filter(group => group === value ? checked : selected.includes(group))
    set("audience", next.length === audiences.length ? ["ALL"] : next)
  }
  async function submit(event: React.FormEvent) {
    event.preventDefault()
    setError("")
    if (!draft.name.trim() || !Number.isInteger(draft.quantity) || draft.quantity < 1 || draft.quantity > 99 || draft.audience.length === 0) {
      setError("请填写物品名称、1–99 的整数数量，并选择适用人群。")
      return
    }
    try {
      if (item) await edit.mutateAsync({ itemId: item.id, body: { name: draft.name.trim(), quantity: draft.quantity, recommendationNote: draft.recommendationNote.trim(), audience: draft.audience, section: draft.section, ...(draft.category !== item.category ? { category: draft.category } : {}) } })
      else await add.mutateAsync({ ...draft, name: draft.name.trim(), recommendationNote: draft.recommendationNote.trim() })
      toast.success("清单已保存")
      onClose()
    } catch (value) {
      // 服务端有具体原因（如人群不在本次出行中）时直接展示
      setError(value instanceof ApiError ? value.message : "保存失败，输入内容已保留，请重试。")
    }
  }
  return <form className="item-editor" onSubmit={submit} aria-busy={pending}>
    <h3>{item ? "编辑物品" : `添加到${SECTION_LABELS[section]}`}</h3>
    {error && <p className="alert error" role="alert">{error}</p>}
    <fieldset disabled={pending}><div className="field-grid">
      <label className="field">物品名称<input autoFocus required maxLength={80} value={draft.name} onChange={event => changeName(event.target.value)} /></label>
      <label className="field">数量<input required type="number" min={1} max={99} step={1} value={draft.quantity} onChange={event => set("quantity", Number(event.target.value))} /></label>
      <fieldset className="field full"><legend>适用人群</legend><div className="chips">{(["ALL", ...audiences] as ItemAudience[]).map(value => <label className="choice" key={value}><input type="checkbox" checked={draft.audience.includes(value)} onChange={event => changeAudience(value, event.target.checked)} />{AUDIENCE_LABELS[value]}</label>)}</div></fieldset>
      <label className="field full">推荐说明（选填）<textarea rows={3} maxLength={600} value={draft.recommendationNote} onChange={event => { setNoteEdited(true); set("recommendationNote", event.target.value) }} /></label>
      {item && <label className="field">清单分区<select value={draft.section} onChange={event => set("section", event.target.value as Section)}>{SECTIONS.map(value => <option key={value} value={value}>{SECTION_LABELS[value]}</option>)}</select></label>}
      <label className="field">物品类别<span className="flex items-center gap-2"><span className="item-card-avatar"><ItemIcon category={draft.category} /></span><select aria-label="物品类别" value={draft.category} onChange={event => { if (isItemCategory(event.target.value)) set("category", event.target.value) }}>
        {ITEM_CATEGORIES.map(value => <option key={value} value={value}>{ITEM_CATEGORY_LABELS[value]}</option>)}
      </select></span></label>
    </div>
    {/* 与服务端编辑规则一致：名称、推荐说明、分区、适用人群任一变化都清空引用，改名还清空推荐说明 */}
    {item && <p className="hint">修改名称、推荐说明、分区或适用人群会清除该物品的官方依据；改名还会清空推荐说明。</p>}
    {item && (draft.quantity !== item.quantity || draft.audience.join() !== item.audience.join()) && <p className="alert warn" role="status">数量或适用人群已调整，请核对推荐说明中的数量依据和适用条件。</p>}
    <div className="row"><button className="btn" type="button" onClick={onClose}>取消</button><button className="btn primary" disabled={pending}>{pending ? "正在保存…" : error ? "重试保存" : item ? "保存修改" : "添加物品"}</button></div></fieldset>
  </form>
}
