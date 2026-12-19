import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { mockApi, ownerMe, problem, renderRoute } from '../../test/render.jsx'
import { describeEvent } from './labels.js'

const agentMe = {
  ...ownerMe,
  role: 'AGENT',
  permissions: ['WORK_TICKETS', 'WRITE_ARTICLES', 'VIEW_ANALYTICS'],
}

const ticket = {
  id: 't1',
  number: 'CH-1001',
  subject: 'Double bookings since this morning',
  description: 'Two patients were booked into the same slot.',
  status: 'NEW',
  priority: 'HIGH',
  channel: 'AGENT',
  requester: {
    id: 'k1',
    name: 'Claire Dubois',
    email: 'claire@maplegrove.example',
    companyId: 'c1',
    companyName: 'Maple Grove Dental',
  },
  team: { id: 'g1', name: 'Customer Care' },
  assignee: null,
  category: { id: 'cat1', name: 'Bookings & calendar' },
  tags: ['double-booking'],
  createdAt: '2026-12-19T08:00:00Z',
  updatedAt: '2026-12-19T08:00:00Z',
  resolvedAt: null,
  closedAt: null,
  version: 3,
  events: [
    { id: 1, kind: 'CREATED', from: null, to: 'AGENT', actor: 'Amelia Hart', at: '2026-12-19T08:00:00Z' },
    { id: 2, kind: 'PRIORITY', from: 'NORMAL', to: 'HIGH', actor: 'Amelia Hart', at: '2026-12-19T08:05:00Z' },
  ],
  otherTickets: [],
  nextStatuses: ['OPEN', 'PENDING', 'ESCALATED', 'RESOLVED'],
  canWork: true,
  canAssign: false,
  canTake: true,
  canHandBack: false,
}

const lookups = {
  'GET /api/v1/auth/me': agentMe,
  'GET /api/v1/staff': [{ userId: 'u1', fullName: 'Ada Owner', email: 'a@x', role: 'AGENT', teamIds: ['g1'] }],
  'GET /api/v1/teams': { teams: [{ id: 'g1', name: 'Customer Care', archived: false }], canCreate: false },
  'GET /api/v1/categories': {
    categories: [{ id: 'cat1', name: 'Bookings & calendar', teamId: 'g1', teamName: 'Customer Care', archived: false }],
    canEdit: false,
  },
}

describe('a ticket', () => {
  it('shows its history in words and lets an agent take it', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      ...lookups,
      'GET /api/v1/tickets/t1': ticket,
      'POST /api/v1/tickets/t1/assignments': (body) => ({
        ...ticket,
        status: 'OPEN',
        assignee: { id: body.assigneeId, name: 'Ada Owner' },
        version: 4,
        canTake: false,
        canHandBack: true,
      }),
    })
    renderRoute('/tickets/t1')
    const history = await screen.findByRole('region', { name: 'History' })
    expect(history).toHaveTextContent('Amelia Hart changed the priority from Normal to High')
    await userEvent.click(screen.getByRole('button', { name: 'Take it' }))
    expect(await screen.findByRole('button', { name: 'Hand back' })).toBeInTheDocument()
    expect(calls.find((c) => c.key.startsWith('POST')).body).toEqual({ version: 3, assigneeId: 'u1' })
  })

  it('sends only what changed, and explains when someone else got there first', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      ...lookups,
      'GET /api/v1/tickets/t1': ticket,
      'PATCH /api/v1/tickets/t1': problem(
        409,
        'Someone else changed this ticket a moment ago. Reload to see their change.',
        {
          code: 'stale',
        },
      ),
    })
    renderRoute('/tickets/t1')
    const details = await screen.findByRole('region', { name: 'Details' })
    await userEvent.selectOptions(within(details).getByLabelText('Status'), 'PENDING')
    expect(within(details).getByText('Waiting on the customer.')).toBeInTheDocument()
    await userEvent.clear(within(details).getByLabelText('Tags'))
    await userEvent.type(within(details).getByLabelText('Tags'), 'double-booking, urgent')
    await userEvent.click(within(details).getByRole('button', { name: 'Save changes' }))
    expect(await screen.findByText(/Someone else changed this ticket/)).toBeInTheDocument()
    expect(calls.find((c) => c.key.startsWith('PATCH')).body).toEqual({
      version: 3,
      status: 'PENDING',
      tags: ['double-booking', 'urgent'],
    })
  })
})

describe('history wording', () => {
  it('reads naturally for each kind of change', () => {
    expect(describeEvent({ kind: 'ASSIGNEE', from: null, to: 'Sofia Rossi' })).toBe('assigned it to Sofia Rossi')
    expect(describeEvent({ kind: 'ASSIGNEE', from: 'Sofia Rossi', to: null })).toBe('unassigned Sofia Rossi')
    expect(describeEvent({ kind: 'STATUS', from: 'RESOLVED', to: 'CLOSED' })).toBe(
      'changed the status from Resolved to Closed',
    )
    expect(describeEvent({ kind: 'TEAM', from: 'Customer Care', to: 'Technical Support' })).toBe(
      'moved it from Customer Care to Technical Support',
    )
  })
})
