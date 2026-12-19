import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Building } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link, useSearchParams } from 'react-router'

import { ArchivedToggle, NewLink, Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { can, useMe } from '../auth/session.js'

const TABS = [
  ['companies', 'Companies'],
  ['contacts', 'People'],
]

/** Client companies and the people at them who ask for help. */
export function CustomersPage() {
  const { data: me } = useMe()
  const [params] = useSearchParams()
  const tab = params.get('tab') === 'contacts' ? 'contacts' : 'companies'
  const [query, setQuery] = useState('')
  const [archived, setArchived] = useState(false)
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const list = useQuery({
    queryKey: [tab, { search, archived, page }],
    queryFn: () => api(`/api/v1/${tab}?${new URLSearchParams({ q: search, archived, page, size: 25 })}`),
    placeholderData: keepPreviousData,
  })

  return (
    <>
      <PageHeader
        title="Customers"
        description="The companies you support and the people who contact you."
        actions={
          can(me, 'WORK_TICKETS') && (
            <NewLink to={tab === 'companies' ? '/customers/companies/new' : '/customers/contacts/new'}>
              {tab === 'companies' ? 'New company' : 'New person'}
            </NewLink>
          )
        }
      />
      <nav aria-label="Customer lists" className="mb-4 flex gap-2">
        {TABS.map(([value, label]) => (
          <Link
            key={value}
            to={`/customers?tab=${value}`}
            aria-current={tab === value ? 'page' : undefined}
            onClick={() => {
              setPage(0)
              setQuery('')
            }}
            className={`rounded-lg border px-3 py-1.5 text-sm ${tab === value ? 'border-brand bg-brand/10 font-medium text-brand' : 'border-line bg-surface text-ink-soft'}`}
          >
            {label}
          </Link>
        ))}
      </nav>
      <Card>
        <div className="mb-4 flex flex-wrap items-center justify-between gap-3">
          <SearchBox
            label={tab === 'companies' ? 'Search companies' : 'Search people'}
            placeholder={tab === 'companies' ? 'Name or email domain' : 'Name, email or company'}
            value={query}
            onChange={(v) => {
              setQuery(v)
              setPage(0)
            }}
          />
          <ArchivedToggle
            archived={archived}
            onChange={(v) => {
              setArchived(v)
              setPage(0)
            }}
          />
        </div>
        {list.isError && <Alert tone="error">{list.error.message}</Alert>}
        {list.isPending && <InlineLoader />}
        {list.data?.items.length === 0 && <EmptyState icon={Building} title="Nobody here yet" />}
        {list.data?.items.length > 0 && (
          <>
            <ul className="-my-1 divide-y divide-line">
              {list.data.items.map((r) =>
                tab === 'companies' ? (
                  <li key={r.id} className="flex flex-wrap items-center justify-between gap-3 py-2.5">
                    <span>
                      <Link to={`/customers/companies/${r.id}`} className="font-medium text-brand underline">
                        {r.name}
                      </Link>
                      <span className="block text-sm text-ink-soft">
                        {[r.emailDomain, r.countryCode].filter(Boolean).join(' · ') || 'No email domain'}
                      </span>
                    </span>
                    <span className="text-sm text-ink-soft tabular-nums">
                      {r.contacts} {r.contacts === 1 ? 'person' : 'people'} · {r.openTickets} open{' '}
                      {r.openTickets === 1 ? 'ticket' : 'tickets'}
                    </span>
                  </li>
                ) : (
                  <li key={r.id} className="flex flex-wrap items-center justify-between gap-3 py-2.5">
                    <span>
                      <Link to={`/customers/contacts/${r.id}`} className="font-medium text-brand underline">
                        {r.fullName}
                      </Link>
                      <span className="block text-sm text-ink-soft">
                        {r.email}
                        {r.companyName && ` · ${r.companyName}`}
                      </span>
                    </span>
                    <span className="text-sm text-ink-soft tabular-nums">
                      {r.openTickets} open {r.openTickets === 1 ? 'ticket' : 'tickets'}
                    </span>
                  </li>
                ),
              )}
            </ul>
            <Pagination
              page={list.data.page}
              totalPages={list.data.totalPages}
              totalItems={list.data.totalItems}
              noun={tab === 'companies' ? 'company' : 'person'}
              plural={tab === 'companies' ? 'companies' : 'people'}
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}
