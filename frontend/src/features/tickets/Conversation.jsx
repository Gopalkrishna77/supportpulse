import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Lock, Paperclip } from 'lucide-react'
import { useDeferredValue, useRef, useState } from 'react'
import { Link } from 'react-router'

import { Alert, Badge, Button, Card, SelectField, TextAreaField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { useMe } from '../auth/session.js'
import { STATUSES } from './labels.js'
import { ArticlesForReply } from './Suggestions.jsx'

const MAX_FILE = 5 * 1024 * 1024
const MAX_TOTAL = 20 * 1024 * 1024

export function fileSize(bytes) {
  if (bytes < 1024) return `${bytes} B`
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`
}

const DELIVERY = {
  CAPTURED: 'kept in Sent emails, not really sent (demo)',
  PENDING: 'waiting to be sent',
  SENT: 'sent',
  FAILED: 'couldn’t be sent',
}

/** Fills {{customer.firstName}} and friends from the ticket. Unknown placeholders stay as they are. */
export function fillPlaceholders(text, t, me) {
  const first = (name) => (name ?? '').split(' ')[0]
  const values = {
    'customer.firstName': first(t.requester.name),
    'customer.name': t.requester.name,
    'company.name': t.requester.companyName ?? '',
    'agent.firstName': first(me.user.fullName),
    'agent.name': me.user.fullName,
    'ticket.number': t.number,
    'ticket.subject': t.subject,
  }
  return text.replace(/\{\{\s*([\w.]+)\s*\}\}/g, (match, key) => (key in values ? values[key] : match))
}

/** The whole conversation, oldest first, including tickets merged into this one. */
export function ConversationCard({ t, filesAt = `/api/v1/tickets/${t.id}/attachments`, forCustomer = false }) {
  return (
    <Card
      title="Conversation"
      description={
        forCustomer ? 'Everything you and our team have written.' : 'Internal notes are only ever shown to your team.'
      }
    >
      <ol className="space-y-4">
        {t.conversation.map((m) => (
          <Message key={m.id} m={m} filesAt={filesAt} forCustomer={forCustomer} />
        ))}
      </ol>
    </Card>
  )
}

function Message({ m, filesAt, forCustomer }) {
  if (m.authorKind === 'SYSTEM') {
    return (
      <li className="rounded-lg border border-dashed border-line px-4 py-2 text-sm text-ink-soft">
        <span className="font-medium text-ink">SupportPulse</span> · {formatDateTime(m.at)}{' '}
        {m.visibility === 'INTERNAL' && (
          <Badge>
            <Lock aria-hidden="true" className="mr-1 size-3" />
            Internal
          </Badge>
        )}{' '}
        {m.fromTicket && <FromTicket from={m.fromTicket} />}
        <p className="mt-1 break-words whitespace-pre-wrap">{m.body}</p>
      </li>
    )
  }
  const internal = m.visibility === 'INTERNAL'
  const agent = m.authorKind === 'AGENT'
  const style = internal ? 'border-wait/40 bg-wait/10' : agent ? 'border-brand/30 bg-brand/5' : 'border-line bg-surface'
  return (
    <li className={`rounded-lg border px-4 py-3 ${style}`}>
      <p className="flex flex-wrap items-center gap-x-2 gap-y-1 text-sm">
        <strong className="font-medium">{forCustomer && m.authorKind === 'CUSTOMER' ? 'You' : m.authorName}</strong>{' '}
        <span className="text-ink-soft">
          {internal ? 'added an internal note' : agent ? 'replied' : m.kind === 'OPENING' ? 'wrote' : 'replied'}
          {m.viaEmail && ' by email'}
        </span>{' '}
        {internal && (
          <Badge>
            <Lock aria-hidden="true" className="mr-1 size-3" />
            Internal
          </Badge>
        )}
        {m.fromTicket && !forCustomer && <FromTicket from={m.fromTicket} />}
        <time dateTime={m.at} className="ml-auto text-ink-soft">
          {formatDateTime(m.at)}
        </time>
      </p>
      <p className="mt-2 text-sm whitespace-pre-wrap">{m.body}</p>
      {m.files.length > 0 && (
        <ul className="mt-3 flex flex-wrap gap-2 text-sm">
          {m.files.map((f) => (
            <li key={f.id}>
              <a
                href={`${filesAt}/${f.id}`}
                className="inline-flex items-center gap-1.5 rounded-full border border-line bg-surface px-3 py-1 text-brand underline"
              >
                <Paperclip aria-hidden="true" className="size-3.5" />
                {f.name} <span className="text-ink-soft no-underline">({fileSize(f.sizeBytes)})</span>
              </a>
            </li>
          ))}
        </ul>
      )}
      {m.delivery && (
        <p className={`mt-2 text-xs ${m.delivery.status === 'FAILED' ? 'font-medium text-bad' : 'text-ink-soft'}`}>
          Emailed to {m.delivery.to}: {DELIVERY[m.delivery.status] ?? m.delivery.status}
          {m.delivery.status === 'FAILED' &&
            ` after ${m.delivery.attempts} ${m.delivery.attempts === 1 ? 'try' : 'tries'}${m.delivery.lastError ? ` (${m.delivery.lastError})` : ''}`}
          {m.delivery.status === 'PENDING' && m.delivery.attempts > 0 && `, tried ${m.delivery.attempts} times so far`}
        </p>
      )}
    </li>
  )
}

function FromTicket({ from }) {
  return (
    <Link to={`/tickets/${from.id}`} className="text-xs text-brand underline">
      from {from.number} (merged)
    </Link>
  )
}

/** Write a reply to the customer or an internal note, with saved replies and attachments. */
export function Composer({ t }) {
  const { data: me } = useMe()
  const queryClient = useQueryClient()
  const saved = useQuery({ queryKey: ['saved-replies'], queryFn: () => api('/api/v1/saved-replies') })
  const [mode, setMode] = useState('PUBLIC')
  const [body, setBody] = useState('')
  const [afterStatus, setAfterStatus] = useState('')
  const [files, setFiles] = useState([])
  const [errors, setErrors] = useState({})
  const [notice, setNotice] = useState(null)
  const fileInput = useRef(null)
  const internal = mode === 'INTERNAL'
  const choices = ['PENDING', 'RESOLVED', 'OPEN'].filter((s) => t.nextStatuses.includes(s))

  const send = useMutation({
    mutationFn: (form) => api(`/api/v1/tickets/${t.id}/messages`, { method: 'POST', form }),
    onSuccess: (result) => {
      queryClient.setQueryData(['tickets', 'one', t.id], result.ticket)
      queryClient.invalidateQueries({ queryKey: ['tickets', 'list'] })
      queryClient.invalidateQueries({ queryKey: ['tickets', 'queues'] })
      setBody('')
      setFiles([])
      setAfterStatus('')
      setErrors({})
      if (fileInput.current) fileInput.current.value = ''
      setNotice(
        result.othersReplied > 0
          ? `Sent. ${result.othersReplied} other ${result.othersReplied === 1 ? 'message' : 'messages'} arrived while you were writing; they’re in the conversation above.`
          : internal
            ? 'Note added.'
            : 'Reply sent.',
      )
    },
    onError: (error) => {
      if (error instanceof ApiError) setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
    },
  })

  function chooseFiles(list) {
    const chosen = [...list]
    const tooBig = chosen.find((f) => f.size > MAX_FILE)
    const total = chosen.reduce((sum, f) => sum + f.size, 0)
    setErrors({
      ...errors,
      files: tooBig
        ? `${tooBig.name} is larger than 5 MB.`
        : total > MAX_TOTAL
          ? 'Attachments on one message can add up to 20 MB.'
          : chosen.length > 10
            ? 'Attach 10 files or fewer.'
            : undefined,
    })
    setFiles(chosen)
  }

  function submit(e) {
    e.preventDefault()
    setNotice(null)
    if (!body.trim()) {
      setErrors({ ...errors, body: internal ? 'Write the note.' : 'Write the reply.' })
      return
    }
    if (errors.files) return
    const form = new FormData()
    form.append('visibility', mode)
    form.append('body', body)
    form.append('lastSeenSeq', String(t.lastSeq))
    if (!internal && afterStatus) form.append('afterStatus', afterStatus)
    files.forEach((f) => form.append('files', f))
    send.mutate(form)
  }

  if (!t.canWork) return null
  return (
    <Card title={internal ? 'Add an internal note' : 'Reply to the customer'}>
      <form onSubmit={submit} noValidate className="grid gap-4">
        <div
          role="group"
          aria-label="Message type"
          className="inline-flex w-fit rounded-lg border border-line p-0.5 text-sm"
        >
          {[
            ['PUBLIC', 'Reply'],
            ['INTERNAL', 'Internal note'],
          ].map(([value, label]) => (
            <button
              key={value}
              type="button"
              aria-pressed={mode === value}
              onClick={() => setMode(value)}
              className={`cursor-pointer rounded-md px-3 py-1.5 ${mode === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
            >
              {label}
            </button>
          ))}
        </div>
        {notice && !send.isPending && <Alert tone="success">{notice}</Alert>}
        {send.isError && !(send.error.fieldErrors?.length > 0) && <Alert tone="error">{send.error.message}</Alert>}
        {(saved.data?.items ?? []).length > 0 && (
          <SelectField
            label="Saved reply (optional)"
            value=""
            onChange={(e) => {
              const reply = saved.data.items.find((r) => r.id === e.target.value)
              if (reply) setBody((current) => (current ? `${current}\n\n` : '') + fillPlaceholders(reply.body, t, me))
            }}
          >
            <option value="">Insert a saved reply…</option>
            {saved.data.items.map((r) => (
              <option key={r.id} value={r.id}>
                {r.title}
                {r.shared ? '' : ' (yours)'}
              </option>
            ))}
          </SelectField>
        )}
        {!internal && (
          <ArticlesForReply t={t} onInsert={(text) => setBody((current) => (current ? `${current}\n\n` : '') + text)} />
        )}
        <TextAreaField
          label={internal ? 'Note' : 'Reply'}
          hint={
            internal
              ? 'Only your team sees this. It is never emailed.'
              : `Emailed to ${t.requester.name} (${t.requester.email}).`
          }
          rows={6}
          value={body}
          maxLength={50000}
          error={errors.body}
          onChange={(e) => setBody(e.target.value)}
        />
        <div className="grid gap-4 sm:grid-cols-2">
          <div>
            <label htmlFor={`files-${t.id}`} className="block text-sm font-medium">
              Attachments (optional)
            </label>
            <p className="text-sm text-ink-soft">PDFs, images, text, Word or Excel; up to 5 MB each.</p>
            <input
              id={`files-${t.id}`}
              ref={fileInput}
              type="file"
              multiple
              aria-invalid={errors.files ? true : undefined}
              aria-describedby={errors.files ? `files-${t.id}-error` : undefined}
              accept=".pdf,.png,.jpg,.jpeg,.gif,.webp,.txt,.log,.csv,.docx,.xlsx"
              onChange={(e) => chooseFiles(e.target.files)}
              className="mt-1.5 block w-full text-sm file:mr-3 file:cursor-pointer file:rounded-lg file:border file:border-line file:bg-surface file:px-3 file:py-2"
            />
            {errors.files && (
              <p id={`files-${t.id}-error`} className="mt-1.5 text-sm text-bad">
                {errors.files}
              </p>
            )}
          </div>
          {!internal && choices.length > 0 && (
            <SelectField
              label="Then"
              value={afterStatus}
              error={errors.afterStatus}
              onChange={(e) => setAfterStatus(e.target.value)}
            >
              <option value="">Keep the status ({STATUSES[t.status === 'NEW' ? 'OPEN' : t.status].label})</option>
              {choices.map((s) => (
                <option key={s} value={s}>
                  {s === 'PENDING'
                    ? 'Wait for the customer (Pending)'
                    : s === 'RESOLVED'
                      ? 'Mark as resolved'
                      : 'Set to Open'}
                </option>
              ))}
            </SelectField>
          )}
        </div>
        <div>
          <Button type="submit" loading={send.isPending}>
            {internal ? 'Add note' : 'Send reply'}
          </Button>
        </div>
      </form>
    </Card>
  )
}

/** Merges this ticket into another one about the same thing. */
export function MergeCard({ t }) {
  const queryClient = useQueryClient()
  const [open, setOpen] = useState(false)
  const [query, setQuery] = useState('')
  const [target, setTarget] = useState('')
  const search = useDeferredValue(query.trim())
  const candidates = useQuery({
    queryKey: ['tickets', 'merge-candidates', search],
    queryFn: () => api(`/api/v1/tickets?${new URLSearchParams({ queue: 'OPEN', q: search, size: 10 })}`),
    enabled: open,
  })
  const merge = useMutation({
    mutationFn: () =>
      api(`/api/v1/tickets/${t.id}/merge`, { method: 'POST', body: { version: t.version, targetId: target } }),
    onSuccess: (result) => {
      queryClient.setQueryData(['tickets', 'one', t.id], result)
      queryClient.invalidateQueries({ queryKey: ['tickets'] })
      setOpen(false)
    },
  })
  if (!t.canWork || t.mergedInto) return null
  const options = (candidates.data?.items ?? []).filter((c) => c.id !== t.id)
  return (
    <Card title="Duplicate?">
      {!open ? (
        <Button variant="secondary" onClick={() => setOpen(true)}>
          Merge into another ticket…
        </Button>
      ) : (
        <form
          className="grid gap-3"
          onSubmit={(e) => {
            e.preventDefault()
            if (target) merge.mutate()
          }}
        >
          <p className="text-sm text-ink-soft">
            This ticket closes and its conversation appears in the other one. {t.requester.name} is told by email. It
            can’t be undone.
          </p>
          {merge.isError && <Alert tone="error">{merge.error.message}</Alert>}
          <TextField
            label="Find the other ticket"
            type="search"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
          />
          <SelectField label="Merge into" value={target} onChange={(e) => setTarget(e.target.value)}>
            <option value="">Choose a ticket</option>
            {options.map((c) => (
              <option key={c.id} value={c.id}>
                {c.number} · {c.subject} · {c.requester.name}
              </option>
            ))}
          </SelectField>
          <div className="flex flex-wrap gap-2">
            <Button type="submit" disabled={!target} loading={merge.isPending}>
              Merge
            </Button>
            <Button variant="ghost" onClick={() => setOpen(false)}>
              Cancel
            </Button>
          </div>
        </form>
      )}
    </Card>
  )
}
