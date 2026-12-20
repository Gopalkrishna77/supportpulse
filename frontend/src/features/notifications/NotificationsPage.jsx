import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { Bell } from 'lucide-react'
import { useState } from 'react'
import { Link, NavLink } from 'react-router'

import { Alert, Button, Card, EmptyState, InlineLoader, PageHeader } from '../../components/ui.jsx'
import { api } from '../../lib/api.js'
import { formatDateTime } from '../../lib/labels.js'

export const KINDS = {
  ASSIGNED: 'A ticket is assigned to me',
  CUSTOMER_REPLIED: 'A customer replies on my ticket',
  SLA_WARNING: 'A target is nearly due',
  SLA_BREACHED: 'A target is overdue',
  ESCALATED: 'An escalation rule needs a team lead',
}

export function useNotifications() {
  return useQuery({
    queryKey: ['notifications'],
    queryFn: () => api('/api/v1/notifications'),
    refetchInterval: 30_000,
  })
}

/** The bell in the sidebar: a link to the notifications, with the unread count. */
export function NotificationBell({ onNavigate }) {
  const { data } = useNotifications()
  const unread = data?.unread ?? 0
  return (
    <NavLink
      to="/notifications"
      onClick={onNavigate}
      aria-label={unread ? `Notifications, ${unread} unread` : 'Notifications'}
      className="relative inline-flex size-10 items-center justify-center rounded-lg text-ink-soft hover:bg-ground hover:text-ink"
    >
      <Bell aria-hidden="true" className="size-5" />
      {unread > 0 && (
        <span
          aria-hidden="true"
          className="absolute top-1 right-1 min-w-4.5 rounded-full bg-brand px-1 text-center text-[0.6875rem] leading-4.5 font-semibold text-on-brand tabular-nums"
        >
          {unread > 99 ? '99+' : unread}
        </span>
      )}
    </NavLink>
  )
}

/** The signed-in person's notifications, newest first, and how they want to receive them. */
export function NotificationsPage() {
  const queryClient = useQueryClient()
  const inbox = useNotifications()
  const read = useMutation({
    mutationFn: (path) => api(`/api/v1/notifications/${path}`, { method: 'POST' }),
    onSuccess: () => queryClient.invalidateQueries({ queryKey: ['notifications'] }),
  })
  return (
    <>
      <PageHeader
        title="Notifications"
        description="Assignments, customer replies and service-level alerts for you. The latest 50 are kept here."
        actions={
          inbox.data?.unread > 0 && (
            <Button variant="secondary" loading={read.isPending} onClick={() => read.mutate('read-all')}>
              Mark all as read
            </Button>
          )
        }
      />
      {inbox.isPending && <InlineLoader />}
      {inbox.isError && <Alert tone="error">{inbox.error.message}</Alert>}
      {inbox.data && (
        <Card className="mb-6">
          {inbox.data.items.length === 0 ? (
            <EmptyState icon={Bell} title="Nothing yet">
              You’ll see tickets assigned to you, customer replies and service-level alerts here.
            </EmptyState>
          ) : (
            <ul className="-my-1 divide-y divide-line">
              {inbox.data.items.map((n) => (
                <li key={n.id} className="flex flex-wrap items-start justify-between gap-3 py-3 text-sm">
                  <span className="min-w-0">
                    {!n.read && (
                      <span
                        className="mr-2 inline-block size-2 rounded-full bg-brand align-middle"
                        aria-hidden="true"
                      />
                    )}
                    {n.ticketId ? (
                      <Link
                        to={`/tickets/${n.ticketId}`}
                        onClick={() => !n.read && read.mutate(`${n.id}/read`)}
                        className={`text-brand underline ${n.read ? '' : 'font-semibold'}`}
                      >
                        {n.title}
                      </Link>
                    ) : (
                      <span className={n.read ? '' : 'font-semibold'}>{n.title}</span>
                    )}
                    {!n.read && <span className="sr-only">(unread)</span>}
                    {n.body && <span className="block truncate text-ink-soft">{n.body}</span>}
                  </span>
                  <span className="flex items-center gap-3">
                    <time dateTime={n.createdAt} className="text-ink-soft">
                      {formatDateTime(n.createdAt)}
                    </time>
                    {!n.read && (
                      <button
                        type="button"
                        className="cursor-pointer text-brand underline"
                        aria-label={`Mark as read: ${n.title}`}
                        onClick={() => read.mutate(`${n.id}/read`)}
                      >
                        Mark as read
                      </button>
                    )}
                  </span>
                </li>
              ))}
            </ul>
          )}
        </Card>
      )}
      <NotificationSettings />
    </>
  )
}

function NotificationSettings() {
  const settings = useQuery({
    queryKey: ['notification-settings'],
    queryFn: () => api('/api/v1/notifications/settings'),
  })
  return (
    <Card title="How you’re told" description="Emails go to your sign-in address. Changes apply to you only.">
      {settings.isPending && <InlineLoader />}
      {settings.isError && <Alert tone="error">{settings.error.message}</Alert>}
      {settings.data && <SettingsForm initial={settings.data.settings} />}
    </Card>
  )
}

function SettingsForm({ initial }) {
  const queryClient = useQueryClient()
  const [rows, setRows] = useState(initial)
  const save = useMutation({
    mutationFn: (body) => api('/api/v1/notifications/settings', { method: 'PUT', body }),
    onSuccess: (data) => queryClient.setQueryData(['notification-settings'], data),
  })
  const toggle = (i, field) => (e) =>
    setRows((r) => r.map((row, j) => (j === i ? { ...row, [field]: e.target.checked } : row)))
  return (
    <form
      noValidate
      onSubmit={(e) => {
        e.preventDefault()
        save.mutate({ settings: rows })
      }}
    >
      {save.isError && (
        <Alert tone="error" className="mb-4">
          {save.error.message}
        </Alert>
      )}
      {save.isSuccess && (
        <Alert tone="success" className="mb-4">
          Saved.
        </Alert>
      )}
      <table className="w-full text-left text-sm">
        <thead className="text-ink-soft">
          <tr>
            <th scope="col" className="py-2 pr-3 font-medium">
              When
            </th>
            <th scope="col" className="px-3 py-2 text-center font-medium">
              In the app
            </th>
            <th scope="col" className="py-2 pl-3 text-center font-medium">
              By email
            </th>
          </tr>
        </thead>
        <tbody className="divide-y divide-line">
          {rows.map((r, i) => (
            <tr key={r.kind}>
              <th scope="row" className="py-2 pr-3 font-normal">
                {KINDS[r.kind]}
              </th>
              <td className="px-3 py-2 text-center">
                <input
                  type="checkbox"
                  aria-label={`${KINDS[r.kind]}: in the app`}
                  checked={r.inApp}
                  onChange={toggle(i, 'inApp')}
                />
              </td>
              <td className="py-2 pl-3 text-center">
                <input
                  type="checkbox"
                  aria-label={`${KINDS[r.kind]}: by email`}
                  checked={r.byEmail}
                  onChange={toggle(i, 'byEmail')}
                />
              </td>
            </tr>
          ))}
        </tbody>
      </table>
      <Button type="submit" className="mt-4" loading={save.isPending}>
        Save
      </Button>
    </form>
  )
}
