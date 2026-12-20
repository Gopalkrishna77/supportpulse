import { keepPreviousData, useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { BookOpen, Inbox, LogOut, Plus, Sparkles } from 'lucide-react'
import { useRef, useState } from 'react'
import { Link, Navigate, NavLink, Outlet, useLocation, useNavigate, useParams } from 'react-router'

import { Pagination } from '../../components/lists.jsx'
import {
  Alert,
  Badge,
  Button,
  Card,
  EmptyState,
  FullPageLoader,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { Brand } from '../auth/AuthLayout.jsx'
import { useMe, useSignOut } from '../auth/session.js'
import { useSwitchView } from '../demo/switch.js'
import { ConversationCard } from '../tickets/Conversation.jsx'
import { SuggestedArticles } from './HelpPages.jsx'

/** How a request's status reads to a customer. */
export const CUSTOMER_STATUS = {
  NEW: { label: 'Received', tone: 'neutral' },
  OPEN: { label: 'In progress', tone: 'neutral' },
  ESCALATED: { label: 'In progress', tone: 'neutral' },
  PENDING: { label: 'Waiting for your reply', tone: 'wait' },
  RESOLVED: { label: 'Resolved', tone: 'good' },
  CLOSED: { label: 'Closed', tone: 'neutral' },
}

const SCORES = [
  ['GOOD', 'Good'],
  ['OKAY', 'Okay'],
  ['POOR', 'Poor'],
]

const MAX_FILE = 5 * 1024 * 1024

/** The portal's own layout. Support staff are sent back to the help desk. */
export function RequirePortal() {
  const { data: me, isPending } = useMe()
  const location = useLocation()
  if (isPending) return <FullPageLoader />
  if (!me) return <Navigate to="/login" replace state={{ from: location.pathname }} />
  if (me.role !== 'CUSTOMER') return <Navigate to="/" replace />
  return <PortalShell me={me} />
}

function PortalShell({ me }) {
  const signOut = useSignOut()
  const switchView = useSwitchView()
  const link = ({ isActive }) =>
    `inline-flex items-center gap-1.5 rounded-lg px-3 py-1.5 text-sm ${isActive ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`
  return (
    <div className="min-h-dvh">
      <a
        href="#main"
        className="sr-only focus:not-sr-only focus:absolute focus:top-3 focus:left-3 focus:z-50 focus:rounded-lg focus:bg-surface focus:px-4 focus:py-2"
      >
        Skip to content
      </a>
      <header className="border-b border-line bg-surface">
        <div className="mx-auto flex max-w-4xl flex-wrap items-center justify-between gap-3 px-5 py-3">
          <span className="flex items-center gap-3">
            <Brand />
            <span className="text-sm text-ink-soft">{me.organization.name} support</span>
          </span>
          <nav aria-label="Portal" className="flex flex-wrap items-center gap-1">
            <NavLink to="/portal" end className={link}>
              <Inbox aria-hidden="true" className="size-4" /> My requests
            </NavLink>
            <NavLink to="/portal/new" className={link}>
              <Plus aria-hidden="true" className="size-4" /> New request
            </NavLink>
            <NavLink to="/portal/help" className={link}>
              <BookOpen aria-hidden="true" className="size-4" /> Help centre
            </NavLink>
            <Button variant="ghost" onClick={() => signOut.mutate()}>
              <LogOut aria-hidden="true" className="size-4" /> Sign out
            </Button>
          </nav>
        </div>
      </header>
      <main id="main" className="mx-auto w-full max-w-4xl px-5 py-8">
        {me.organization.demoExpiresAt && (
          <aside
            aria-label="Demo"
            className="mb-6 flex flex-wrap items-center gap-3 rounded-lg border border-brand/30 bg-brand/5 px-3.5 py-3 text-sm"
          >
            <Sparkles aria-hidden="true" className="size-4 shrink-0 text-brand" />
            <p className="flex-1">
              <strong className="font-semibold">Demo:</strong> you’re seeing the customer portal as {me.user.fullName},
              a customer of {me.organization.name}.
            </p>
            <Button variant="secondary" loading={switchView.isPending} onClick={() => switchView.mutate('admin')}>
              Back to the help desk
            </Button>
          </aside>
        )}
        <Outlet />
      </main>
    </div>
  )
}

export function PortalTicketsPage() {
  const [status, setStatus] = useState('OPEN')
  const [page, setPage] = useState(0)
  const profile = useQuery({ queryKey: ['portal', 'profile'], queryFn: () => api('/api/v1/portal/profile') })
  const tickets = useQuery({
    queryKey: ['portal', 'tickets', status, page],
    queryFn: () => api(`/api/v1/portal/tickets?${new URLSearchParams({ status, page })}`),
    placeholderData: keepPreviousData,
  })
  return (
    <>
      <PageHeader
        title="My requests"
        description={profile.data ? `Signed in as ${profile.data.name} (${profile.data.email}).` : undefined}
        actions={
          <Link
            to="/portal/new"
            className="inline-flex min-h-10 items-center gap-2 rounded-lg bg-brand px-4 text-sm font-medium text-on-brand"
          >
            <Plus aria-hidden="true" className="size-4" /> New request
          </Link>
        }
      />
      {profile.isError && <Alert tone="error">{profile.error.message}</Alert>}
      <Card>
        <div role="group" aria-label="Show" className="mb-4 inline-flex rounded-lg border border-line p-0.5 text-sm">
          {[
            ['OPEN', 'Open'],
            ['DONE', 'Resolved and closed'],
          ].map(([value, label]) => (
            <button
              key={value}
              type="button"
              aria-pressed={status === value}
              onClick={() => {
                setStatus(value)
                setPage(0)
              }}
              className={`cursor-pointer rounded-md px-3 py-1.5 ${status === value ? 'bg-brand/10 font-medium text-brand' : 'text-ink-soft'}`}
            >
              {label}
            </button>
          ))}
        </div>
        {tickets.isPending && <InlineLoader />}
        {tickets.isError && <Alert tone="error">{tickets.error.message}</Alert>}
        {tickets.data?.items.length === 0 && (
          <EmptyState icon={Inbox} title={status === 'OPEN' ? 'No open requests' : 'Nothing finished yet'}>
            Need help? Start a new request and we’ll reply here and by email.
          </EmptyState>
        )}
        {tickets.data?.items.length > 0 && (
          <>
            <ul className="-my-1 divide-y divide-line">
              {tickets.data.items.map((t) => (
                <li key={t.id} className="flex flex-wrap items-center justify-between gap-3 py-3">
                  <span>
                    <Link to={`/portal/tickets/${t.id}`} className="font-medium text-brand underline">
                      {t.subject}
                    </Link>
                    <span className="block text-sm text-ink-soft">
                      <span className="font-mono">{t.number}</span> · updated {formatDateTime(t.updatedAt)}
                    </span>
                  </span>
                  <Badge tone={CUSTOMER_STATUS[t.status].tone}>{CUSTOMER_STATUS[t.status].label}</Badge>
                </li>
              ))}
            </ul>
            <Pagination
              page={tickets.data.page}
              totalPages={tickets.data.totalPages}
              totalItems={tickets.data.totalItems}
              noun="request"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}

function FilePicker({ id, files, error, onChange, inputRef }) {
  return (
    <div>
      <label htmlFor={id} className="block text-sm font-medium">
        Files (optional)
      </label>
      <p className="text-sm text-ink-soft">Screenshots, PDFs, text, Word or Excel; up to 5 MB each.</p>
      <input
        id={id}
        ref={inputRef}
        type="file"
        multiple
        aria-invalid={error ? true : undefined}
        aria-describedby={error ? `${id}-error` : undefined}
        accept=".pdf,.png,.jpg,.jpeg,.gif,.webp,.txt,.log,.csv,.docx,.xlsx"
        onChange={(e) => onChange([...e.target.files])}
        className="mt-1.5 block w-full text-sm file:mr-3 file:cursor-pointer file:rounded-lg file:border file:border-line file:bg-surface file:px-3 file:py-2"
      />
      {error && (
        <p id={`${id}-error`} className="mt-1.5 text-sm text-bad">
          {error}
        </p>
      )}
      {files.length > 0 && <p className="mt-1 text-sm text-ink-soft">{files.map((f) => f.name).join(', ')}</p>}
    </div>
  )
}

function fileError(files) {
  const big = files.find((f) => f.size > MAX_FILE)
  if (big) return `${big.name} is larger than 5 MB.`
  if (files.length > 10) return 'Attach 10 files or fewer.'
  return undefined
}

export function PortalNewTicketPage() {
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const topics = useQuery({ queryKey: ['portal', 'topics'], queryFn: () => api('/api/v1/portal/topics') })
  const [key] = useState(() => crypto.randomUUID())
  const [form, setForm] = useState({ subject: '', description: '', categoryId: '' })
  const [files, setFiles] = useState([])
  const [errors, setErrors] = useState({})
  const create = useMutation({
    mutationFn: (data) => api('/api/v1/portal/tickets', { method: 'POST', form: data }),
    onSuccess: (result) => {
      queryClient.invalidateQueries({ queryKey: ['portal', 'tickets'] })
      navigate(`/portal/tickets/${result.id}`)
    },
    onError: (error) => {
      if (error instanceof ApiError) setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
    },
  })
  function submit(e) {
    e.preventDefault()
    const found = {}
    if (!form.subject.trim()) found.subject = 'Enter a subject.'
    if (!form.description.trim()) found.description = 'Tell us what you need.'
    const filesProblem = fileError(files)
    if (filesProblem) found.files = filesProblem
    setErrors(found)
    if (Object.keys(found).length > 0) return
    const data = new FormData()
    data.append('subject', form.subject)
    data.append('description', form.description)
    if (form.categoryId) data.append('categoryId', form.categoryId)
    data.append('idempotencyKey', key)
    files.forEach((f) => data.append('files', f))
    create.mutate(data)
  }
  return (
    <>
      <PageHeader title="New request" description="We’ll reply here and by email." />
      <Card>
        <form onSubmit={submit} noValidate className="grid gap-4">
          {create.isError && !(create.error.fieldErrors?.length > 0) && (
            <Alert tone="error">{create.error.message}</Alert>
          )}
          <SelectField
            label="Topic (optional)"
            value={form.categoryId}
            onChange={(e) => setForm({ ...form, categoryId: e.target.value })}
          >
            <option value="">Not sure</option>
            {(topics.data ?? []).map((t) => (
              <option key={t.id} value={t.id}>
                {t.name}
              </option>
            ))}
          </SelectField>
          <TextField
            label="Subject"
            value={form.subject}
            maxLength={200}
            error={errors.subject}
            onChange={(e) => setForm({ ...form, subject: e.target.value })}
          />
          <TextAreaField
            label="What do you need?"
            rows={6}
            value={form.description}
            maxLength={20000}
            error={errors.description}
            onChange={(e) => setForm({ ...form, description: e.target.value })}
          />
          <SuggestedArticles subject={form.subject} description={form.description} />
          <FilePicker
            id="new-request-files"
            files={files}
            error={errors.files}
            onChange={(chosen) => {
              setFiles(chosen)
              setErrors({ ...errors, files: fileError(chosen) })
            }}
          />
          <div>
            <Button type="submit" loading={create.isPending}>
              Send request
            </Button>
          </div>
        </form>
      </Card>
    </>
  )
}

export function PortalTicketPage() {
  const { id } = useParams()
  const ticket = useQuery({
    queryKey: ['portal', 'ticket', id],
    queryFn: () => api(`/api/v1/portal/tickets/${id}`),
    refetchInterval: 30_000,
  })
  return (
    <>
      <Link to="/portal" className="mb-4 inline-block text-sm text-ink-soft underline">
        My requests
      </Link>
      {ticket.isPending && <InlineLoader />}
      {ticket.isError && (
        <>
          <PageHeader title="Request" />
          <Alert tone="error">
            {ticket.error.status === 404 ? 'We couldn’t find this request.' : ticket.error.message}
          </Alert>
        </>
      )}
      {ticket.data && <PortalTicket t={ticket.data} />}
    </>
  )
}

function PortalTicket({ t }) {
  const status = CUSTOMER_STATUS[t.status]
  return (
    <>
      <PageHeader
        title={t.subject}
        description={
          <span className="inline-flex flex-wrap items-center gap-2">
            <span className="font-mono">{t.number}</span>
            <Badge tone={status.tone}>{status.label}</Badge>
            <span>· opened {formatDateTime(t.createdAt)}</span>
          </span>
        }
      />
      {t.mergedInto && (
        <Alert className="mb-6">
          We merged this request into{' '}
          {t.mergedInto.id ? (
            <Link to={`/portal/tickets/${t.mergedInto.id}`}>{t.mergedInto.number}</Link>
          ) : (
            t.mergedInto.number
          )}
          , which is about the same thing. We’ll reply there.
        </Alert>
      )}
      <div className="space-y-6">
        <ConversationCard t={t} filesAt={`/api/v1/portal/tickets/${t.id}/attachments`} forCustomer />
        {t.canRate && <RatingCard t={t} />}
        {t.rating && (
          <Card title="Your rating">
            <p className="text-sm">
              {SCORES.find(([v]) => v === t.rating.score)[1]}
              {t.rating.comment && <span className="block text-ink-soft">“{t.rating.comment}”</span>}
            </p>
          </Card>
        )}
        {t.canReply ? (
          <ReplyCard t={t} />
        ) : (
          !t.mergedInto && (
            <Alert>
              This request is closed. <Link to="/portal/new">Start a new request</Link> and mention {t.number} if it’s
              about the same thing.
            </Alert>
          )
        )}
      </div>
    </>
  )
}

function useTicketAction(t, path, json = false) {
  const queryClient = useQueryClient()
  return useMutation({
    mutationFn: (payload) =>
      api(
        `/api/v1/portal/tickets/${t.id}/${path}`,
        json ? { method: 'POST', body: payload } : { method: 'POST', form: payload },
      ),
    onSuccess: (result) => {
      queryClient.setQueryData(['portal', 'ticket', t.id], result)
      queryClient.invalidateQueries({ queryKey: ['portal', 'tickets'] })
    },
  })
}

function ReplyCard({ t }) {
  const reply = useTicketAction(t, 'messages')
  const [body, setBody] = useState('')
  const [files, setFiles] = useState([])
  const [error, setError] = useState(null)
  const [filesProblem, setFilesProblem] = useState(undefined)
  const [sent, setSent] = useState(false)
  const input = useRef(null)
  return (
    <Card title={t.status === 'PENDING' ? 'We’re waiting for your reply' : 'Add to this request'}>
      <form
        noValidate
        className="grid gap-4"
        onSubmit={(e) => {
          e.preventDefault()
          setSent(false)
          if (!body.trim()) {
            setError('Write your message.')
            return
          }
          if (filesProblem) return
          const data = new FormData()
          data.append('body', body)
          files.forEach((f) => data.append('files', f))
          reply.mutate(data, {
            onSuccess: () => {
              setBody('')
              setFiles([])
              setError(null)
              setSent(true)
              if (input.current) input.current.value = ''
            },
          })
        }}
      >
        {sent && !reply.isPending && <Alert tone="success">Sent. We’ll reply as soon as we can.</Alert>}
        {reply.isError && <Alert tone="error">{reply.error.message}</Alert>}
        <TextAreaField
          label="Your message"
          rows={5}
          value={body}
          maxLength={50000}
          error={error ?? undefined}
          onChange={(e) => setBody(e.target.value)}
        />
        <FilePicker
          id={`reply-files-${t.id}`}
          inputRef={input}
          files={files}
          error={filesProblem}
          onChange={(chosen) => {
            setFiles(chosen)
            setFilesProblem(fileError(chosen))
          }}
        />
        <div>
          <Button type="submit" loading={reply.isPending}>
            Send
          </Button>
        </div>
      </form>
    </Card>
  )
}

function RatingCard({ t }) {
  const rate = useTicketAction(t, 'rating', true)
  const [score, setScore] = useState('')
  const [comment, setComment] = useState('')
  return (
    <Card title="How did we do?" description="Your rating helps the team. It can’t be changed afterwards.">
      <form
        className="grid gap-4"
        onSubmit={(e) => {
          e.preventDefault()
          if (score) rate.mutate({ score, comment })
        }}
      >
        {rate.isError && <Alert tone="error">{rate.error.message}</Alert>}
        <fieldset>
          <legend className="mb-2 text-sm font-medium">Your rating</legend>
          <div className="flex flex-wrap gap-2">
            {SCORES.map(([value, label]) => (
              <label
                key={value}
                className={`cursor-pointer rounded-lg border px-4 py-2 text-sm focus-within:ring-2 focus-within:ring-brand ${score === value ? 'border-brand bg-brand/10 font-medium text-brand' : 'border-line'}`}
              >
                <input
                  type="radio"
                  name={`score-${t.id}`}
                  value={value}
                  checked={score === value}
                  onChange={() => setScore(value)}
                  className="sr-only"
                />
                {label}
              </label>
            ))}
          </div>
        </fieldset>
        <TextAreaField
          label="Anything to add? (optional)"
          rows={3}
          value={comment}
          maxLength={2000}
          onChange={(e) => setComment(e.target.value)}
        />
        <div>
          <Button type="submit" disabled={!score} loading={rate.isPending}>
            Send rating
          </Button>
        </div>
      </form>
    </Card>
  )
}
