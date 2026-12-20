import { QueryClient, QueryClientProvider } from '@tanstack/react-query'
import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'

import { mockApi, ownerMe, renderRoute } from '../../test/render.jsx'
import { SlaCard } from '../tickets/SlaCard.jsx'
import { describeEvent } from '../tickets/labels.js'
import { describeActions, describeTrigger } from './EscalationRulesPage.jsx'
import { clock, describeHours, minutesOf } from './ServiceLevelsPage.jsx'

const policy = {
  warnPercent: 75,
  canEdit: true,
  targets: [
    { priority: 'URGENT', firstResponseMinutes: 60, resolutionMinutes: 480 },
    { priority: 'HIGH', firstResponseMinutes: 240, resolutionMinutes: 1440 },
    { priority: 'NORMAL', firstResponseMinutes: 480, resolutionMinutes: 2400 },
    { priority: 'LOW', firstResponseMinutes: null, resolutionMinutes: 4800 },
  ],
}

const london = {
  id: 'cal1',
  name: 'London office hours',
  timeZone: 'Europe/London',
  days: [1, 2, 3, 4, 5].map((weekday) => ({ weekday, opens: 480, closes: 1080 })),
  holidays: [{ day: '2026-12-25', name: 'Christmas Day' }],
  teams: [{ id: 'g1', name: 'Customer Care' }],
}

const calendars = {
  calendars: [london],
  teams: [
    { id: 'g1', name: 'Customer Care', calendarId: 'cal1' },
    { id: 'g2', name: 'Technical Support', calendarId: null },
  ],
  organizationTimeZone: 'Europe/London',
  canEdit: true,
}

const inbox = { items: [], unread: 0 }

// Saving sends the CSRF token from its cookie.
beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t; path=/'
})

describe('business hours wording', () => {
  it('groups neighbouring days and reads clock times both ways', () => {
    expect(describeHours(london.days)).toBe('Mon–Fri 08:00–18:00')
    expect(
      describeHours([
        { weekday: 1, opens: 540, closes: 1020 },
        { weekday: 2, opens: 540, closes: 1020 },
        { weekday: 6, opens: 600, closes: 1440 },
      ]),
    ).toBe('Mon–Tue 09:00–17:00, Sat 10:00–24:00')
    expect(describeHours([])).toBe('Never open')
    expect(clock(1440)).toBe('24:00')
    expect(minutesOf('08:30')).toBe(510)
    // A closing time of midnight is the end of the day, not its start.
    expect(minutesOf('00:00', true)).toBe(1440)
  })

  it('describes escalation rules and the events they leave', () => {
    const rule = {
      firesOn: 'BREACH',
      timerKind: 'RESOLUTION',
      onlyPriority: 'URGENT',
      onlyTeamName: 'Customer Care',
      notifyTeamLeads: true,
      markEscalated: true,
      raisePriority: false,
      moveToTeamName: 'Technical Support',
    }
    expect(describeTrigger(rule)).toBe('When the resolution target is overdue on an urgent ticket in Customer Care')
    expect(describeActions(rule)).toBe('mark it escalated, move it to Technical Support and tell the team leads')
    expect(describeTrigger({ firesOn: 'WARNING' })).toBe('When any target is nearly due')
    expect(describeEvent({ kind: 'SLA_BREACHED', to: 'FIRST_RESPONSE' })).toBe(
      'recorded that the first response target was missed',
    )
    expect(describeEvent({ kind: 'RULE', to: 'Resolution overdue: escalate' })).toBe(
      'applied the escalation rule “Resolution overdue: escalate”',
    )
  })
})

describe('service levels page', () => {
  it('saves targets in hours as minutes, with empty meaning no target', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/notifications': inbox,
      'GET /api/v1/sla/policy': policy,
      'GET /api/v1/calendars': calendars,
      'PUT /api/v1/sla/policy': policy,
    })
    renderRoute('/settings/service-levels')
    const urgent = await screen.findByLabelText('Urgent: first reply within (hours)')
    expect(urgent).toHaveValue('1')
    expect(screen.getByLabelText('Low: first reply within (hours)')).toHaveValue('')
    await userEvent.clear(urgent)
    await userEvent.type(urgent, '0.5')
    await userEvent.click(screen.getByRole('button', { name: 'Save targets' }))
    await screen.findByText('Targets saved.')
    const body = calls.find((c) => c.key === 'PUT /api/v1/sla/policy').body
    expect(body.warnPercent).toBe(75)
    expect(body.targets[0]).toEqual({ priority: 'URGENT', firstResponseMinutes: 30, resolutionMinutes: 480 })
    expect(body.targets[3].firstResponseMinutes).toBeNull()
  })

  it('refuses a target that isn’t a number of hours', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/notifications': inbox,
      'GET /api/v1/sla/policy': policy,
      'GET /api/v1/calendars': calendars,
    })
    renderRoute('/settings/service-levels')
    const high = await screen.findByLabelText('High: resolved within (hours)')
    await userEvent.clear(high)
    await userEvent.type(high, 'soon')
    await userEvent.click(screen.getByRole('button', { name: 'Save targets' }))
    expect(await screen.findByRole('alert')).toHaveTextContent('Enter each target in hours')
    expect(calls.some((c) => c.key.startsWith('PUT'))).toBe(false)
  })

  it('shows calendars and sets a team’s calendar', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/notifications': inbox,
      'GET /api/v1/sla/policy': policy,
      'GET /api/v1/calendars': calendars,
      'PUT /api/v1/teams/g2/calendar': { id: 'g2', name: 'Technical Support', calendarId: 'cal1' },
    })
    renderRoute('/settings/service-levels')
    const list = await screen.findByRole('region', { name: 'Business calendars' })
    expect(within(list).getByText(/Mon–Fri 08:00–18:00 · Europe\/London/)).toBeInTheDocument()
    expect(within(list).getByText(/Used by Customer Care/)).toBeInTheDocument()
    await userEvent.selectOptions(screen.getByLabelText('Business hours for Technical Support'), 'cal1')
    expect(calls.find((c) => c.key === 'PUT /api/v1/teams/g2/calendar').body).toEqual({ calendarId: 'cal1' })
  })

  it('edits a calendar’s days and holidays', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/notifications': inbox,
      'GET /api/v1/sla/policy': policy,
      'GET /api/v1/calendars': calendars,
      'PUT /api/v1/calendars/cal1': london,
    })
    renderRoute('/settings/service-levels')
    await screen.findAllByText('London office hours')
    await userEvent.click(screen.getByRole('button', { name: 'Edit London office hours' }))
    await userEvent.click(screen.getByLabelText('Saturday'))
    await userEvent.click(screen.getByRole('button', { name: 'Remove Christmas Day' }))
    await userEvent.type(screen.getByLabelText('Date'), '2027-01-01')
    await userEvent.type(screen.getByLabelText('Holiday name'), "New Year's Day")
    await userEvent.click(screen.getByRole('button', { name: 'Add holiday' }))
    await userEvent.click(screen.getByRole('button', { name: 'Save calendar' }))
    const body = calls.find((c) => c.key === 'PUT /api/v1/calendars/cal1').body
    expect(body.days.map((d) => d.weekday)).toEqual([1, 2, 3, 4, 5, 6])
    expect(body.days[5]).toEqual({ weekday: 6, opens: 540, closes: 1020 })
    expect(body.holidays).toEqual([{ day: '2027-01-01', name: "New Year's Day" }])
  })
})

describe('escalation rules page', () => {
  it('lists rules in words and adds one', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/notifications': inbox,
      'GET /api/v1/teams': { teams: [{ id: 'g1', name: 'Customer Care', archived: false }], canCreate: true },
      'GET /api/v1/escalation-rules': {
        canEdit: true,
        rules: [
          {
            id: 'r1',
            name: 'Resolution overdue: escalate',
            firesOn: 'BREACH',
            timerKind: 'RESOLUTION',
            onlyPriority: null,
            onlyTeamId: null,
            onlyTeamName: null,
            notifyTeamLeads: true,
            raisePriority: false,
            markEscalated: true,
            moveToTeamId: null,
            moveToTeamName: null,
            active: true,
          },
        ],
      },
      'POST /api/v1/escalation-rules': { id: 'r2' },
    })
    renderRoute('/settings/escalation-rules')
    expect(
      await screen.findByText('When the resolution target is overdue: mark it escalated and tell the team leads.'),
    ).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Add a rule' }))
    await userEvent.type(screen.getByLabelText('Name'), 'Urgent nearly due')
    await userEvent.selectOptions(screen.getByLabelText('Is'), 'WARNING')
    await userEvent.selectOptions(screen.getByLabelText('Only for priority'), 'URGENT')
    await userEvent.click(screen.getByLabelText('Mark the ticket escalated'))
    await userEvent.click(screen.getByRole('button', { name: 'Add rule' }))
    expect(calls.find((c) => c.key === 'POST /api/v1/escalation-rules').body).toMatchObject({
      name: 'Urgent nearly due',
      firesOn: 'WARNING',
      timerKind: null,
      onlyPriority: 'URGENT',
      onlyTeamId: null,
      notifyTeamLeads: true,
      markEscalated: true,
      moveToTeamId: null,
      active: true,
    })
  })
})

describe('notifications', () => {
  it('shows the unread count on the bell, and marks items read', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/notifications': {
        unread: 1,
        items: [
          {
            id: 'n1',
            kind: 'SLA_BREACHED',
            ticketId: 't1',
            title: 'Overdue: resolution on CH-1002',
            body: 'Payouts missing for 3 days',
            createdAt: '2026-12-20T09:00:00Z',
            read: false,
          },
        ],
      },
      'GET /api/v1/notifications/settings': {
        settings: [
          { kind: 'ASSIGNED', inApp: true, byEmail: true },
          { kind: 'SLA_WARNING', inApp: true, byEmail: false },
        ],
      },
      'POST /api/v1/notifications/n1/read': null,
      'PUT /api/v1/notifications/settings': {
        settings: [
          { kind: 'ASSIGNED', inApp: true, byEmail: false },
          { kind: 'SLA_WARNING', inApp: true, byEmail: false },
        ],
      },
    })
    renderRoute('/notifications')
    expect((await screen.findAllByRole('link', { name: 'Notifications, 1 unread' })).length).toBeGreaterThan(0)
    expect(await screen.findByRole('link', { name: 'Overdue: resolution on CH-1002' })).toHaveAttribute(
      'href',
      '/tickets/t1',
    )
    await userEvent.click(screen.getByRole('button', { name: 'Mark as read: Overdue: resolution on CH-1002' }))
    expect(calls.some((c) => c.key === 'POST /api/v1/notifications/n1/read')).toBe(true)

    await userEvent.click(await screen.findByLabelText('A ticket is assigned to me: by email'))
    await userEvent.click(screen.getByRole('button', { name: 'Save' }))
    await screen.findByText('Saved.')
    expect(calls.find((c) => c.key === 'PUT /api/v1/notifications/settings').body.settings[0]).toEqual({
      kind: 'ASSIGNED',
      inApp: true,
      byEmail: false,
    })
  })
})

describe('a ticket’s service level', () => {
  it('shows each timer’s use, due time and how it was worked out', async () => {
    mockApi({
      'GET /api/v1/tickets/t1/sla': {
        timers: [
          {
            kind: 'FIRST_RESPONSE',
            targetMinutes: 480,
            elapsedSeconds: 6 * 3600,
            state: 'WARNING',
            dueAt: '2026-12-21T15:00:00Z',
            stoppedAt: null,
            calendar: 'London office hours',
            explanation: ['Counted Fri 18 Dec, 17:00–18:00: 1 h', 'Not counted, closed: Sat 19 Dec, Sun 20 Dec.'],
          },
          {
            kind: 'RESOLUTION',
            targetMinutes: 2400,
            elapsedSeconds: 2400 * 60 + 900,
            state: 'BREACHED',
            dueAt: null,
            stoppedAt: null,
            calendar: 'London office hours',
            explanation: ['Used 40 h 15 m of 40 h. Overdue by 15 m.'],
          },
        ],
      },
    })
    render(
      <QueryClientProvider client={new QueryClient({ defaultOptions: { queries: { retry: false } } })}>
        <SlaCard t={{ id: 't1', version: 1 }} />
      </QueryClientProvider>,
    )
    const first = await screen.findByRole('progressbar', { name: 'First response: business time used' })
    expect(first).toHaveAttribute('aria-valuenow', '75')
    expect(first).toHaveAttribute('aria-valuetext', '6 h of 8 h')
    expect(screen.getByText('Due soon')).toBeInTheDocument()
    expect(screen.getByText('Overdue')).toBeInTheDocument()
    // Past the target, the bar stays full.
    expect(screen.getByRole('progressbar', { name: 'Resolution: business time used' })).toHaveAttribute(
      'aria-valuenow',
      '100',
    )
    expect(screen.getByText('Not counted, closed: Sat 19 Dec, Sun 20 Dec.')).toBeInTheDocument()
  })
})
