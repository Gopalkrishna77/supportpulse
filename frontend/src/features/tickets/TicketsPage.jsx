import { keepPreviousData, useQuery } from '@tanstack/react-query'
import { Clock, Inbox } from 'lucide-react'
import { useDeferredValue, useState } from 'react'
import { Link, useSearchParams } from 'react-router'

import { NewLink, Pagination, SearchBox } from '../../components/lists.jsx'
import { Alert, Badge, Card, EmptyState, InlineLoader, PageHeader, SelectField } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'
import { can, useMe } from '../auth/session.js'
import { PRIORITIES, QUEUES, SLA_STATES, STATUSES } from './labels.js'

const PAGE_SIZE = 25

export function useTeams() {
  return useQuery({ queryKey: ['teams'], queryFn: () => api('/api/v1/teams') })
}

export function useStaff() {
  return useQuery({ queryKey: ['staff'], queryFn: () => api('/api/v1/staff') })
}

/** The ticket queues: mine, unassigned, my teams, all open, done and all. */
export function TicketsPage() {
  const { data: me } = useMe()
  const [params, setParams] = useSearchParams()
  const queue = params.get('queue') ?? 'MINE'
  const filters = {
    status: params.get('status') ?? '',
    priority: params.get('priority') ?? '',
    team: params.get('team') ?? '',
    assignee: params.get('assignee') ?? '',
  }
  const sort = params.get('sort') ?? 'UPDATED'
  const [query, setQuery] = useState('')
  const [page, setPage] = useState(0)
  const search = useDeferredValue(query.trim())
  const teams = useTeams()
  const staff = useStaff()
  const counts = useQuery({ queryKey: ['tickets', 'queues'], queryFn: () => api('/api/v1/tickets/queues') })
  const tickets = useQuery({
    queryKey: ['tickets', 'list', { queue, ...filters, sort, search, page }],
    queryFn: () =>
      api(
        `/api/v1/tickets?${new URLSearchParams({
          queue,
          sort,
          q: search,
          page,
          size: PAGE_SIZE,
          ...Object.fromEntries(Object.entries(filters).filter(([, v]) => v)),
        })}`,
      ),
    placeholderData: keepPreviousData,
    refetchInterval: 20_000,
  })

  function show(next) {
    const p = new URLSearchParams(params)
    Object.entries(next).forEach(([k, v]) => (v ? p.set(k, v) : p.delete(k)))
    setParams(p, { replace: true })
    setPage(0)
  }

  return (
    <>
      <PageHeader
        title="Tickets"
        description="Every question from customers, by queue. Lists refresh by themselves."
        actions={can(me, 'WORK_TICKETS') && <NewLink to="/tickets/new">New ticket</NewLink>}
      />
      <nav aria-label="Queues" className="mb-4 flex flex-wrap gap-2">
        {QUEUES.map(([value, label, countKey]) => (
          <Link
            key={value}
            to={`/tickets?queue=${value}`}
            aria-current={queue === value ? 'page' : undefined}
            onClick={() => setPage(0)}
            className={`inline-flex items-center gap-2 rounded-lg border px-3 py-1.5 text-sm ${
              queue === value
                ? 'border-brand bg-brand/10 font-medium text-brand'
                : 'border-line bg-surface text-ink-soft'
            }`}
          >
            {label}
            {countKey && counts.data && (
              <span className="rounded-full bg-ground px-1.5 text-xs text-ink tabular-nums">
                {counts.data[countKey]}
              </span>
            )}
          </Link>
        ))}
      </nav>

      <Card>
        <div className="mb-3">
          <SearchBox
            label="Search tickets"
            placeholder="Number, subject, customer"
            value={query}
            onChange={(v) => {
              setQuery(v)
              setPage(0)
            }}
          />
        </div>
        <div className="mb-4 grid gap-3 sm:grid-cols-2 lg:grid-cols-5">
          <SelectField label="Status" value={filters.status} onChange={(e) => show({ status: e.target.value })}>
            <option value="">Any</option>
            {Object.entries(STATUSES).map(([v, s]) => (
              <option key={v} value={v}>
                {s.label}
              </option>
            ))}
          </SelectField>
          <SelectField label="Priority" value={filters.priority} onChange={(e) => show({ priority: e.target.value })}>
            <option value="">Any</option>
            {Object.entries(PRIORITIES).map(([v, p]) => (
              <option key={v} value={v}>
                {p.label}
              </option>
            ))}
          </SelectField>
          <SelectField label="Team" value={filters.team} onChange={(e) => show({ team: e.target.value })}>
            <option value="">Any</option>
            {(teams.data?.teams ?? [])
              .filter((t) => !t.archived)
              .map((t) => (
                <option key={t.id} value={t.id}>
                  {t.name}
                </option>
              ))}
          </SelectField>
          <SelectField label="Assignee" value={filters.assignee} onChange={(e) => show({ assignee: e.target.value })}>
            <option value="">Anyone</option>
            {(staff.data ?? []).map((s) => (
              <option key={s.userId} value={s.userId}>
                {s.fullName}
              </option>
            ))}
          </SelectField>
          <SelectField label="Sort by" value={sort} onChange={(e) => show({ sort: e.target.value })}>
            <option value="UPDATED">Recently updated</option>
            <option value="PRIORITY">Priority, then oldest</option>
            <option value="OLDEST">Oldest first</option>
            <option value="CREATED">Newest first</option>
          </SelectField>
        </div>

        {tickets.isError && <Alert tone="error">{tickets.error.message}</Alert>}
        {tickets.isPending && <InlineLoader />}
        {tickets.data?.items.length === 0 && (
          <EmptyState icon={Inbox} title="Nothing in this queue">
            {queue === 'MINE' ? 'No open tickets are assigned to you.' : 'Try another queue or clear the filters.'}
          </EmptyState>
        )}
        {tickets.data?.items.length > 0 && (
          <>
            <div className="-mx-5 overflow-x-auto" aria-busy={tickets.isFetching}>
              <table className="w-full min-w-[52rem] text-sm">
                <caption className="sr-only">Tickets</caption>
                <thead className="border-y border-line text-left text-ink-soft">
                  <tr>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Ticket
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Customer
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Status
                    </th>
                    <th scope="col" className="px-3 py-2 font-medium">
                      Team and assignee
                    </th>
                    <th scope="col" className="px-5 py-2 font-medium">
                      Updated
                    </th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-line">
                  {tickets.data.items.map((t) => (
                    <tr key={t.id}>
                      <td className="px-5 py-2.5">
                        <Link to={`/tickets/${t.id}`} className="font-medium text-brand underline">
                          {t.subject}
                        </Link>
                        <span className="block text-xs text-ink-soft">
                          <span className="font-mono">{t.number}</span>
                          {t.category && ` · ${t.category.name}`}
                          {t.tags.length > 0 && ` · ${t.tags.map((g) => `#${g}`).join(' ')}`}
                        </span>
                      </td>
                      <td className="px-3 py-2.5">
                        {t.requester.name}
                        {t.company && <span className="block text-xs text-ink-soft">{t.company.name}</span>}
                      </td>
                      <td className="px-3 py-2.5">
                        <span className="inline-flex flex-wrap gap-1.5">
                          <Badge tone={STATUSES[t.status].tone}>{STATUSES[t.status].label}</Badge>
                          {(t.priority === 'HIGH' || t.priority === 'URGENT') && (
                            <Badge tone={PRIORITIES[t.priority].tone}>{PRIORITIES[t.priority].label}</Badge>
                          )}
                          {t.sla && (
                            <Badge tone={SLA_STATES[t.sla].tone}>
                              <Clock aria-hidden="true" className="mr-1 size-3" />
                              {SLA_STATES[t.sla].label}
                            </Badge>
                          )}
                        </span>
                      </td>
                      <td className="px-3 py-2.5">
                        {t.team?.name ?? <span className="text-ink-soft">No team</span>}
                        <span className="block text-xs text-ink-soft">{t.assignee?.name ?? 'Unassigned'}</span>
                      </td>
                      <td className="px-5 py-2.5 whitespace-nowrap text-ink-soft">{formatDateTime(t.updatedAt)}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <Pagination
              page={tickets.data.page}
              totalPages={tickets.data.totalPages}
              totalItems={tickets.data.totalItems}
              noun="ticket"
              onChange={setPage}
            />
          </>
        )}
      </Card>
    </>
  )
}
