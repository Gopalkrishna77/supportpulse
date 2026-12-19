import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useDeferredValue, useState } from 'react'
import { useNavigate } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import { Alert, Button, Card, PageHeader, SelectField, TextAreaField, TextField } from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'
import { PRIORITIES } from './labels.js'
import { useStaff, useTeams } from './TicketsPage.jsx'

/** A ticket raised by an agent, for example after a phone call. */
export function NewTicketPage() {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const teams = useTeams()
  const staff = useStaff()
  const categories = useQuery({ queryKey: ['categories'], queryFn: () => api('/api/v1/categories') })
  const [key] = useState(() => crypto.randomUUID())
  const [mode, setMode] = useState('existing')
  const [contactQuery, setContactQuery] = useState('')
  const search = useDeferredValue(contactQuery.trim())
  const contacts = useQuery({
    queryKey: ['contacts', 'picker', search],
    queryFn: () => api(`/api/v1/contacts?${new URLSearchParams({ q: search, size: 20 })}`),
    enabled: mode === 'existing',
  })
  const [form, setForm] = useState({
    requesterId: '',
    requesterName: '',
    requesterEmail: '',
    subject: '',
    description: '',
    categoryId: '',
    teamId: '',
    priority: 'NORMAL',
    assigneeId: '',
    tags: '',
  })
  const [errors, setErrors] = useState({})
  const set = (name) => (e) => setForm({ ...form, [name]: e.target.value })
  const canAssign = can(me, 'ASSIGN_TICKETS')
  const activeCategories = (categories.data?.categories ?? []).filter((c) => !c.archived)
  const category = activeCategories.find((c) => c.id === form.categoryId)
  const teamId = form.teamId || category?.teamId || ''
  const assignable = (staff.data ?? []).filter((s) => !teamId || s.teamIds.includes(teamId))

  const create = useMutation({
    mutationFn: (body) => api('/api/v1/tickets', { method: 'POST', body }),
    onSuccess: (result) => {
      queryClient.invalidateQueries({ queryKey: ['tickets'] })
      navigate(`/tickets/${result.id}`)
    },
    onError: (error) => {
      if (error instanceof ApiError) setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
    },
  })

  function submit(e) {
    e.preventDefault()
    const found = {}
    if (mode === 'existing' && !form.requesterId) found.requesterId = 'Choose who is asking.'
    if (mode === 'new' && !form.requesterName.trim()) found.requesterName = 'Enter their name.'
    if (mode === 'new' && !/^\S+@\S+\.\S+$/.test(form.requesterEmail.trim()))
      found.requesterEmail = 'Enter a valid email address.'
    if (!form.subject.trim()) found.subject = 'Enter a subject.'
    if (!form.description.trim()) found.description = 'Describe the problem.'
    setErrors(found)
    if (Object.keys(found).length > 0) return
    create.mutate({
      ...(mode === 'existing'
        ? { requesterId: form.requesterId }
        : { requesterName: form.requesterName, requesterEmail: form.requesterEmail }),
      subject: form.subject,
      description: form.description,
      categoryId: form.categoryId || null,
      teamId: form.teamId || null,
      priority: form.priority,
      assigneeId: form.assigneeId || null,
      tags: form.tags
        .split(',')
        .map((s) => s.trim())
        .filter(Boolean),
      idempotencyKey: key,
    })
  }

  return (
    <>
      <BackLink to="/tickets">Tickets</BackLink>
      <PageHeader title="New ticket" description="For a question that came in by phone or in person." />
      {!can(me, 'WORK_TICKETS') ? (
        <Alert>Agents, team leads and admins create tickets.</Alert>
      ) : (
        <form onSubmit={submit} noValidate className="grid gap-6">
          {create.isError && !(create.error.fieldErrors?.length > 0) && (
            <Alert tone="error">{create.error.message}</Alert>
          )}
          <Card title="Who is asking">
            <div
              role="group"
              aria-label="Customer"
              className="mb-4 inline-flex rounded-lg border border-line p-0.5 text-sm"
            >
              {[
                ['existing', 'Existing contact'],
                ['new', 'Someone new'],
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
            {mode === 'existing' ? (
              <div className="grid gap-4 sm:grid-cols-2">
                <TextField
                  label="Find a contact"
                  type="search"
                  placeholder="Name, email or company"
                  value={contactQuery}
                  onChange={(e) => setContactQuery(e.target.value)}
                />
                <SelectField
                  label="Contact"
                  value={form.requesterId}
                  error={errors.requesterId}
                  onChange={set('requesterId')}
                >
                  <option value="">Choose a contact</option>
                  {(contacts.data?.items ?? []).map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.fullName} · {c.email}
                      {c.companyName ? ` · ${c.companyName}` : ''}
                    </option>
                  ))}
                </SelectField>
              </div>
            ) : (
              <div className="grid gap-4 sm:grid-cols-2">
                <TextField
                  label="Name"
                  value={form.requesterName}
                  error={errors.requesterName}
                  onChange={set('requesterName')}
                />
                <TextField
                  label="Email address"
                  type="email"
                  value={form.requesterEmail}
                  error={errors.requesterEmail}
                  hint="Their company is found from the email domain, if it is known."
                  onChange={set('requesterEmail')}
                />
              </div>
            )}
          </Card>

          <Card title="The problem">
            <div className="grid gap-4">
              <TextField
                label="Subject"
                value={form.subject}
                maxLength={200}
                error={errors.subject}
                onChange={set('subject')}
              />
              <TextAreaField
                label="Description"
                rows={6}
                value={form.description}
                maxLength={20000}
                error={errors.description}
                onChange={set('description')}
              />
              <div className="grid gap-4 sm:grid-cols-3">
                <SelectField
                  label="Category"
                  value={form.categoryId}
                  error={errors.categoryId}
                  onChange={set('categoryId')}
                >
                  <option value="">None</option>
                  {activeCategories.map((c) => (
                    <option key={c.id} value={c.id}>
                      {c.name}
                    </option>
                  ))}
                </SelectField>
                <SelectField
                  label="Team"
                  value={form.teamId}
                  error={errors.teamId}
                  hint={!form.teamId && category?.teamName ? `${category.teamName}, from the category` : undefined}
                  onChange={set('teamId')}
                >
                  <option value="">{category?.teamName ? 'From the category' : 'None'}</option>
                  {(teams.data?.teams ?? [])
                    .filter((t) => !t.archived)
                    .map((t) => (
                      <option key={t.id} value={t.id}>
                        {t.name}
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
                  label="Assign to"
                  value={form.assigneeId}
                  error={errors.assigneeId}
                  onChange={set('assigneeId')}
                >
                  <option value="">Nobody yet</option>
                  {(canAssign ? assignable : assignable.filter((s) => s.userId === me.user.id)).map((s) => (
                    <option key={s.userId} value={s.userId}>
                      {s.userId === me.user.id ? `Me (${s.fullName})` : s.fullName}
                    </option>
                  ))}
                </SelectField>
                <TextField
                  label="Tags"
                  hint="Separate tags with commas"
                  value={form.tags}
                  error={errors.tags}
                  onChange={set('tags')}
                  className="sm:col-span-2"
                />
              </div>
            </div>
          </Card>
          <div>
            <Button type="submit" loading={create.isPending}>
              Create ticket
            </Button>
          </div>
        </form>
      )}
    </>
  )
}
