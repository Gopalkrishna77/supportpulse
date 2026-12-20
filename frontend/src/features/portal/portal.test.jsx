import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { mockApi, ownerMe, renderRoute } from '../../test/render.jsx'

const customerMe = {
  ...ownerMe,
  user: { id: 'u9', fullName: 'Rosa Diaz', email: 'rosa@lakeside.example' },
  role: 'CUSTOMER',
  permissions: ['USE_PORTAL'],
}

const profile = {
  name: 'Rosa Diaz',
  email: 'rosa@lakeside.example',
  companyName: 'Lakeside Yoga',
  organizationName: 'Acme Support',
}

const request = {
  id: 't1',
  number: 'CH-1005',
  subject: 'Refund a class pass',
  status: 'RESOLVED',
  createdAt: '2026-12-18T09:00:00Z',
  updatedAt: '2026-12-19T09:00:00Z',
  conversation: [
    {
      id: 'opening-t1',
      seq: 0,
      kind: 'OPENING',
      visibility: 'PUBLIC',
      authorKind: 'CUSTOMER',
      authorName: 'Rosa Diaz',
      body: 'A client bought a pass by mistake.',
      at: '2026-12-18T09:00:00Z',
      files: [],
      delivery: null,
      fromTicket: null,
    },
    {
      id: 'm1',
      seq: 3,
      kind: 'MESSAGE',
      visibility: 'PUBLIC',
      authorKind: 'AGENT',
      authorName: 'Lucas Moreau',
      body: 'Refunded today.',
      at: '2026-12-18T10:00:00Z',
      files: [{ id: 'f1', name: 'refund.pdf', contentType: 'application/pdf', sizeBytes: 2048 }],
      delivery: null,
      fromTicket: null,
    },
  ],
  mergedInto: null,
  rating: null,
  canReply: true,
  canRate: true,
}

describe('the customer portal', () => {
  it('takes customers away from the help desk, and lists their requests in their terms', async () => {
    mockApi({
      'GET /api/v1/auth/me': customerMe,
      'GET /api/v1/portal/profile': profile,
      'GET /api/v1/portal/tickets?status=OPEN&page=0': {
        items: [
          {
            id: 't2',
            number: 'CH-1009',
            subject: 'Reminder timing',
            status: 'PENDING',
            createdAt: '2026-12-18T09:00:00Z',
            updatedAt: '2026-12-19T09:00:00Z',
          },
        ],
        page: 0,
        totalPages: 1,
        totalItems: 1,
      },
    })
    const router = renderRoute('/tickets')
    expect(await screen.findByRole('heading', { name: 'My requests' })).toBeInTheDocument()
    expect(router.state.location.pathname).toBe('/portal')
    expect(await screen.findByText('Waiting for your reply')).toBeInTheDocument()
    expect(await screen.findByText('Signed in as Rosa Diaz (rosa@lakeside.example).')).toBeInTheDocument()
  })

  it('shows the conversation as theirs, with files from the portal, and takes a rating', async () => {
    document.cookie = 'XSRF-TOKEN=t; path=/'
    const calls = mockApi({
      'GET /api/v1/auth/me': customerMe,
      'GET /api/v1/portal/tickets/t1': request,
      'POST /api/v1/portal/tickets/t1/rating': (body) => ({
        ...request,
        canRate: false,
        rating: { score: body.score, comment: body.comment, at: '2026-12-19T10:00:00Z' },
      }),
    })
    renderRoute('/portal/tickets/t1')
    const conversation = await screen.findByRole('region', { name: 'Conversation' })
    expect(within(conversation).getAllByRole('listitem')[0]).toHaveTextContent('You wrote')
    expect(within(conversation).getByRole('link', { name: /refund.pdf/ })).toHaveAttribute(
      'href',
      '/api/v1/portal/tickets/t1/attachments/f1',
    )
    expect(screen.queryByText(/Internal/)).not.toBeInTheDocument()

    const rating = screen.getByRole('region', { name: 'How did we do?' })
    expect(within(rating).getByRole('button', { name: 'Send rating' })).toBeDisabled()
    await userEvent.click(within(rating).getByLabelText('Good'))
    await userEvent.type(within(rating).getByLabelText(/Anything to add/), 'Quick, thanks!')
    await userEvent.click(within(rating).getByRole('button', { name: 'Send rating' }))
    expect(await screen.findByRole('region', { name: 'Your rating' })).toHaveTextContent('Good')
    expect(calls.find((c) => c.key.startsWith('POST')).body).toEqual({ score: 'GOOD', comment: 'Quick, thanks!' })
  })
})
