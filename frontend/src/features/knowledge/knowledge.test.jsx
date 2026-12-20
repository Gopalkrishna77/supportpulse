import { render, screen, within } from '@testing-library/react'
import userEvent from '@testing-library/user-event'
import { beforeEach, describe, expect, it } from 'vitest'

import { mockApi, ownerMe, renderRoute } from '../../test/render.jsx'
import { describeSuggestion } from '../setup/ClassificationRulesPage.jsx'
import { ArticleBody } from './ArticleBody.jsx'

const shell = {
  'GET /api/v1/auth/me': ownerMe,
  'GET /api/v1/notifications': { items: [], unread: 0 },
  'GET /api/v1/me/availability': { userId: 'u1', away: false, awaySince: null },
  'GET /api/v1/categories': { categories: [{ id: 'c1', name: 'Billing', archived: false }], canEdit: true },
}

const article = {
  id: 'a1',
  title: 'Refund a class pass',
  body: 'Open **Payments**.',
  categoryId: 'c1',
  category: 'Billing',
  state: 'CHANGED',
  version: 4,
  updatedAt: '2026-12-20T09:00:00Z',
  updatedBy: 'Aga Agent',
  helpful: 2,
  notHelpful: 1,
  versions: [{ number: 1, title: 'Refunds', publishedBy: 'Lee Lead', publishedAt: '2026-12-19T09:00:00Z', live: true }],
  canEdit: true,
  canPublish: true,
  canDelete: false,
}

beforeEach(() => {
  document.cookie = 'XSRF-TOKEN=t; path=/'
})

describe('article text', () => {
  it('shows headings, lists, bold and links, and never runs what is written', () => {
    const { container } = render(
      <ArticleBody
        text={
          '## Steps\n1. Open **Payments**\n2. Choose Refund\n\n- one\n\nSee [our site](https://example.test/x), ' +
          '[bad](javascript:alert(1)) <img src=x onerror=alert(1)>'
        }
      />,
    )
    expect(screen.getByRole('heading', { name: 'Steps' })).toBeInTheDocument()
    expect(container.querySelectorAll('ol li')).toHaveLength(2)
    expect(container.querySelectorAll('ul li')).toHaveLength(1)
    expect(screen.getByText('Payments').tagName).toBe('STRONG')
    expect(screen.getAllByRole('link')).toHaveLength(1)
    expect(screen.getByRole('link')).toHaveAttribute('href', 'https://example.test/x')
    expect(container.querySelector('img')).toBeNull()
  })
})

describe('knowledge base', () => {
  it('says when customers see an older version, and publishes the edits', async () => {
    const calls = mockApi({
      ...shell,
      'GET /api/v1/articles/a1': article,
      'GET /api/v1/articles?q=': { items: [], canWrite: true },
      'POST /api/v1/articles/a1/publish': { ...article, state: 'PUBLISHED', version: 5 },
    })
    renderRoute('/knowledge/a1')
    expect(await screen.findByText(/Customers still see the one published before/)).toBeInTheDocument()
    expect(screen.getByText('It helped 2 of the 3 customers who answered.')).toBeInTheDocument()
    await userEvent.click(screen.getByRole('button', { name: 'Publish the edits' }))
    expect(await screen.findByText('Published')).toBeInTheDocument()
    expect(calls.find((c) => c.key === 'POST /api/v1/articles/a1/publish').body).toEqual({ version: 4 })
    expect(screen.queryByRole('button', { name: /Publish/ })).not.toBeInTheDocument()
  })

  it('saves edits with the version they were based on', async () => {
    const calls = mockApi({
      ...shell,
      'GET /api/v1/articles/a1': article,
      'GET /api/v1/articles?q=': { items: [], canWrite: true },
      'PUT /api/v1/articles/a1': { ...article, title: 'Refund a pass', version: 5 },
    })
    renderRoute('/knowledge/a1')
    await userEvent.click(await screen.findByRole('button', { name: 'Edit' }))
    await userEvent.clear(screen.getByLabelText('Title'))
    await userEvent.type(screen.getByLabelText('Title'), 'Refund a pass')
    await userEvent.click(screen.getByRole('button', { name: 'Save draft' }))
    expect(await screen.findByRole('heading', { name: 'Refund a pass' })).toBeInTheDocument()
    expect(calls.find((c) => c.key === 'PUT /api/v1/articles/a1').body).toEqual({
      title: 'Refund a pass',
      body: 'Open **Payments**.',
      categoryId: 'c1',
      version: 4,
    })
  })
})

describe('help centre', () => {
  const customer = { ...ownerMe, role: 'CUSTOMER', permissions: ['USE_PORTAL'] }

  it('groups articles and takes an answer', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': customer,
      'GET /api/v1/portal/articles?q=': [
        { id: 'a1', title: 'Refund a class pass', summary: 'Open Payments.', category: 'Billing' },
        { id: 'a2', title: 'Opening hours', summary: 'When we are here.', category: null },
      ],
      'GET /api/v1/portal/articles/a1': {
        id: 'a1',
        title: 'Refund a class pass',
        body: 'Open **Payments**.',
        category: 'Billing',
        publishedAt: '2026-12-19T09:00:00Z',
        helpful: null,
      },
      'PUT /api/v1/portal/articles/a1/feedback': null,
    })
    renderRoute('/portal/help')
    const billing = await screen.findByRole('region', { name: 'Billing' })
    expect(screen.getByRole('region', { name: 'More' })).toBeInTheDocument()
    await userEvent.click(within(billing).getByRole('link', { name: 'Refund a class pass' }))
    await userEvent.click(await screen.findByRole('button', { name: 'No' }))
    expect(await screen.findByText(/Sorry about that/)).toBeInTheDocument()
    expect(calls.find((c) => c.key.startsWith('PUT')).body).toEqual({ helpful: false })
  })

  it('suggests articles while a request is being written', async () => {
    const calls = mockApi({
      'GET /api/v1/auth/me': customer,
      'GET /api/v1/portal/topics': [],
      'POST /api/v1/portal/articles/suggest': [{ id: 'a1', title: 'Refund a class pass', summary: '', category: null }],
    })
    renderRoute('/portal/new')
    await userEvent.type(await screen.findByLabelText('Subject'), 'Refund a pass')
    const link = await screen.findByRole('link', { name: /Refund a class pass/ }, { timeout: 3000 })
    expect(link).toHaveAttribute('href', '/portal/help/a1')
    // Asked once after a pause, not for every letter.
    expect(calls.filter((c) => c.key.endsWith('/suggest'))).toHaveLength(1)
  })
})

describe('classification rules', () => {
  it('describes and adds a rule', async () => {
    expect(describeSuggestion({ category: 'Billing', priority: 'HIGH', tags: ['refund'] })).toBe(
      'category Billing, High priority and #refund',
    )
    const calls = mockApi({
      ...shell,
      'GET /api/v1/classification-rules': { rules: [], canEdit: true },
      'POST /api/v1/classification-rules': { id: 'r1' },
    })
    renderRoute('/settings/classification')
    await userEvent.click(await screen.findByRole('button', { name: 'Add a rule' }))
    await userEvent.type(screen.getByLabelText('Name'), 'Money')
    await userEvent.type(screen.getByLabelText('Words or phrases to look for'), 'refund*{enter}charged twice')
    await userEvent.selectOptions(screen.getByLabelText('Priority'), 'HIGH')
    await userEvent.type(screen.getByLabelText('Tags, with commas'), 'money, refund')
    await userEvent.click(screen.getByRole('button', { name: 'Add rule' }))
    expect(calls.find((c) => c.key === 'POST /api/v1/classification-rules').body).toEqual({
      name: 'Money',
      words: ['refund*', 'charged twice'],
      categoryId: null,
      priority: 'HIGH',
      tags: ['money', 'refund'],
      active: true,
    })
  })
})
