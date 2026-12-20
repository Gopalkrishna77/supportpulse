import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { useState } from 'react'
import { Link, useNavigate, useParams } from 'react-router'

import { BackLink } from '../../components/lists.jsx'
import {
  Alert,
  Badge,
  Button,
  Card,
  InlineLoader,
  PageHeader,
  SelectField,
  TextAreaField,
  TextField,
} from '../../components/ui.jsx'
import { api, ApiError } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { useReference } from '../../lib/reference.js'
import { can, useMe } from '../auth/session.js'
import { STATUSES } from '../tickets/labels.js'

const COMPANY_FIELDS = { name: '', emailDomain: '', countryCode: '', notes: '' }
const CONTACT_FIELDS = { fullName: '', email: '', phone: '', jobTitle: '', companyId: '', notes: '' }

export function CompanyPage() {
  return <CustomerPage kind="companies" fields={COMPANY_FIELDS} title={(d) => d.name} noun="Company" />
}

export function ContactPage() {
  return <CustomerPage kind="contacts" fields={CONTACT_FIELDS} title={(d) => d.fullName} noun="Person" />
}

/** A company or a person: their details, and the tickets they have raised. */
function CustomerPage({ kind, fields, title, noun }) {
  const { id } = useParams()
  const isNew = id === undefined
  const record = useQuery({
    queryKey: [kind, 'one', id],
    queryFn: () => api(`/api/v1/${kind}/${id}`),
    enabled: !isNew,
  })
  return (
    <>
      <BackLink to={`/customers?tab=${kind}`}>Customers</BackLink>
      {!isNew && record.isPending ? (
        <InlineLoader />
      ) : !isNew && record.isError ? (
        <>
          <PageHeader title={noun} />
          <Alert tone="error">
            {record.error.status === 404 ? 'This record doesn’t exist.' : record.error.message}
          </Alert>
        </>
      ) : (
        <>
          <PageHeader
            title={isNew ? `New ${noun.toLowerCase()}` : title(record.data)}
            description={isNew ? undefined : record.data.archived && <Badge tone="neutral">Archived</Badge>}
          />
          <Form key={record.data?.id ?? 'new'} kind={kind} fields={fields} record={record.data} />
          {!isNew && kind === 'companies' && <People company={record.data} />}
          {!isNew && kind === 'contacts' && <PortalAccessCard contact={record.data} />}
          {!isNew && <Tickets filter={kind === 'companies' ? `company=${id}` : `requester=${id}`} />}
        </>
      )}
    </>
  )
}

function Form({ kind, fields, record }) {
  const { data: me } = useMe()
  const navigate = useNavigate()
  const queryClient = useQueryClient()
  const reference = useReference()
  const companies = useQuery({
    queryKey: ['companies', 'picker'],
    queryFn: () => api('/api/v1/companies?size=100'),
    enabled: kind === 'contacts',
  })
  const [form, setForm] = useState(() =>
    Object.fromEntries(Object.keys(fields).map((k) => [k, record?.[k] ?? fields[k]])),
  )
  const [errors, setErrors] = useState({})
  const [saved, setSaved] = useState(false)
  const editable = record ? record.canEdit : can(me, 'WORK_TICKETS')
  const set = (name) => (e) => {
    setForm({ ...form, [name]: e.target.value })
    setSaved(false)
  }

  const save = useMutation({
    mutationFn: (body) =>
      record
        ? api(`/api/v1/${kind}/${record.id}`, { method: 'PUT', body })
        : api(`/api/v1/${kind}`, { method: 'POST', body }),
    onSuccess: (result) => {
      queryClient.setQueryData([kind, 'one', result.id], result)
      queryClient.invalidateQueries({ queryKey: [kind] })
      setErrors({})
      setSaved(true)
      if (!record) navigate(`/customers/${kind}/${result.id}`)
    },
    onError: (error) => {
      if (error instanceof ApiError) setErrors(Object.fromEntries(error.fieldErrors.map((f) => [f.field, f.message])))
    },
  })
  const archive = useMutation({
    mutationFn: () =>
      api(`/api/v1/${kind}/${record.id}/${record.archived ? 'restore' : 'archive'}`, { method: 'POST' }),
    onSuccess: (result) => {
      queryClient.setQueryData([kind, 'one', result.id], result)
      queryClient.invalidateQueries({ queryKey: [kind] })
    },
  })

  function submit(e) {
    e.preventDefault()
    const body = Object.fromEntries(Object.entries(form).map(([k, v]) => [k, v === '' ? null : v]))
    save.mutate(body)
  }

  return (
    <Card
      title="Details"
      actions={
        record?.canArchive && (
          <Button variant="secondary" loading={archive.isPending} onClick={() => archive.mutate()}>
            {record.archived ? 'Restore' : 'Archive'}
          </Button>
        )
      }
    >
      <form onSubmit={submit} noValidate className="grid gap-4 sm:grid-cols-2">
        {save.isError && !(save.error.fieldErrors?.length > 0) && (
          <Alert tone="error" className="sm:col-span-2">
            {save.error.message}
          </Alert>
        )}
        {archive.isError && (
          <Alert tone="error" className="sm:col-span-2">
            {archive.error.message}
          </Alert>
        )}
        {saved && !save.isPending && (
          <Alert tone="success" className="sm:col-span-2">
            Saved.
          </Alert>
        )}
        {kind === 'companies' ? (
          <>
            <TextField label="Name" value={form.name} error={errors.name} disabled={!editable} onChange={set('name')} />
            <TextField
              label="Email domain (optional)"
              hint="People writing from this domain join the company"
              value={form.emailDomain}
              error={errors.emailDomain}
              disabled={!editable}
              onChange={set('emailDomain')}
            />
            <SelectField
              label="Country (optional)"
              value={form.countryCode}
              error={errors.countryCode}
              disabled={!editable}
              onChange={set('countryCode')}
            >
              <option value="">Not set</option>
              {(reference.data?.countries ?? []).map((c) => (
                <option key={c.code} value={c.code}>
                  {c.name}
                </option>
              ))}
            </SelectField>
          </>
        ) : (
          <>
            <TextField
              label="Name"
              value={form.fullName}
              error={errors.fullName}
              disabled={!editable}
              onChange={set('fullName')}
            />
            <TextField
              label="Email address"
              type="email"
              value={form.email}
              error={errors.email}
              disabled={!editable}
              onChange={set('email')}
            />
            <TextField
              label="Phone (optional)"
              value={form.phone}
              error={errors.phone}
              disabled={!editable}
              onChange={set('phone')}
            />
            <TextField
              label="Job title (optional)"
              value={form.jobTitle}
              error={errors.jobTitle}
              disabled={!editable}
              onChange={set('jobTitle')}
            />
            <SelectField
              label="Company (optional)"
              hint={!record ? 'Leave empty to match it from the email domain' : undefined}
              value={form.companyId}
              error={errors.companyId}
              disabled={!editable}
              onChange={set('companyId')}
            >
              <option value="">None</option>
              {(companies.data?.items ?? []).map((c) => (
                <option key={c.id} value={c.id}>
                  {c.name}
                </option>
              ))}
            </SelectField>
          </>
        )}
        <TextAreaField
          label="Notes (optional)"
          rows={3}
          value={form.notes}
          error={errors.notes}
          disabled={!editable}
          onChange={set('notes')}
          className="sm:col-span-2"
        />
        {editable && (
          <div className="sm:col-span-2">
            <Button type="submit" loading={save.isPending}>
              {record ? 'Save changes' : 'Add'}
            </Button>
          </div>
        )}
      </form>
    </Card>
  )
}

function People({ company }) {
  return (
    <Card title="People" className="mt-6">
      {company.contacts.length === 0 ? (
        <p className="text-sm text-ink-soft">Nobody from this company has been added yet.</p>
      ) : (
        <ul className="-my-1 divide-y divide-line text-sm">
          {company.contacts.map((c) => (
            <li key={c.id} className="flex flex-wrap justify-between gap-3 py-2">
              <Link to={`/customers/contacts/${c.id}`} className="font-medium text-brand underline">
                {c.fullName}
              </Link>
              <span className="text-ink-soft">{c.email}</span>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

function Tickets({ filter }) {
  const tickets = useQuery({
    queryKey: ['tickets', 'list', 'customer', filter],
    queryFn: () => api(`/api/v1/tickets?queue=ALL&size=20&${filter}`),
  })
  return (
    <Card title="Tickets" className="mt-6">
      {tickets.isPending && <InlineLoader />}
      {tickets.data?.items.length === 0 && <p className="text-sm text-ink-soft">No tickets yet.</p>}
      {tickets.data?.items.length > 0 && (
        <ul className="-my-1 divide-y divide-line text-sm">
          {tickets.data.items.map((t) => (
            <li key={t.id} className="flex flex-wrap items-center justify-between gap-3 py-2">
              <span>
                <Link to={`/tickets/${t.id}`} className="font-medium text-brand underline">
                  {t.subject}
                </Link>
                <span className="block text-xs text-ink-soft">
                  <span className="font-mono">{t.number}</span> · {t.requester.name} · {formatDateTime(t.updatedAt)}
                </span>
              </span>
              <Badge tone={STATUSES[t.status].tone}>{STATUSES[t.status].label}</Badge>
            </li>
          ))}
        </ul>
      )}
    </Card>
  )
}

/** Whether the person can sign in to the customer portal, with the actions the viewer may take. */
function PortalAccessCard({ contact }) {
  const queryClient = useQueryClient()
  const p = contact.portal
  const action = useMutation({
    mutationFn: (path) => api(`/api/v1/contacts/${contact.id}/${path}`, { method: 'POST' }),
    onSuccess: (result) => queryClient.setQueryData(['contacts', 'one', result.id], result),
  })
  return (
    <Card title="Customer portal" className="mt-6">
      {action.isError && (
        <Alert tone="error" className="mb-3">
          {action.error.message}
        </Alert>
      )}
      <p className="text-sm">
        {p.active
          ? `${contact.fullName} can sign in to see and add to their own requests.`
          : p.invitedAt
            ? `Invited ${formatDateTime(p.invitedAt)}. The link works for 7 days.`
            : `${contact.fullName} can’t sign in yet. An invitation lets them choose a password.`}
      </p>
      <div className="mt-3 flex flex-wrap gap-2">
        {p.canInvite && (
          <Button
            loading={action.isPending && action.variables === 'portal-invitation'}
            onClick={() => action.mutate('portal-invitation')}
          >
            {p.invitedAt ? 'Send a new invitation' : 'Invite to the portal'}
          </Button>
        )}
        {p.canRemove && (
          <Button
            variant="secondary"
            loading={action.isPending && action.variables === 'portal-removal'}
            onClick={() => action.mutate('portal-removal')}
          >
            {p.active ? 'Remove portal access' : 'Cancel the invitation'}
          </Button>
        )}
      </div>
    </Card>
  )
}
