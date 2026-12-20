import { screen } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'

import { describeAuditEvent } from '../../lib/labels.js'
import { mockApi, ownerMe, renderRoute } from '../../test/render.jsx'

const shell = {
  'GET /api/v1/auth/me': ownerMe,
  'GET /api/v1/notifications': { items: [], unread: 0 },
  'GET /api/v1/me/availability': { userId: 'u1', away: false, awaySince: null },
}

const team = {
  id: 'g1',
  name: 'Customer Care',
  description: null,
  archived: false,
  openTickets: 3,
  canEdit: true,
  assignmentMode: 'MANUAL',
  members: [{ userId: 'u2', fullName: 'Lucas Moreau', role: 'AGENT', away: true }],
}

const inbound = {
  webhookUrl: 'https://api.example.test/api/v1/inbound/email/o1',
  secret: 'the-signing-secret',
  defaultTeamId: null,
  emails: [],
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t; path=/'
})

describe('incoming email', () => {
  const handlers = {
    ...shell,
    'GET /api/v1/inbound': inbound,
    'GET /api/v1/teams': { teams: [team], canCreate: true },
    'GET /api/v1/tickets?queue=ALL&size=100': {
      items: [{ id: 't1', number: 'CH-1001', subject: 'Card declined', requester: { id: 'k1', name: 'Rosa Diaz' } }],
    },
    'GET /api/v1/tickets/t1': { requester: { email: 'rosa@lakeside.example' } },
  }

  it('sends a reply as the ticket’s requester, then delivers the same email again', async () => {
    const calls = mockApi({
      ...handlers,
      'POST /api/v1/inbound/simulate': (body) => ({
        result: 'ADDED',
        detail: body.resendMessageId ? 'Already received; nothing was done again.' : 'Added to CH-1001.',
        ticketId: 't1',
        ticketNumber: 'CH-1001',
        duplicate: Boolean(body.resendMessageId),
        messageId: '<m1@lakeside.example>',
      }),
    })
    renderRoute('/settings/incoming-email')
    await screen.findByRole('option', { name: /CH-1001/ })
    await userEvent.selectOptions(screen.getByLabelText('Is it a reply?'), 't1')
    await screen.findByDisplayValue('rosa@lakeside.example')
    await userEvent.type(screen.getByLabelText('Message'), 'The Visa one.')
    await userEvent.click(screen.getByRole('button', { name: 'Send email' }))
    expect(await screen.findByText(/Added to CH-1001/)).toBeInTheDocument()
    expect(calls.find((c) => c.key === 'POST /api/v1/inbound/simulate').body).toMatchObject({
      fromEmail: 'rosa@lakeside.example',
      text: 'The Visa one.',
      replyToTicketId: 't1',
      keepNumberInSubject: true,
      automatic: false,
    })
    await userEvent.click(screen.getByRole('button', { name: 'Deliver the same email again' }))
    expect(await screen.findByText('Duplicate.')).toBeInTheDocument()
    expect(calls.filter((c) => c.key === 'POST /api/v1/inbound/simulate')[1].body.resendMessageId).toBe(
      '<m1@lakeside.example>',
    )
  })

  it('hides the secret, and asks before replacing it', async () => {
    const calls = mockApi({ ...handlers, 'POST /api/v1/inbound/secret': { ...inbound, secret: 'a-new-secret' } })
    renderRoute('/settings/incoming-email')
    await screen.findByText(inbound.webhookUrl)
    expect(screen.queryByText('the-signing-secret')).not.toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Show secret' }))
    expect(screen.getByText('the-signing-secret')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Replace the secret' }))
    expect(calls.some((c) => c.key === 'POST /api/v1/inbound/secret')).toBe(false)
    await userEvent.click(screen.getByRole('button', { name: 'Replace it now' }))
    expect(await screen.findByText('a-new-secret')).toBeInTheDocument()
  })
})

describe('availability and assignment', () => {
  it('sets how a team gives out tickets, who is available, and your own availability', async () => {
    const calls = mockApi({
      ...shell,
      'GET /api/v1/teams': { teams: [team], canCreate: true },
      'GET /api/v1/staff': [],
      'PUT /api/v1/teams/g1/assignment': { ...team, assignmentMode: 'ROUND_ROBIN' },
      'PUT /api/v1/staff/u2/availability': { userId: 'u2', away: false },
      'PUT /api/v1/me/availability': { userId: 'u1', away: true },
    })
    renderRoute('/settings/teams')
    expect(await screen.findByText('Away')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Edit' }))
    await userEvent.selectOptions(screen.getByLabelText('New tickets'), 'ROUND_ROBIN')
    await userEvent.click(screen.getByLabelText('Lucas Moreau is available'))
    await userEvent.click(screen.getByLabelText('Available for new tickets'))
    expect(await screen.findByText(/You’re away/)).toBeInTheDocument()
    const body = (key) => calls.find((c) => c.key === key).body
    expect(body('PUT /api/v1/teams/g1/assignment')).toEqual({ mode: 'ROUND_ROBIN' })
    expect(body('PUT /api/v1/staff/u2/availability')).toEqual({ away: false })
    expect(body('PUT /api/v1/me/availability')).toEqual({ away: true })
  })

  it('says in the audit log what each rule did', () => {
    expect(
      describeAuditEvent({ action: 'ticket.assigned', details: { number: 'CH-1', to: 'Sofia', rule: 'round robin' } }),
    ).toBe('assigned CH-1 to Sofia by round robin')
    expect(
      describeAuditEvent({ action: 'email.ticket_created', details: { number: 'CH-2', followUpOf: 'CH-1' } }),
    ).toBe('opened CH-2 from an email, following CH-1')
  })
})
