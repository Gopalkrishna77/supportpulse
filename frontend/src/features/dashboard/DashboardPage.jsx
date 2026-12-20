import { useQuery } from '@tanstack/react-query'
import { CircleCheck } from 'lucide-react'
import { Link } from 'react-router'

import { Alert, Badge, Card, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { describeAuditEvent, formatDateTime, roleLabel } from '../../lib/labels.js'
import { useOrganization } from '../../lib/reference.js'
import { percent } from '../analytics/figures.js'
import { can, useMe } from '../auth/session.js'
import { PRIORITIES, SLA_STATES } from '../tickets/labels.js'

export function DashboardPage() {
  const { data: me } = useMe()
  const firstName = me.user.fullName.split(' ')[0]

  return (
    <>
      <PageHeader title={`Welcome, ${firstName}`} description={`${me.organization.name} · ${roleLabel(me.role)}`} />
      <div className="space-y-6">
        <GettingStarted me={me} />
        <Queues />
        <div className="grid gap-6 lg:grid-cols-2">
          <NeedsAttention />
          {can(me, 'VIEW_ANALYTICS') && <LastWeeks />}
        </div>
        {can(me, 'VIEW_AUDIT_LOG') && <RecentActivity />}
      </div>
    </>
  )
}

/** Shown until the organisation is set up; it goes away once every step is done. */
function GettingStarted({ me }) {
  const organization = useOrganization()
  const members = useQuery({ queryKey: ['members'], queryFn: () => api('/api/v1/members') })
  if ([organization, members].some((q) => !q.isSuccess)) return null

  const settings = can(me, 'MANAGE_SETTINGS')
  const steps = [
    {
      done: Boolean(organization.data.profile.addressLine1),
      title: 'Add your company details',
      action: settings && { to: '/settings/organization', label: 'Add details' },
    },
    {
      done: members.data.totalItems > 1,
      title: 'Invite your team',
      action: can(me, 'MANAGE_TEAM') && { to: '/settings/team', label: 'Invite people' },
    },
  ]
  if (steps.every((s) => s.done)) return null

  return (
    <Card title="Getting started" description={`${steps.filter((s) => s.done).length} of ${steps.length} done`}>
      <ol className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3">
        {steps.map((s) => (
          <li key={s.title} className="flex gap-3">
            <CircleCheck
              aria-hidden="true"
              className={`mt-0.5 size-5 shrink-0 ${s.done ? 'text-good' : 'text-line'}`}
            />
            <div>
              <p className={s.done ? 'text-ink-soft line-through' : 'font-medium'}>
                {s.title}
                <span className="sr-only">{s.done ? ' (done)' : ''}</span>
              </p>
              {!s.done && s.action && (
                <Link to={s.action.to} className="text-sm font-medium text-brand underline">
                  {s.action.label}
                </Link>
              )}
            </div>
          </li>
        ))}
      </ol>
    </Card>
  )
}

function RecentActivity() {
  const events = useQuery({ queryKey: ['audit', 0, 5], queryFn: () => api('/api/v1/audit-events?size=5') })
  return (
    <Card
      title="Recent activity"
      actions={
        <Link to="/settings/audit" className="text-sm font-medium text-brand">
          Full audit log
        </Link>
      }
    >
      {events.isPending && <InlineLoader />}
      {events.isError && <Alert tone="error">{events.error.message}</Alert>}
      {events.isSuccess && (
        <ul className="divide-y divide-line">
          {events.data.items.map((e) => (
            <li key={e.id} className="flex flex-wrap justify-between gap-x-4 gap-y-1 py-2.5 first:pt-0 last:pb-0">
              <span>
                <strong className="font-medium">{e.actorName ?? 'SupportPulse'}</strong> {describeAuditEvent(e)}
              </span>
              <time dateTime={e.occurredAt} className="text-sm text-ink-soft">
                {formatDateTime(e.occurredAt)}
              </time>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

/** Open tickets that are overdue or nearly so, the most pressing first. */
function NeedsAttention() {
  const tickets = useQuery({
    queryKey: ['tickets', 'list', 'dashboard'],
    queryFn: () => api('/api/v1/tickets?queue=AT_RISK&sort=PRIORITY&size=5'),
    refetchInterval: 60_000,
  })
  return (
    <Card
      title="Needs attention"
      actions={
        tickets.data?.totalItems > 5 && (
          <Link to="/tickets?queue=AT_RISK" className="text-sm font-medium text-brand underline">
            All {tickets.data.totalItems}
          </Link>
        )
      }
    >
      {tickets.isPending && <InlineLoader />}
      {tickets.isError && <Alert tone="error">{tickets.error.message}</Alert>}
      {tickets.data?.items.length === 0 && (
        <p className="text-sm text-ink-soft">Nothing is overdue or due soon. Well done.</p>
      )}
      {tickets.data?.items.length > 0 && (
        <ul className="-my-1 divide-y divide-line text-sm">
          {tickets.data.items.map((t) => (
            <li key={t.id} className="flex flex-wrap items-start justify-between gap-x-3 gap-y-1 py-2.5">
              <span className="min-w-0">
                <Link to={`/tickets/${t.id}`} className="font-medium text-brand underline">
                  {t.subject}
                </Link>
                <span className="block text-ink-soft">
                  {t.assignee?.name ?? 'Unassigned'} · {PRIORITIES[t.priority].label}
                </span>
              </span>
              {t.sla && <Badge tone={SLA_STATES[t.sla].tone}>{SLA_STATES[t.sla].label}</Badge>}
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

/** Four figures from the analytics page, for the last four weeks. */
function LastWeeks() {
  const report = useQuery({ queryKey: ['analytics', '4', ''], queryFn: () => api('/api/v1/analytics?weeks=4') })
  const t = report.data?.totals
  const rated = t ? t.ratings.good + t.ratings.okay + t.ratings.poor : 0
  return (
    <Card
      title="Last 4 weeks"
      description={report.data?.ownTeamsOnly ? 'In your teams.' : undefined}
      actions={
        <Link to="/analytics?weeks=4" className="text-sm font-medium text-brand underline">
          See analytics
        </Link>
      }
    >
      {report.isPending && <InlineLoader />}
      {report.isError && <Alert tone="error">{report.error.message}</Alert>}
      {t && (
        <dl className="grid grid-cols-2 gap-x-4 gap-y-5 text-sm">
          {[
            ['Created', t.created, `${t.resolved} resolved`],
            [
              'First reply in time',
              percent(t.firstResponse.met, t.firstResponse.count),
              `${t.firstResponse.count} replies`,
            ],
            ['Resolved in time', percent(t.resolution.met, t.resolution.count), `${t.resolution.count} resolutions`],
            ['Rated good', percent(t.ratings.good, rated), `${rated} ${rated === 1 ? 'rating' : 'ratings'}`],
          ].map(([label, value, note]) => (
            <div key={label}>
              <dt className="text-ink-soft">{label}</dt>
              <dd className="mt-0.5 text-xl font-semibold">{value}</dd>
              <dd className="text-ink-soft">{note}</dd>
            </div>
          ))}
        </dl>
      )}
    </Card>
  )
}

/** How many tickets are waiting in each queue. */
function Queues() {
  const counts = useQuery({
    queryKey: ['tickets', 'queues'],
    queryFn: () => api('/api/v1/tickets/queues'),
    refetchInterval: 20_000,
  })
  if (!counts.data) return null
  const tiles = [
    ['MINE', 'Assigned to me', counts.data.mine],
    ['UNASSIGNED', 'Unassigned', counts.data.unassigned],
    ['AT_RISK', 'SLA at risk', counts.data.atRisk],
    ['OPEN', 'All open', counts.data.open],
  ]
  return (
    <dl className="grid gap-4 sm:grid-cols-2 lg:grid-cols-4">
      {tiles.map(([queue, label, value]) => (
        <div key={queue} className="rounded-xl border border-line bg-surface px-5 py-4">
          <dt className="text-sm text-ink-soft">{label}</dt>
          <dd className="mt-1 text-2xl font-semibold tabular-nums">
            <Link to={`/tickets?queue=${queue}`} className="underline-offset-4 hover:underline">
              {value}
              <span className="sr-only"> – open the queue</span>
            </Link>
          </dd>
        </div>
      ))}
    </dl>
  )
}
