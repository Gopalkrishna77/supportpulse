import { useQuery } from '@tanstack/react-query'

import { Alert, Badge, Card, InlineLoader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { formatMinutes, SLA_STATES, TIMERS } from './labels.js'

// The explanation is in the calendar's time zone; the due time above it is in the reader's.
const LOCAL_ZONE = Intl.DateTimeFormat().resolvedOptions().timeZone

const BAR_TONES = { good: 'bg-good', wait: 'bg-wait', bad: 'bg-bad', neutral: 'bg-brand' }

/**
 * The ticket's service-level timers: how much business time each has used, when it is due, and
 * every step of how that was worked out. Refreshes each minute and whenever the ticket changes.
 */
export function SlaCard({ t }) {
  const timers = useQuery({
    queryKey: ['tickets', 'sla', t.id, t.version],
    queryFn: () => api(`/api/v1/tickets/${t.id}/sla`),
    refetchInterval: 60_000,
    placeholderData: (previous) => previous,
  })
  return (
    <Card title="Service level">
      {timers.isPending && <InlineLoader />}
      {timers.isError && <Alert tone="error">{timers.error.message}</Alert>}
      {timers.data &&
        (timers.data.timers.length === 0 ? (
          <p className="text-sm text-ink-soft">No targets apply to this ticket’s priority.</p>
        ) : (
          <ul className="space-y-5">
            {timers.data.timers.map((timer) => (
              <Timer key={timer.kind} timer={timer} />
            ))}
          </ul>
        ))}
    </Card>
  )
}

function Timer({ timer }) {
  const state = SLA_STATES[timer.state]
  const used = timer.elapsedSeconds / 60
  const share = Math.min(100, Math.round((used / timer.targetMinutes) * 100))
  const name = TIMERS[timer.kind]
  return (
    <li className="text-sm">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <span className="font-medium">{name}</span>
        <Badge tone={state.tone}>{state.label}</Badge>
      </div>
      <div
        role="progressbar"
        aria-label={`${name}: business time used`}
        aria-valuemin={0}
        aria-valuemax={100}
        aria-valuenow={share}
        aria-valuetext={`${formatMinutes(used)} of ${formatMinutes(timer.targetMinutes)}`}
        className="mt-2 h-1.5 overflow-hidden rounded-full bg-ground"
      >
        <div className={`h-full rounded-full ${BAR_TONES[state.tone]}`} style={{ width: `${share}%` }} />
      </div>
      <p className="mt-1.5 text-ink-soft">
        {formatMinutes(used)} of {formatMinutes(timer.targetMinutes)}
        {timer.dueAt && (
          <>
            {' '}
            · due <time dateTime={timer.dueAt}>{formatDateTime(timer.dueAt)}</time>
            {timer.timeZone !== LOCAL_ZONE && ' your time'}
          </>
        )}
      </p>
      <details className="mt-1.5">
        <summary className="cursor-pointer text-brand underline">How this was worked out</summary>
        <ul className="mt-2 space-y-1 border-l-2 border-line pl-3 text-ink-soft">
          {timer.explanation.map((line, i) => (
            <li key={i}>{line}</li>
          ))}
        </ul>
      </details>
    </li>
  )
}
