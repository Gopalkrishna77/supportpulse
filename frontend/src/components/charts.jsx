import { useEffect, useId, useRef, useState } from 'react'

/**
 * Small, dependency-free charts that follow the data-viz rules used across the app:
 * thin marks with 4px rounded ends from one baseline, a 2px gap between neighbouring bars,
 * recessive hairline grids, text in text colours (never the series colour), a legend for
 * two series, a hover tooltip, and a table view so nothing depends on colour or hover.
 */

/** Rounds an axis maximum up to a clean number: 1, 2, 2.5 or 5 times a power of ten. */
export function niceMax(value) {
  if (value <= 0) return 1
  const power = 10 ** Math.floor(Math.log10(value))
  const step = [1, 1.2, 1.5, 2, 2.5, 3, 4, 5, 6, 8, 10].find((m) => m * power >= value)
  return step * power
}

/** 0 / 1,000 / 2,000 under ten thousand; 10K / 20K and 1.2M above. */
export function compact(value) {
  if (Math.abs(value) < 10_000) return new Intl.NumberFormat().format(value)
  return new Intl.NumberFormat(undefined, { notation: 'compact', maximumFractionDigits: 1 }).format(value)
}

/**
 * The rendered width of an element. Charts draw at their real width, so text stays at its
 * real size on a phone instead of shrinking with a scaled-down picture.
 */
function useWidth(fallback) {
  const ref = useRef(null)
  const [width, setWidth] = useState(fallback)
  useEffect(() => {
    if (!ref.current || typeof ResizeObserver === 'undefined') return undefined
    const observer = new ResizeObserver(([entry]) => setWidth(Math.max(240, Math.round(entry.contentRect.width))))
    observer.observe(ref.current)
    return () => observer.disconnect()
  }, [])
  return [ref, width]
}

/** A column with a 4px rounded top and a square foot on the baseline. */
function columnPath(x, y, width, height) {
  if (height <= 0) return ''
  const r = Math.min(4, width / 2, height)
  const bottom = y + height
  return `M${x},${bottom}V${y + r}Q${x},${y} ${x + r},${y}H${x + width - r}Q${x + width},${y} ${x + width},${y + r}V${bottom}Z`
}

function TableToggle({ title, showTable, onToggle }) {
  const label = showTable ? 'Show chart' : 'Show as table'
  return (
    <button
      type="button"
      aria-label={`${label}: ${title}`}
      onClick={onToggle}
      className="cursor-pointer text-sm font-medium text-brand underline"
    >
      {label}
    </button>
  )
}

/** A clean axis maximum; for counts, one that splits into whole steps. */
function axisMax(value, wholeNumbers) {
  if (!wholeNumbers) return niceMax(value)
  const need = Math.max(1, value / 4)
  const power = 10 ** Math.floor(Math.log10(need))
  return 4 * power * [1, 2, 3, 4, 5, 6, 8, 10].find((m) => m * power >= need)
}

function axisTicks(max) {
  return [0, 0.25, 0.5, 0.75, 1].map((t) => Math.round(t * max * 100) / 100)
}

/** The numbers behind a chart, for anyone who can't or would rather not read the picture. */
function ValuesTable({ title, categoryLabel, categories, series }) {
  return (
    <div className="max-h-80 overflow-auto" role="region" aria-label={`${title}, as a table`} tabIndex={0}>
      <table className="w-full text-sm">
        <thead className="sticky top-0 bg-surface">
          <tr className="border-b border-line text-left text-ink-soft">
            <th scope="col" className="py-2 font-medium">
              {categoryLabel}
            </th>
            {series.map((s) => (
              <th key={s.name} scope="col" className="py-2 pl-4 text-right font-medium">
                {s.name}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {categories.map((c, i) => (
            <tr key={c} className="border-b border-line">
              <th scope="row" className="py-1.5 text-left font-normal">
                {c}
              </th>
              {series.map((s) => (
                <td key={s.name} className="py-1.5 pl-4 text-right tabular-nums">
                  {s.labels[i]}
                </td>
              ))}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  )
}

/**
 * Columns over time for two series side by side, such as tickets created and resolved per week.
 * `values` are numbers for drawing only; `format` turns them back into display text.
 */
export function GroupedColumns({
  title,
  categories,
  series,
  format,
  height = 220,
  categoryLabel = 'Month',
  axisLabel = (c) => c,
  categoryText = (c) => c,
  wholeNumbers = false,
}) {
  const [hover, setHover] = useState(null)
  const [showTable, setShowTable] = useState(false)
  const id = useId()
  const [box, width] = useWidth(640)
  const pad = { top: 12, right: 8, bottom: 26, left: 52 }
  const plotW = width - pad.left - pad.right
  const plotH = height - pad.top - pad.bottom
  const max = axisMax(Math.max(0, ...series.flatMap((s) => s.values)), wholeNumbers)
  const ticks = axisTicks(max)
  const band = plotW / categories.length
  const barW = Math.max(1.5, Math.min(24, (band - Math.min(8, band / 4)) / series.length - 2))
  const groupW = series.length * barW + (series.length - 1) * 2
  const y = (v) => pad.top + plotH - (v / max) * plotH

  return (
    <figure ref={box} aria-labelledby={`${id}-title`} className="mx-0 mt-0 mb-0">
      <figcaption className="mb-3 flex flex-wrap items-center justify-between gap-3">
        <span id={`${id}-title`} className="font-semibold">
          {title}
        </span>
        <span className="flex flex-wrap items-center gap-4 text-sm text-ink-soft">
          {series.map((s) => (
            <span key={s.name} className="flex items-center gap-1.5">
              <span aria-hidden="true" className="size-2.5 rounded-sm" style={{ background: s.color }} />
              {s.name}
            </span>
          ))}
          <TableToggle title={title} showTable={showTable} onToggle={() => setShowTable(!showTable)} />
        </span>
      </figcaption>

      {showTable ? (
        <ValuesTable
          title={title}
          categoryLabel={categoryLabel}
          categories={categories.map(categoryText)}
          series={series}
        />
      ) : (
        <div className="relative">
          <svg
            viewBox={`0 0 ${width} ${height}`}
            width={width}
            height={height}
            className="block max-w-full"
            role="img"
            aria-label={`${title}. Use "Show as table" for the values.`}
            onMouseLeave={() => setHover(null)}
          >
            {ticks.map((t) => (
              <g key={t}>
                <line x1={pad.left} x2={width - pad.right} y1={y(t)} y2={y(t)} stroke="var(--line)" strokeWidth="1" />
                <text x={pad.left - 8} y={y(t)} dy="0.32em" textAnchor="end" fontSize="11" fill="var(--ink-soft)">
                  {format.axis(t)}
                </text>
              </g>
            ))}
            {categories.map((c, i) => {
              const x0 = pad.left + i * band + (band - groupW) / 2
              // Thin out month labels when they would crowd; the latest month is always named.
              const every = Math.ceil(44 / band)
              const showLabel = (categories.length - 1 - i) % every === 0
              return (
                <g key={c}>
                  {hover === i && (
                    <rect x={pad.left + i * band} y={pad.top} width={band} height={plotH} fill="var(--ground)" />
                  )}
                  {series.map((s, k) => {
                    const v = s.values[i]
                    const top = y(v)
                    return (
                      <path
                        key={s.name}
                        d={columnPath(x0 + k * (barW + 2), top, barW, pad.top + plotH - top)}
                        fill={s.color}
                      />
                    )
                  })}
                  {showLabel && (
                    <text
                      // The last label ends at the edge when its column is too narrow to centre it.
                      x={i === categories.length - 1 && band < 44 ? width - 2 : pad.left + i * band + band / 2}
                      y={height - 8}
                      textAnchor={i === categories.length - 1 && band < 44 ? 'end' : 'middle'}
                      fontSize="11"
                      fill="var(--ink-soft)"
                    >
                      {axisLabel(c)}
                    </text>
                  )}
                  {/* The hover target is the whole column of the month, larger than its bars. */}
                  <rect
                    x={pad.left + i * band}
                    y={pad.top}
                    width={band}
                    height={plotH}
                    fill="transparent"
                    onMouseEnter={() => setHover(i)}
                  />
                </g>
              )
            })}
            <line
              x1={pad.left}
              x2={width - pad.right}
              y1={pad.top + plotH}
              y2={pad.top + plotH}
              stroke="var(--ink-soft)"
              strokeWidth="1"
            />
          </svg>
          {hover !== null && (
            <div
              role="status"
              className="pointer-events-none absolute top-2 rounded-lg border border-line bg-surface px-3 py-2 text-sm shadow-md"
              style={
                hover < categories.length / 2
                  ? { left: `${((pad.left + (hover + 1) * band) / width) * 100}%` }
                  : { right: `${((width - pad.left - hover * band) / width) * 100}%` }
              }
            >
              <p className="font-medium">{categoryText(categories[hover])}</p>
              {series.map((s) => (
                <p key={s.name} className="flex items-center justify-between gap-4">
                  <span className="flex items-center gap-1.5 text-ink-soft">
                    <span aria-hidden="true" className="size-2.5 rounded-sm" style={{ background: s.color }} />
                    {s.name}
                  </span>
                  <span className="tabular-nums">{s.labels[hover]}</span>
                </p>
              ))}
            </div>
          )}
        </div>
      )}
    </figure>
  )
}

/**
 * Horizontal bars for one series, such as tickets per category. Each bar's value sits at its
 * tip; no legend is needed for a single series.
 */
export function HorizontalBars({ title, rows, labelWidth = '6.5rem', note }) {
  const [showTable, setShowTable] = useState(false)
  const id = useId()
  const max = Math.max(0, ...rows.map((r) => r.value)) || 1

  return (
    <figure aria-labelledby={`${id}-title`} className="mx-0 mt-0 mb-0">
      <figcaption className="mb-3 flex items-center justify-between gap-3">
        <span id={`${id}-title`} className="font-semibold">
          {title}
        </span>
        <TableToggle title={title} showTable={showTable} onToggle={() => setShowTable(!showTable)} />
      </figcaption>
      {showTable ? (
        <table className="w-full text-sm">
          <tbody>
            {rows.map((r) => (
              <tr key={r.label} className="border-b border-line">
                <th scope="row" className="py-1.5 text-left font-normal">
                  {r.label}
                </th>
                <td className="py-1.5 text-right tabular-nums">{r.display}</td>
              </tr>
            ))}
          </tbody>
        </table>
      ) : (
        <ul className="space-y-2.5">
          {rows.map((r) => (
            <li
              key={r.label}
              className="grid items-center gap-3 text-sm"
              style={{ gridTemplateColumns: `${labelWidth} minmax(0, 1fr)` }}
              title={`${r.label}: ${r.display}`}
            >
              {r.href ? (
                <a href={r.href} className="text-brand underline">
                  {r.label}
                </a>
              ) : (
                <span className="text-ink-soft">{r.label}</span>
              )}
              <span className="flex min-w-0 items-center gap-2">
                <span
                  aria-hidden="true"
                  className="h-4 shrink-0 rounded-r"
                  style={{
                    // Leave room after the longest bar so its value is never cut off.
                    width: r.value > 0 ? `max(4px, ${(r.value / max) * 55}%)` : '0',
                    background: r.color ?? 'var(--series-1)',
                  }}
                />
                <span className="whitespace-nowrap tabular-nums">{r.display}</span>
              </span>
            </li>
          ))}
        </ul>
      )}
      {note && <p className="mt-3 text-sm text-ink-soft">{note}</p>}
    </figure>
  )
}

/**
 * One or two lines over time on one axis, such as the share answered in time each week. `values`
 * are numbers or null; a gap in the data is a gap in the line, and a lone value is a dot.
 */
export function TrendLines({
  title,
  categories,
  series,
  format,
  axisFormat = format,
  axisLabel,
  categoryText = axisLabel,
  categoryLabel = 'Week',
  max: fixedMax,
  wholeNumbers = false,
  height = 200,
}) {
  const [hover, setHover] = useState(null)
  const [showTable, setShowTable] = useState(false)
  const id = useId()
  const [box, width] = useWidth(440)
  const pad = { top: 12, right: 12, bottom: 26, left: 44 }
  const plotW = width - pad.left - pad.right
  const plotH = height - pad.top - pad.bottom
  const values = series.flatMap((s) => s.values).filter((v) => v !== null)
  const max = fixedMax ?? axisMax(Math.max(0, ...values), wholeNumbers)
  const step = categories.length > 1 ? plotW / (categories.length - 1) : plotW
  const x = (i) => pad.left + i * step
  const y = (v) => pad.top + plotH - (v / max) * plotH
  const text = (v) => (v === null ? '–' : format(v))
  const every = Math.ceil(52 / step)

  const path = (list) => {
    let d = ''
    list.forEach((v, i) => {
      if (v !== null) d += `${i > 0 && list[i - 1] !== null ? 'L' : 'M'}${x(i).toFixed(1)},${y(v).toFixed(1)}`
    })
    return d
  }
  const lone = (list, i) => list[i] !== null && (list[i - 1] ?? null) === null && (list[i + 1] ?? null) === null

  function onMove(event) {
    const rect = event.currentTarget.getBoundingClientRect()
    const px = ((event.clientX - rect.left) / rect.width) * width
    setHover(Math.max(0, Math.min(categories.length - 1, Math.round((px - pad.left) / step))))
  }

  return (
    <figure ref={box} aria-labelledby={`${id}-title`} className="m-0">
      <figcaption className="mb-3 flex flex-wrap items-center justify-between gap-x-4 gap-y-1">
        <span id={`${id}-title`} className="font-semibold">
          {title}
        </span>
        <span className="flex flex-wrap items-center gap-4 text-sm text-ink-soft">
          {series.length > 1 &&
            series.map((s) => (
              <span key={s.name} className="flex items-center gap-1.5">
                <span aria-hidden="true" className="h-0.5 w-4 rounded-full" style={{ background: s.color }} />
                {s.name}
              </span>
            ))}
          <TableToggle title={title} showTable={showTable} onToggle={() => setShowTable(!showTable)} />
        </span>
      </figcaption>
      {showTable ? (
        <ValuesTable
          title={title}
          categoryLabel={categoryLabel}
          categories={categories.map(categoryText)}
          series={series.map((s) => ({ name: s.name, labels: s.values.map(text) }))}
        />
      ) : values.length === 0 ? (
        <p className="py-8 text-center text-sm text-ink-soft">Nothing in this period.</p>
      ) : (
        <div className="relative">
          <svg
            viewBox={`0 0 ${width} ${height}`}
            width={width}
            height={height}
            className="block max-w-full"
            role="img"
            aria-label={`${title}. Use "Show as table" for the values.`}
            onMouseMove={onMove}
            onMouseLeave={() => setHover(null)}
          >
            {axisTicks(max).map((t) => (
              <g key={t}>
                <line x1={pad.left} x2={width - pad.right} y1={y(t)} y2={y(t)} stroke="var(--line)" strokeWidth="1" />
                <text x={pad.left - 8} y={y(t)} dy="0.32em" textAnchor="end" fontSize="11" fill="var(--ink-soft)">
                  {axisFormat(t)}
                </text>
              </g>
            ))}
            {categories.map(
              (c, i) =>
                (categories.length - 1 - i) % every === 0 && (
                  <text
                    key={c}
                    x={x(i)}
                    y={height - 8}
                    textAnchor={i === categories.length - 1 ? 'end' : i === 0 ? 'start' : 'middle'}
                    fontSize="11"
                    fill="var(--ink-soft)"
                  >
                    {axisLabel(c)}
                  </text>
                ),
            )}
            <line
              x1={pad.left}
              x2={width - pad.right}
              y1={pad.top + plotH}
              y2={pad.top + plotH}
              stroke="var(--ink-soft)"
              strokeWidth="1"
            />
            {hover !== null && (
              <line
                x1={x(hover)}
                x2={x(hover)}
                y1={pad.top}
                y2={pad.top + plotH}
                stroke="var(--ink-soft)"
                strokeWidth="1"
              />
            )}
            {series.map((s) => (
              <g key={s.name}>
                <path
                  d={path(s.values)}
                  fill="none"
                  stroke={s.color}
                  strokeWidth="2"
                  strokeLinejoin="round"
                  strokeLinecap="round"
                />
                {s.values.map(
                  (v, i) =>
                    v !== null &&
                    (hover === i || lone(s.values, i)) && (
                      <circle
                        key={i}
                        cx={x(i)}
                        cy={y(v)}
                        r="4"
                        fill={s.color}
                        stroke="var(--surface)"
                        strokeWidth="2"
                      />
                    ),
                )}
              </g>
            ))}
          </svg>
          {hover !== null && (
            <div
              role="status"
              className="pointer-events-none absolute top-2 rounded-lg border border-line bg-surface px-3 py-2 text-sm shadow-md"
              style={
                hover < categories.length / 2
                  ? { left: `${((x(hover) + 12) / width) * 100}%` }
                  : { right: `${((width - x(hover) + 12) / width) * 100}%` }
              }
            >
              <p className="font-medium">{categoryText(categories[hover])}</p>
              {series.map((s) => (
                <p key={s.name} className="flex items-center justify-between gap-4">
                  <span className="flex items-center gap-1.5 text-ink-soft">
                    <span aria-hidden="true" className="h-0.5 w-3 rounded-full" style={{ background: s.color }} />
                    {s.name}
                  </span>
                  <span className="tabular-nums">{text(s.values[hover])}</span>
                </p>
              ))}
            </div>
          )}
        </div>
      )}
    </figure>
  )
}
