import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Download } from 'lucide-react'
import { Link, useSearchParams } from 'react-router'

import { GroupedColumns, HorizontalBars, TrendLines } from '../../components/charts.jsx'
import { Alert, Card, InlineLoader, PageHeader, SelectField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { DEFINITIONS, hoursText, percent, shareText, weekLabel, weekShort } from './figures.js'

const PERIODS = [
  ['4', 'Last 4 weeks'],
  ['12', 'Last 12 weeks'],
  ['26', 'Last 26 weeks'],
]

/** How support is doing, by week. Every figure says what it counts; none is about one person. */
export function AnalyticsPage() {
  const [params, setParams] = useSearchParams()
  const weeks = PERIODS.some(([v]) => v === params.get('weeks')) ? params.get('weeks') : '12'
  const team = params.get('team') ?? ''
  const query = new URLSearchParams({ weeks, ...(team && { team }) }).toString()
  const report = useQuery({
    queryKey: ['analytics', weeks, team],
    queryFn: () => api(`/api/v1/analytics?${query}`),
    placeholderData: keepPreviousData,
  })
  const set = (name) => (e) => {
    const next = new URLSearchParams(params)
    if (e.target.value) next.set(name, e.target.value)
    else next.delete(name)
    setParams(next, { replace: true })
  }
  const r = report.data
  return (
    <>
      <PageHeader
        title="Analytics"
        description="Volume, speed, service levels and satisfaction. Figures are per team, never per person."
      />
      <div className="mb-6 flex flex-wrap items-end gap-4">
        <SelectField label="Period" value={weeks} onChange={set('weeks')} className="w-44">
          {PERIODS.map(([value, label]) => (
            <option key={value} value={value}>
              {label}
            </option>
          ))}
        </SelectField>
        <SelectField label="Team" value={team} onChange={set('team')} className="w-52">
          <option value="">{r?.ownTeamsOnly ? 'All my teams' : 'All teams'}</option>
          {(r?.teams ?? []).map((g) => (
            <option key={g.id} value={g.id}>
              {g.name}
            </option>
          ))}
        </SelectField>
        <div className="flex flex-wrap gap-2 sm:ml-auto">
          <Export href={`/api/v1/analytics/weeks.csv?${query}`}>Weeks as CSV</Export>
          <Export href={`/api/v1/analytics/tickets.csv?${query}`}>Tickets as CSV</Export>
        </div>
      </div>
      {report.isPending && <InlineLoader />}
      {report.isError && <Alert tone="error">{report.error.message}</Alert>}
      {r && <Report r={r} busy={report.isPlaceholderData} />}
    </>
  )
}

function Export({ href, children }) {
  return (
    <a
      href={href}
      className="inline-flex min-h-11 items-center gap-2 rounded-lg border border-line bg-surface px-4 text-sm font-medium hover:bg-ground"
    >
      <Download aria-hidden="true" className="size-4" /> {children}
    </a>
  )
}

function Report({ r, busy }) {
  const t = r.totals
  const rated = t.ratings.good + t.ratings.okay + t.ratings.poor
  const weeks = r.byWeek.map((w) => w.start)
  const columns = (name, color, key) => ({
    name,
    color,
    values: r.byWeek.map((w) => w[key]),
    labels: r.byWeek.map((w) => String(w[key])),
  })
  const line = (name, color, value) => ({ name, color, values: r.byWeek.map(value) })
  const partial = new Set(r.byWeek.filter((w) => w.partial).map((w) => w.start))
  const label = (iso) => `Week of ${weekLabel(iso)}${partial.has(iso) ? ' (so far)' : ''}`
  return (
    <div className={`space-y-6 ${busy ? 'opacity-60' : ''}`} aria-busy={busy || undefined}>
      <section aria-label="Summary" className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
        <Stat label="Created" value={t.created} note={`${t.resolved} resolved`} define="created" />
        <Stat
          label="Open now"
          value={t.backlogNow}
          note={
            t.overdueNow === 0 ? (
              'None overdue'
            ) : (
              <Link to="/tickets?queue=AT_RISK" className="text-brand underline">
                {t.overdueNow} overdue
              </Link>
            )
          }
          define="backlog"
        />
        <Stat
          label="First reply in time"
          value={percent(t.firstResponse.met, t.firstResponse.count)}
          note={shareText(t.firstResponse.met, t.firstResponse.count, 'replies')}
          define="compliance"
        />
        <Stat
          label="Resolved in time"
          value={percent(t.resolution.met, t.resolution.count)}
          note={shareText(t.resolution.met, t.resolution.count, 'resolutions')}
          define="compliance"
        />
        <Stat
          label="Typical first reply"
          value={hoursText(t.firstResponse.medianHours)}
          note={t.firstResponse.count > 0 && `9 in 10 within ${hoursText(t.firstResponse.p90Hours)}`}
          define="times"
        />
        <Stat
          label="Typical resolution"
          value={hoursText(t.resolution.medianHours)}
          note={t.resolution.count > 0 && `9 in 10 within ${hoursText(t.resolution.p90Hours)}`}
          define="times"
        />
        <Stat
          label="Reopened"
          value={percent(t.reopened.reopened, t.reopened.resolved)}
          note={shareText(t.reopened.reopened, t.reopened.resolved, 'resolved tickets')}
          define="reopened"
        />
        <Stat
          label="Rated good"
          value={percent(t.ratings.good, rated)}
          note={shareText(t.ratings.good, rated, 'ratings')}
          define="satisfaction"
        />
      </section>

      <Card>
        <GroupedColumns
          title="Created and resolved each week"
          categories={weeks}
          categoryLabel="Week"
          categoryText={label}
          axisLabel={weekShort}
          format={{ axis: String }}
          wholeNumbers
          series={[
            columns('Created', 'var(--series-1)', 'created'),
            columns('Resolved', 'var(--series-2)', 'resolved'),
          ]}
        />
      </Card>
      <div className="grid gap-6 lg:grid-cols-2">
        <Card>
          <TrendLines
            title="Open at the end of each week"
            categories={weeks}
            categoryText={label}
            axisLabel={weekShort}
            format={String}
            wholeNumbers
            series={[line('Open tickets', 'var(--series-1)', (w) => w.backlog)]}
          />
        </Card>
        <Card>
          <TrendLines
            title="In time each week"
            categories={weeks}
            categoryText={label}
            axisLabel={weekShort}
            format={(v) => `${Math.round(v)}%`}
            max={100}
            series={[
              line('First reply', 'var(--series-1)', (w) => ratio(w.firstResponse)),
              line('Resolution', 'var(--series-2)', (w) => ratio(w.resolution)),
            ]}
          />
        </Card>
        <Card>
          <TrendLines
            title="Typical first reply, business hours"
            categories={weeks}
            categoryText={label}
            axisLabel={weekShort}
            format={hoursText}
            axisFormat={(v) => `${v} h`}
            series={[line('Median', 'var(--series-1)', (w) => w.firstResponse.medianHours)]}
          />
        </Card>
        <Card>
          <TrendLines
            title="Typical resolution, business hours"
            categories={weeks}
            categoryText={label}
            axisLabel={weekShort}
            format={hoursText}
            axisFormat={(v) => `${v} h`}
            series={[line('Median', 'var(--series-1)', (w) => w.resolution.medianHours)]}
          />
        </Card>
        <Card>
          {r.categories.length === 0 ? (
            <Empty title="Created by category" />
          ) : (
            <HorizontalBars
              title="Created by category"
              labelWidth="9.5rem"
              rows={r.categories.map((c) => ({
                label: c.name,
                value: c.created,
                display:
                  c.medianResolutionHours === null
                    ? String(c.created)
                    : `${c.created} · ${hoursText(c.medianResolutionHours)}`,
              }))}
              note="After each number: the typical time to resolve, in business hours."
            />
          )}
        </Card>
        <Card>
          {rated === 0 ? (
            <Empty title="Customer ratings" />
          ) : (
            <HorizontalBars
              title="Customer ratings"
              labelWidth="4.5rem"
              rows={[
                ['Good', t.ratings.good],
                ['Okay', t.ratings.okay],
                ['Poor', t.ratings.poor],
              ].map(([name, value]) => ({ label: name, value, display: `${value} (${percent(value, rated)})` }))}
            />
          )}
        </Card>
      </div>
      <Definitions r={r} />
    </div>
  )
}

const ratio = (timing) => (timing.count === 0 ? null : (timing.met / timing.count) * 100)

function Empty({ title }) {
  return (
    <>
      <p className="font-semibold">{title}</p>
      <p className="mt-2 text-sm text-ink-soft">Nothing in this period.</p>
    </>
  )
}

function Stat({ label, value, note, define }) {
  return (
    <div className="rounded-xl border border-line bg-surface px-5 py-4">
      <p className="text-sm text-ink-soft">{label}</p>
      <p className="mt-1 text-2xl font-semibold">{value}</p>
      {note && <p className="mt-0.5 text-sm text-ink-soft">{note}</p>}
      <details className="mt-2 text-sm">
        <summary className="cursor-pointer text-brand underline">
          What this counts<span className="sr-only">: {label}</span>
        </summary>
        <p className="mt-1 text-ink-soft">{DEFINITIONS[define].text}</p>
      </details>
    </div>
  )
}

function Definitions({ r }) {
  return (
    <Card
      title="How these are counted"
      description={`Weeks start on Monday in your organisation’s time zone (${r.timeZone}). The current week is still running.`}
    >
      <dl className="space-y-3 text-sm">
        {Object.values(DEFINITIONS).map((d) => (
          <div key={d.name}>
            <dt className="font-medium">{d.name}</dt>
            <dd className="text-ink-soft">{d.text}</dd>
          </div>
        ))}
      </dl>
    </Card>
  )
}
