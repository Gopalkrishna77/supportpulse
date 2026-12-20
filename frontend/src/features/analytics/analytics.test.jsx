import { screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { describe, expect, it } from 'vitest'

import { mockApi, ownerMe, renderRoute } from '../../test/render.jsx'
import { hoursText, percent, shareText } from './figures.js'

const timing = (count, met, medianHours = null, p90Hours = null) => ({ count, met, medianHours, p90Hours })

const report = {
  weeks: 12,
  from: '2026-12-07',
  timeZone: 'Europe/London',
  ownTeamsOnly: false,
  teams: [{ id: 'g1', name: 'Customer Care' }],
  team: null,
  totals: {
    created: 14,
    resolved: 11,
    backlogNow: 5,
    overdueNow: 2,
    firstResponse: timing(10, 9, 2.4, 7.5),
    resolution: timing(0, 0),
    reopened: { resolved: 12, reopened: 3 },
    ratings: { good: 3, okay: 1, poor: 0 },
  },
  byWeek: [
    {
      start: '2026-12-07',
      partial: false,
      created: 9,
      resolved: 6,
      backlog: 4,
      firstResponse: timing(4, 3, 0.75, 1),
      resolution: timing(0, 0),
    },
    {
      start: '2026-12-14',
      partial: true,
      created: 5,
      resolved: 5,
      backlog: 5,
      firstResponse: timing(6, 6, 3, 4),
      resolution: timing(0, 0),
    },
  ],
  categories: [{ name: 'Billing', created: 14, medianResolutionHours: 12.4 }],
}

describe('figures as text', () => {
  it('reads well, and never invents a number from nothing', () => {
    expect(hoursText(0.75)).toBe('45 min')
    expect(hoursText(2.44)).toBe('2.4 h')
    expect(hoursText(12.4)).toBe('12 h')
    expect(hoursText(null)).toBe('–')
    expect(percent(0, 0)).toBe('–')
    expect(percent(2, 3)).toBe('67%')
    expect(shareText(0, 0, 'ratings')).toBe('No ratings in this period')
  })
})

describe('analytics page', () => {
  it('shows figures with their definitions, charts as tables, and exports what is shown', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': ownerMe,
      'GET /api/v1/notifications': { items: [], unread: 0 },
      'GET /api/v1/me/availability': { away: false },
      'GET /api/v1/analytics?weeks=12': report,
      'GET /api/v1/analytics?weeks=12&team=g1': report,
    })
    renderRoute('/analytics')
    const summary = await screen.findByRole('region', { name: 'Summary' })
    expect(within(summary).getByText('9 of 10 replies')).toBeInTheDocument()
    expect(within(summary).getByText('No resolutions in this period')).toBeInTheDocument()
    expect(within(summary).getByRole('link', { name: '2 overdue' })).toHaveAttribute('href', '/tickets?queue=AT_RISK')
    expect(within(summary).getAllByText(/A target still running isn’t counted yet/).length).toBeGreaterThan(0)

    await userEvent.click(screen.getByRole('button', { name: 'Show as table: In time each week' }))
    const table = screen.getByRole('region', { name: 'In time each week, as a table' })
    expect(within(table).getByRole('row', { name: /7 Dec 2026|Dec 7, 2026/ })).toHaveTextContent('75%–')
    expect(within(table).getByText(/so far/)).toBeInTheDocument()

    await userEvent.selectOptions(screen.getByLabelText('Team'), 'g1')
    expect(calls.some((c) => c.key === 'GET /api/v1/analytics?weeks=12&team=g1')).toBe(true)
    expect(screen.getByRole('link', { name: 'Tickets as CSV' })).toHaveAttribute(
      'href',
      '/api/v1/analytics/tickets.csv?weeks=12&team=g1',
    )
  })
})
