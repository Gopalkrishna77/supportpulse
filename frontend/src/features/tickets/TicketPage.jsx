import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useParams } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import { Alert, Badge, Button, Card, InlineLoader, PageHeader, SelectField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { useMe } from '../auth/session.js'
import { Composer, ConversationCard, MergeCard } from './Conversation.jsx'
import { describeEvent, PRIORITIES, STATUS_HELP, STATUSES } from './labels.js'
import { SlaCard } from './SlaCard.jsx'
import { SuggestionsCard } from './Suggestions.jsx'
import { useStaff, useTeams } from './TicketsPage.jsx'

const CHANNELS = { AGENT: 'Added by an agent', PORTAL: 'Customer portal', EMAIL: 'Email' }

/** One ticket: what the customer asked, everything that has happened since, and its settings. */
export function TicketPage() {
  const { id } = useParams()
  const ticket = useQuery({
    queryKey: ['tickets', 'one', id],
    queryFn: () => api(`/api/v1/tickets/${id}`),
    refetchInterval: 20_000,
  })
  return (
    <>
      <BackLink to="/tickets">Tickets</BackLink>
      {ticket.isPending ? (
        <InlineLoader />
      ) : ticket.isError ? (
        <>
          <PageHeader title="Ticket" />
          <Alert tone="error">
            {ticket.error.status === 404 ? 'This ticket doesn’t exist.' : ticket.error.message}
          </Alert>
        </>
      ) : (
        <Detail t={ticket.data} />
      )}
    </>
  )
}

/** Saves a change, keeps the cache in step, and reloads when someone else got there first. */
function useTicketChange(t, path, method = 'PATCH') {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (body) => api(`/api/v1/tickets/${t.id}${path}`, { method, body: { version: t.version, ...body } }),
    onSuccess: (result) => {
      queryClient.setQueryData(['tickets', 'one', t.id], result)
      queryClient.invalidateQueries({ queryKey: ['tickets', 'list'] })
      queryClient.invalidateQueries({ queryKey: ['tickets', 'queues'] })
    },
    onError: (error) => {
      if (error instanceof ApiError && error.status === 409) {
        queryClient.invalidateQueries({ queryKey: ['tickets', 'one', t.id] })
      }
    },
  })
}

function Detail({ t }) {
  return (
    <>
      <PageHeader
        title={t.subject}
        description={
          <span className="inline-flex flex-wrap items-center gap-2">
            <span className="font-mono">{t.number}</span>
            <Badge tone={STATUSES[t.status].tone}>{STATUSES[t.status].label}</Badge>
            <Badge tone={PRIORITIES[t.priority].tone}>{PRIORITIES[t.priority].label} priority</Badge>
            <span>· {CHANNELS[t.channel]}</span>
          </span>
        }
      />
      {t.mergedInto ? (
        <Alert className="mb-6">
          Merged into <Link to={`/tickets/${t.mergedInto.id}`}>{t.mergedInto.name}</Link>. Its conversation continues
          there.
        </Alert>
      ) : (
        t.status === 'CLOSED' && (
          <Alert className="mb-6">This ticket is closed. If the customer writes again, a new ticket starts.</Alert>
        )
      )}
      {t.followUpOf && (
        <Alert className="mb-6">
          Follows <Link to={`/tickets/${t.followUpOf.id}`}>{t.followUpOf.name}</Link>, which was closed when the
          customer wrote again.
        </Alert>
      )}
      {t.followUps?.length > 0 && (
        <Alert className="mb-6">
          The customer wrote again after this was closed:{' '}
          {t.followUps.map((f, i) => (
            <span key={f.id}>
              {i > 0 && ', '}
              <Link to={`/tickets/${f.id}`}>{f.name}</Link>
            </span>
          ))}
          .
        </Alert>
      )}
      {t.mergedFrom.length > 0 && (
        <Alert className="mb-6">
          Includes the conversation of{' '}
          {t.mergedFrom.map((m, i) => (
            <span key={m.id}>
              {i > 0 && ', '}
              <Link to={`/tickets/${m.id}`}>{m.name}</Link>
            </span>
          ))}
          , merged into this ticket.
        </Alert>
      )}
      <div className="grid gap-6 lg:grid-cols-[minmax(0,1fr)_20rem]">
        <div className="space-y-6">
          <ConversationCard t={t} />
          <Composer key={`composer-${t.id}`} t={t} />
          <Card title="History" description="Everything that has happened to this ticket. It can’t be changed.">
            <ol className="space-y-3 text-sm">
              {t.events.map((e) => (
                <li key={e.id} className="flex flex-wrap justify-between gap-x-4">
                  <span>
                    <strong className="font-medium">{e.actor ?? 'SupportPulse'}</strong> {describeEvent(e)}
                  </span>
                  <time dateTime={e.at} className="text-ink-soft">
                    {formatDateTime(e.at)}
                  </time>
                </li>
              ))}
            </ol>
          </Card>
        </div>
        <div className="space-y-6">
          <SuggestionsCard t={t} />
          <SlaCard t={t} />
          <Assignment key={`assign-${t.version}`} t={t} />
          <Properties key={t.version} t={t} />
          <RequesterCard t={t} />
          <MergeCard t={t} />
        </div>
      </div>
    </>
  )
}

function Assignment({ t }) {
  const { data: me } = useMe()
  const staff = useStaff()
  const assign = useTicketChange(t, '/assignments', 'POST')
  const [choice, setChoice] = useState(t.assignee?.id ?? '')
  const inTeam = (staff.data ?? []).filter((s) => !t.team || s.teamIds.includes(t.team.id))
  return (
    <Card title="Assigned to">
      <p className="text-sm">
        {t.assignee ? <strong className="font-medium">{t.assignee.name}</strong> : 'Nobody yet'}
        {t.assigneeAway && (
          <>
            {' '}
            <Badge tone="wait">Away</Badge>
          </>
        )}
        {t.team && <span className="block text-ink-soft">in {t.team.name}</span>}
      </p>
      {assign.isError && (
        <Alert tone="error" className="mt-3">
          {assign.error.message}
        </Alert>
      )}
      <div className="mt-3 flex flex-wrap gap-2">
        {t.canTake && (
          <Button loading={assign.isPending} onClick={() => assign.mutate({ assigneeId: me.user.id })}>
            Take it
          </Button>
        )}
        {t.canHandBack && (
          <Button variant="secondary" loading={assign.isPending} onClick={() => assign.mutate({ assigneeId: null })}>
            Hand back
          </Button>
        )}
      </div>
      {t.canAssign && (
        <form
          className="mt-3 flex items-end gap-2"
          onSubmit={(e) => {
            e.preventDefault()
            assign.mutate({ assigneeId: choice || null })
          }}
        >
          <SelectField
            label="Assign to"
            value={choice}
            onChange={(e) => setChoice(e.target.value)}
            className="min-w-0 flex-1"
          >
            <option value="">Nobody</option>
            {inTeam.map((s) => (
              <option key={s.userId} value={s.userId}>
                {s.fullName} ({s.openTickets ?? 0} open{s.away ? ', away' : ''})
              </option>
            ))}
          </SelectField>
          <Button type="submit" variant="secondary" loading={assign.isPending}>
            Assign
          </Button>
        </form>
      )}
    </Card>
  )
}

function Properties({ t }) {
  const teams = useTeams()
  const categories = useQuery({ queryKey: ['categories'], queryFn: () => api('/api/v1/categories') })
  const save = useTicketChange(t, '')
  const [form, setForm] = useState({
    status: t.status,
    priority: t.priority,
    categoryId: t.category?.id ?? '',
    teamId: t.team?.id ?? '',
    tags: t.tags.join(', '),
  })
  const tagList = (text) =>
    text
      .split(',')
      .map((s) => s.trim())
      .filter(Boolean)
  const fieldError = (name) => save.error?.fieldErrors?.find((f) => f.field === name)?.message
  const set = (name) => (e) => setForm({ ...form, [name]: e.target.value })

  if (!t.canWork) {
    return (
      <Card title="Details">
        <dl className="grid gap-2 text-sm">
          <Row label="Category">{t.category?.name ?? '—'}</Row>
          <Row label="Team">{t.team?.name ?? '—'}</Row>
          <Row label="Tags">{t.tags.length ? t.tags.map((g) => `#${g}`).join(' ') : '—'}</Row>
        </dl>
      </Card>
    )
  }

  function submit(e) {
    e.preventDefault()
    const body = {}
    if (form.status !== t.status) body.status = form.status
    if (form.priority !== t.priority) body.priority = form.priority
    if (form.categoryId && form.categoryId !== (t.category?.id ?? '')) body.categoryId = form.categoryId
    if (form.teamId && form.teamId !== (t.team?.id ?? '')) body.teamId = form.teamId
    if (tagList(form.tags).join(',') !== t.tags.join(',')) body.tags = tagList(form.tags)
    if (Object.keys(body).length > 0) save.mutate(body)
  }

  return (
    <Card title="Details">
      <form onSubmit={submit} noValidate className="grid gap-4">
        {save.isError && !(save.error.fieldErrors?.length > 0) && <Alert tone="error">{save.error.message}</Alert>}
        <SelectField
          label="Status"
          value={form.status}
          error={fieldError('status')}
          hint={STATUS_HELP[form.status]}
          onChange={set('status')}
        >
          {[t.status, ...t.nextStatuses].map((s) => (
            <option key={s} value={s}>
              {STATUSES[s].label}
            </option>
          ))}
        </SelectField>
        <SelectField label="Priority" value={form.priority} onChange={set('priority')}>
          {Object.entries(PRIORITIES).map(([v, p]) => (
            <option key={v} value={v}>
              {p.label}
            </option>
          ))}
        </SelectField>
        <SelectField
          label="Category"
          value={form.categoryId}
          error={fieldError('categoryId')}
          onChange={set('categoryId')}
        >
          {!t.category && <option value="">None</option>}
          {(categories.data?.categories ?? [])
            .filter((c) => !c.archived || c.id === t.category?.id)
            .map((c) => (
              <option key={c.id} value={c.id}>
                {c.name}
              </option>
            ))}
        </SelectField>
        <SelectField label="Team" value={form.teamId} error={fieldError('teamId')} onChange={set('teamId')}>
          {!t.team && <option value="">None</option>}
          {(teams.data?.teams ?? [])
            .filter((g) => !g.archived || g.id === t.team?.id)
            .map((g) => (
              <option key={g.id} value={g.id}>
                {g.name}
              </option>
            ))}
        </SelectField>
        <TextField
          label="Tags"
          hint="Separate tags with commas"
          value={form.tags}
          error={fieldError('tags')}
          onChange={set('tags')}
        />
        <div>
          <Button type="submit" loading={save.isPending}>
            Save changes
          </Button>
        </div>
      </form>
    </Card>
  )
}

function RequesterCard({ t }) {
  const r = t.requester
  return (
    <Card title="Customer">
      <p className="text-sm">
        <Link to={`/customers/contacts/${r.id}`} className="font-medium text-brand underline">
          {r.name}
        </Link>
        <span className="block text-ink-soft">{r.email}</span>
        {r.companyId && (
          <Link to={`/customers/companies/${r.companyId}`} className="text-brand underline">
            {r.companyName}
          </Link>
        )}
      </p>
      {t.satisfaction && (
        <p className="mt-4 text-sm">
          <span className="font-semibold">Their rating:</span>{' '}
          <Badge tone={t.satisfaction.score === 'GOOD' ? 'good' : t.satisfaction.score === 'POOR' ? 'bad' : 'neutral'}>
            {{ GOOD: 'Good', OKAY: 'Okay', POOR: 'Poor' }[t.satisfaction.score]}
          </Badge>
          {t.satisfaction.comment && <span className="block text-ink-soft">“{t.satisfaction.comment}”</span>}
        </p>
      )}
      {t.otherTickets.length > 0 && (
        <>
          <h3 className="mt-4 mb-2 text-sm font-semibold">Their other tickets</h3>
          <ul className="space-y-2 text-sm">
            {t.otherTickets.map((o) => (
              <li key={o.id}>
                <Link to={`/tickets/${o.id}`} className="text-brand underline">
                  {o.subject}
                </Link>
                <span className="block text-xs text-ink-soft">
                  <span className="font-mono">{o.number}</span> · {STATUSES[o.status].label}
                </span>
              </li>
            ))}
          </ul>
        </>
      )}
    </Card>
  )
}

function Row({ label, children }) {
  return (
    <div className="flex justify-between gap-3">
      <dt className="text-ink-soft">{label}</dt>
      <dd className="text-right">{children}</dd>
    </div>
  )
}
