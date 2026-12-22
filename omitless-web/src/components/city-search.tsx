import { useEffect, useRef, useState } from "react"
import type { GeoCityVO } from "@/lib/types"

// 精简展示文本, 直辖市去重, 同名地级市省略多余层级
export function formatCityName(city: GeoCityVO): string {
  const { provinceName, prefectureName, name } = city
  if (!provinceName && !prefectureName) return name
  if (provinceName === prefectureName) {
    if (!name || name === prefectureName || prefectureName.startsWith(name)) {
      return provinceName
    }
    return `${provinceName} / ${name}`
  }
  if (!name || name === prefectureName || prefectureName.startsWith(name)) {
    return `${provinceName} / ${prefectureName}`
  }
  return `${provinceName} / ${prefectureName} / ${name}`
}

export function CitySearch({ id, label, text, cities, disabled, error, onChange }: {
  id: string; label: string; text: string; cities: GeoCityVO[]; disabled: boolean; error?: string
  onChange: (locationId: string, text: string) => void
}) {
  const [query, setQuery] = useState<string | null>(null)
  const [activeIndex, setActiveIndex] = useState<number>(0)
  const input = useRef<HTMLInputElement>(null)
  const results = useRef<HTMLDivElement>(null)
  const matches = query ? cities.filter(city => `${city.provinceName}${city.prefectureName}${city.name}`.includes(query)) : []

  const search = () => {
    setQuery(text.replace(/[\s/]+/g, ""))
    setActiveIndex(0)
  }

  const selectCity = (city: GeoCityVO) => {
    onChange(city.locationId, formatCityName(city))
    setQuery(null)
    setActiveIndex(0)
    input.current?.focus()
  }

  // 键盘上下导航时自动将高亮项滚动到可视区域
  useEffect(() => {
    if (query !== null && results.current) {
      const activeEl = results.current.querySelector<HTMLElement>(`[data-index="${activeIndex}"]`)
      activeEl?.scrollIntoView?.({ block: "nearest" })
    }
  }, [activeIndex, query])

  return <div className="field city-search" onKeyDown={event => {
    if (event.key === "Escape") {
      event.preventDefault()
      setQuery(null)
      setActiveIndex(0)
      input.current?.focus()
    }
  }}>
    <label htmlFor={id}>{label}</label>
    <div className="city-search-box">
      <div className="city-search-input">
        <input ref={input} id={id} type="search" placeholder="输入省、市或区县名称" autoComplete="off" value={text} disabled={disabled}
          aria-invalid={!!error || undefined} aria-describedby={error ? `${id}-error` : undefined}
          aria-expanded={query !== null} aria-controls={`${id}-results`}
          aria-autocomplete="list" role="combobox"
          aria-activedescendant={query !== null && matches[activeIndex] ? `${id}-option-${activeIndex}` : undefined}
          onChange={event => {
            setQuery(null)
            setActiveIndex(0)
            onChange("", event.target.value)
          }}
          onKeyDown={event => {
            if (event.nativeEvent.isComposing || event.nativeEvent.keyCode === 229) return

            if (event.key === "Enter") {
              event.preventDefault()
              // 列表展开且存在匹配项时，回车直接选中当前高亮城市
              if (query !== null && matches.length > 0) {
                const target = matches[activeIndex] ?? matches[0]
                if (target) selectCity(target)
                return
              }
              search()
              return
            }

            if (event.key === "ArrowDown") {
              event.preventDefault()
              if (query === null) {
                search()
                return
              }
              if (matches.length > 0) {
                setActiveIndex(prev => (prev + 1) % matches.length)
              }
              return
            }

            if (event.key === "ArrowUp") {
              event.preventDefault()
              if (query !== null && matches.length > 0) {
                setActiveIndex(prev => (prev - 1 + matches.length) % matches.length)
              }
              return
            }
          }} />
        <button className="btn" type="button" disabled={disabled} aria-label={`搜索${label}`} onClick={search}>搜索</button>
      </div>
      {query !== null && <div id={`${id}-results`} ref={results} className="city-results" role="listbox" aria-label={`${label}搜索结果`}>
        <p className="hint" role="status">{!query ? "请输入省、市或区县名称" : !matches.length ? "未找到匹配地区，试试只输入城市名，如“西安”" : `找到 ${matches.length} 个地区，请选择`}</p>
        {matches.map((city, index) => {
          const formatted = formatCityName(city)
          return <button
            type="button"
            role="option"
            id={`${id}-option-${index}`}
            data-index={index}
            aria-selected={index === activeIndex}
            tabIndex={-1}
            title={formatted}
            className={`city-result${index === activeIndex ? " active" : ""}`}
            key={city.locationId}
            disabled={disabled}
            onMouseEnter={() => setActiveIndex(index)}
            onClick={() => selectCity(city)}>
            {formatted}
          </button>
        })}
      </div>}
    </div>
    {error && <span className="field-error" id={`${id}-error`}>{error}</span>}
  </div>
}
