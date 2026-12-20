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
  firstRespondedAt: null,
  mergedInto: null,
  mergedFrom: [],
  lastSeq: 7,
  conversation: [
    {
      id: 'opening-t1',
      seq: 0,
      kind: 'OPENING',
      visibility: 'PUBLIC',
      authorKind: 'CUSTOMER',
      authorName: 'Claire Dubois',
      body: 'Two patients were booked into the same slot.',
      at: '2026-12-19T08:00:00Z',
      files: [],
      delivery: null,
      fromTicket: null,
    },
    {
      id: 'm1',
      seq: 7,
      kind: 'MESSAGE',
      visibility: 'INTERNAL',
      authorKind: 'AGENT',
      authorName: 'Amelia Hart',
      body: 'Probably the new double-booking rule.',
      at: '2026-12-19T08:10:00Z',
      files: [{ id: 'f1', name: 'calendar.png', contentType: 'image/png', sizeBytes: 20480 }],
      delivery: null,
      fromTicket: null,
    },
  ],
}

const lookups = {
  'GET /api/v1/auth/me': agentMe,
  'GET /api/v1/staff': [{ userId: 'u1', fullName: 'Ada Owner', email: 'a@x', role: 'AGENT', teamIds: ['g1'] }],
  'GET /api/v1/teams': { teams: [{ id: 'g1', name: 'Customer Care', archived: false }], canCreate: false },
  'GET /api/v1/saved-replies': {
    items: [
      {
        id: 's1',
        title: 'Ask for a screenshot',
        body: 'Hi {{customer.firstName}}, could you send a screenshot? {{agent.firstName}}',
        shared: true,
        canEdit: false,
      },
    ],
    canShare: false,
  },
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

describe('the conversation', () => {
  it('marks internal notes and links their files', async () => {
    mockApi({ ...lookups, 'GET /api/v1/tickets/t1': ticket })
    renderRoute('/tickets/t1')
    const conversation = await screen.findByRole('region', { name: 'Conversation' })
    const note = within(conversation).getAllByRole('listitem')[1]
    expect(note).toHaveTextContent('Amelia Hart added an internal note')
    expect(note).toHaveTextContent('Internal')
    expect(within(note).getByRole('link', { name: /calendar.png/ })).toHaveAttribute(
      'href',
      '/api/v1/tickets/t1/attachments/f1',
    )
  })

  it('fills saved replies from the ticket, checks file sizes, and sends the reply with its next status', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      ...lookups,
      'GET /api/v1/tickets/t1': ticket,
      'POST /api/v1/tickets/t1/messages': () => ({ ticket, othersReplied: 1 }),
    })
    renderRoute('/tickets/t1')
    const composer = await screen.findByRole('region', { name: 'Reply to the customer' })
    expect(within(composer).getByText('Emailed to Claire Dubois (claire@maplegrove.example).')).toBeInTheDocument()
    await userEvent.selectOptions(await within(composer).findByLabelText(/Saved reply/), 's1')
    expect(within(composer).getByLabelText(/^Reply/)).toHaveValue('Hi Claire, could you send a screenshot? Ada')

    const big = new File([new Uint8Array(5 * 1024 * 1024 + 1)], 'huge.pdf', { type: 'application/pdf' })
    await userEvent.upload(within(composer).getByLabelText(/Attachments/), big)
    expect(within(composer).getByText('huge.pdf is larger than 5 MB.')).toBeInTheDocument()
    const small = new File(['%PDF-1.4'], 'invoice.pdf', { type: 'application/pdf' })
    await userEvent.upload(within(composer).getByLabelText(/Attachments/), small)

    await userEvent.selectOptions(within(composer).getByLabelText('Then'), 'PENDING')
    await userEvent.click(within(composer).getByRole('button', { name: 'Send reply' }))
    expect(await screen.findByText(/1 other message arrived while you were writing/)).toBeInTheDocument()
    const sent = calls.find((c) => c.key.startsWith('POST')).body
    expect(sent.get('visibility')).toBe('PUBLIC')
    expect(sent.get('afterStatus')).toBe('PENDING')
    expect(sent.get('lastSeenSeq')).toBe('7')
    expect(sent.getAll('files').map((f) => f.name)).toEqual(['invoice.pdf'])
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
