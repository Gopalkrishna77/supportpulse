import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Inbox } from 'lucide-react'
import { useState } from 'react'
import { Link } from 'react-router'

import {
  Alert,
  Badge,
  Button,
  Card,
  EmptyState,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { useTeams } from '../tickets/TicketsPage.jsx'

/** What became of an email, as words and a badge tone. */
export const RESULTS = {
  NEW_TICKET: { label: 'New ticket', tone: 'good' },
  ADDED: { label: 'Added to ticket', tone: 'good' },
  FOLLOW_UP: { label: 'Follow-up ticket', tone: 'good' },
  AUTO_REPLY: { label: 'Automatic reply', tone: 'neutral' },
  IGNORED: { label: 'Ignored', tone: 'neutral' },
  RATE_LIMITED: { label: 'Too many', tone: 'wait' },
}

/** Email in: try it with the simulated inbox, see what arrived, and connect a real provider. */
export function IncomingEmailPage() {
  const inbound = useQuery({ queryKey: ['inbound'], queryFn: () => api('/api/v1/inbound') })
  return (
    <>
      <PageHeader
        title="Incoming email"
        description="Emails from customers become tickets, or join the ticket they answer."
      />
      {inbound.isPending && <InlineLoader />}
      {inbound.isError && <Alert tone="error">{inbound.error.message}</Alert>}
      {inbound.data && (
        <div className="space-y-6">
          <SimulatedInbox />
          <Received emails={inbound.data.emails} />
          <Routing defaultTeamId={inbound.data.defaultTeamId} />
          <Webhook data={inbound.data} />
        </div>
      )}
    </>
  )
}

const EMPTY = { fromName: '', fromEmail: '', subject: '', text: '', keepNumberInSubject: true, automatic: false }

/** Writes an email as a customer would. It is signed and checked exactly like a real one. */
function SimulatedInbox() {
  const queryClient = useQueryClient()
  const [form, setForm] = useState(EMPTY)
  const [ticketId, setTicketId] = useState('')
  const tickets = useQuery({
    queryKey: ['tickets', 'list', 'simulated-inbox'],
    queryFn: () => api('/api/v1/tickets?queue=ALL&size=100'),
  })
  const send = useMutation({
    mutationFn: (body) => api('/api/v1/inbound/simulate', { method: 'POST', body }),
    onSuccess: () => {
      queryClient.invalidateQueries({ queryKey: ['inbound'] })
      queryClient.invalidateQueries({ queryKey: ['tickets'] })
    },
  })
  const set = (field) => (e) =>
    setForm((f) => ({ ...f, [field]: e.target.type === 'checkbox' ? e.target.checked : e.target.value }))
  const fieldError = (field) =>
    send.error instanceof ApiError ? send.error.fieldErrors.find((f) => f.field === field)?.message : undefined
  const body = { ...form, replyToTicketId: ticketId || null }

  function chooseTicket(e) {
    const id = e.target.value
    setTicketId(id)
    const name = tickets.data?.items.find((t) => t.id === id)?.requester.name
    if (name) setForm((f) => ({ ...f, fromName: name, fromEmail: '' }))
    if (!id) return
    // The requester's own address: only they can join the ticket.
    api(`/api/v1/tickets/${id}`)
      .then((t) => setForm((f) => ({ ...f, fromEmail: t.requester.email })))
      .catch(() => {})
  }

  return (
    <Card
      title="Simulated inbox"
      description="Write an email as a customer would. It’s signed and goes through the same checks as a real one."
    >
      <form
        noValidate
        className="space-y-4"
        onSubmit={(e) => {
          e.preventDefault()
          send.mutate(body)
        }}
      >
        {send.isError && !send.error.fieldErrors?.length && <Alert tone="error">{send.error.message}</Alert>}
        {send.data && (
          <Alert tone="success">
            <strong className="font-semibold">
              {send.data.duplicate ? 'Duplicate' : (RESULTS[send.data.result]?.label ?? send.data.result)}.
            </strong>{' '}
            {send.data.detail}{' '}
            {send.data.ticketId && <Link to={`/tickets/${send.data.ticketId}`}>Open {send.data.ticketNumber}</Link>}
          </Alert>
        )}
        <SelectField label="Is it a reply?" value={ticketId} onChange={chooseTicket}>
          <option value="">No, a new email</option>
          {tickets.data?.items.map((t) => (
            <option key={t.id} value={t.id}>
              {t.number} · {t.subject} ({t.requester.name})
            </option>
          ))}
        </SelectField>
        <div className="grid gap-4 sm:grid-cols-2">
          <TextField label="Sender’s name" value={form.fromName} maxLength={100} onChange={set('fromName')} />
          <TextField
            label="Sender’s email address"
            type="email"
            value={form.fromEmail}
            maxLength={254}
            error={fieldError('fromEmail')}
            onChange={set('fromEmail')}
          />
        </div>
        <TextField
          label="Subject"
          hint={ticketId ? 'Leave empty to answer with the ticket’s own subject.' : undefined}
          value={form.subject}
          maxLength={200}
          error={fieldError('subject')}
          onChange={set('subject')}
        />
        <TextAreaField label="Message" value={form.text} error={fieldError('text')} onChange={set('text')} />
        <div className="space-y-2 text-sm">
          {ticketId && !form.subject && (
            <label className="flex items-center gap-2">
              <input type="checkbox" checked={form.keepNumberInSubject} onChange={set('keepNumberInSubject')} />
              Keep the ticket number in the subject
            </label>
          )}
          <label className="flex items-center gap-2">
            <input type="checkbox" checked={form.automatic} onChange={set('automatic')} />
            It’s an automatic reply, such as out of office
          </label>
        </div>
        <div className="flex flex-wrap gap-2">
          <Button type="submit" loading={send.isPending}>
            Send email
          </Button>
          {send.data && (
            <Button
              variant="secondary"
              disabled={send.isPending}
              onClick={() => send.mutate({ ...body, resendMessageId: send.data.messageId })}
            >
              Deliver the same email again
            </Button>
          )}
        </div>
      </form>
    </Card>
  )
}

function Received({ emails }) {
  return (
    <Card title="Received" description="The latest 50 emails and what became of each.">
      {emails.length === 0 ? (
        <EmptyState icon={Inbox} title="No emails yet">
          Send one from the simulated inbox, or connect your provider below.
        </EmptyState>
      ) : (
        <ul className="-my-1 divide-y divide-line">
          {emails.map((e) => {
            const result = RESULTS[e.result] ?? { label: e.result, tone: 'neutral' }
            return (
              <li key={e.id} className="flex flex-wrap items-start justify-between gap-3 py-3 text-sm">
                <span className="w-full min-w-0 sm:w-auto sm:flex-1">
                  <span className="font-medium break-words">{e.subject || '(no subject)'}</span>
                  <span className="block break-words text-ink-soft">
                    {e.fromName ? `${e.fromName}, ` : ''}
                    {e.fromAddress} · <time dateTime={e.receivedAt}>{formatDateTime(e.receivedAt)}</time>
                    {e.source === 'SIMULATED' && ' · simulated'}
                  </span>
                  {e.detail && <span className="block text-ink-soft">{e.detail}</span>}
                </span>
                <span className="flex items-center gap-3">
                  {e.ticketId && (
                    <Link to={`/tickets/${e.ticketId}`} className="font-mono text-brand underline">
                      {e.ticketNumber}
                    </Link>
                  )}
                  <Badge tone={result.tone}>{result.label}</Badge>
                </span>
              </li>
            )
          })}
        </ul>
      )}
    </Card>
  )
}

function Routing({ defaultTeamId }) {
  const queryClient = useQueryClient()
  const teams = useTeams()
  const save = useMutation({
    mutationFn: (teamId) => api('/api/v1/inbound', { method: 'PUT', body: { defaultTeamId: teamId || null } }),
    onSuccess: (data) => queryClient.setQueryData(['inbound'], data),
  })
  return (
    <Card title="New tickets from email" description="The team’s assignment rule then picks who answers.">
      {save.isError && (
        <Alert tone="error" className="mb-4">
          {save.error.message}
        </Alert>
      )}
      <SelectField
        label="Go to"
        className="sm:w-1/2"
        value={defaultTeamId ?? ''}
        disabled={save.isPending}
        onChange={(e) => save.mutate(e.target.value)}
      >
        <option value="">No team</option>
        {(teams.data?.teams ?? [])
          .filter((t) => !t.archived)
          .map((t) => (
            <option key={t.id} value={t.id}>
              {t.name}
            </option>
          ))}
      </SelectField>
    </Card>
  )
}

function Webhook({ data }) {
  const queryClient = useQueryClient()
  const [shown, setShown] = useState(false)
  const [confirming, setConfirming] = useState(false)
  const rotate = useMutation({
    mutationFn: () => api('/api/v1/inbound/secret', { method: 'POST' }),
    onSuccess: (next) => {
      queryClient.setQueryData(['inbound'], next)
      setConfirming(false)
      setShown(true)
    },
  })
  return (
    <Card
      title="Connect an email provider"
      description="Forward your support address to the provider, and have it post each email here, signed with the secret."
    >
      {rotate.isError && (
        <Alert tone="error" className="mb-4">
          {rotate.error.message}
        </Alert>
      )}
      <dl className="space-y-4 text-sm">
        <div>
          <dt className="font-medium">Webhook address</dt>
          <dd className="mt-1 font-mono break-all text-ink-soft">{data.webhookUrl}</dd>
        </div>
        <div>
          <dt className="font-medium">Signing secret</dt>
          <dd className="mt-1 flex flex-wrap items-center gap-3">
            <span className="font-mono break-all text-ink-soft">{shown ? data.secret : 'Hidden'}</span>
            <Button variant="secondary" onClick={() => setShown(!shown)}>
              {shown ? 'Hide secret' : 'Show secret'}
            </Button>
          </dd>
        </div>
      </dl>
      <div className="mt-4 border-t border-line pt-4">
        {confirming ? (
          <div className="flex flex-wrap items-center gap-2 text-sm">
            <p className="w-full">The old secret stops working at once. Update your provider straight after.</p>
            <Button variant="danger" loading={rotate.isPending} onClick={() => rotate.mutate()}>
              Replace it now
            </Button>
            <Button variant="secondary" onClick={() => setConfirming(false)}>
              Cancel
            </Button>
          </div>
        ) : (
          <Button variant="secondary" onClick={() => setConfirming(true)}>
            Replace the secret
          </Button>
        )}
      </div>
    </Card>
  )
}
