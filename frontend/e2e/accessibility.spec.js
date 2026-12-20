import { AxeBuilder } from '@axe-core/playwright'
import { expect, test } from '@playwright/test'

const PAGES = [
  '/',
  '/settings/organization',
  '/settings/team',
  '/settings/emails',
  '/settings/audit',
  '/settings/service-levels',
  '/settings/escalation-rules',
  '/notifications',
  '/settings/teams',
  '/settings/classification',
  '/analytics?weeks=26',
  '/knowledge',
  '/knowledge/new',
  '/settings/incoming-email',
  '/tickets?queue=AWAY',
  '/tickets?queue=AT_RISK',
]

/** Serious accessibility problems (WCAG 2.1 A and AA) on the page that is open. */
async function problems(page) {
  const { violations } = await new AxeBuilder({ page }).withTags(['wcag2a', 'wcag2aa', 'wcag21a', 'wcag21aa']).analyze()
  return violations.map((v) => `${v.id}: ${v.nodes.map((n) => n.target.join(' ')).join(' | ')}`)
}

for (const colorScheme of ['light', 'dark']) {
  test(`every page passes the accessibility checks in ${colorScheme} mode`, async ({ page }) => {
    test.setTimeout(300_000)
    await page.emulateMedia({ colorScheme, reducedMotion: 'reduce' })
    await page.goto('/login')
    await expect(page.getByRole('heading', { name: 'Sign in' })).toBeVisible()
    expect.soft(await problems(page), '/login').toEqual([])
    await page.getByRole('button', { name: 'Try the live demo' }).click()
    await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

    const tickets = await (await page.request.get('/api/v1/tickets?queue=ALL&size=100')).json()
    const companies = await (await page.request.get('/api/v1/companies?size=1')).json()
    const contacts = await (await page.request.get('/api/v1/contacts?size=1')).json()
    const articles = await (await page.request.get('/api/v1/articles')).json()
    const published = articles.items.find((a) => a.state === 'PUBLISHED').id
    const emailed = tickets.items.find((t) => t.subject.startsWith('Importing patients')).id
    const details = [
      `/knowledge/${published}`,
      `/knowledge/${articles.items.find((a) => a.state === 'CHANGED').id}`,
      `/tickets/${emailed}`,
      `/tickets/${tickets.items.find((t) => t.status === 'ESCALATED').id}`,
      `/tickets/${tickets.items.find((t) => t.status === 'CLOSED').id}`,
      `/customers/companies/${companies.items[0].id}`,
      `/customers/contacts/${contacts.items[0].id}`,
    ]
    for (const path of [...PAGES, ...details]) {
      await page.goto(path)
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
      await page.waitForLoadState('networkidle')
      expect.soft(await problems(page), path).toEqual([])
    }

    // The customer portal, as the demo's sample customer.
    await page.goto('/')
    await page.getByRole('button', { name: 'See the customer portal as Rosa Diaz' }).click()
    await expect(page.getByRole('heading', { name: 'My requests' })).toBeVisible()
    const mine = await (await page.request.get('/api/v1/portal/tickets?status=ALL')).json()
    for (const path of [
      '/portal',
      '/portal/new',
      '/portal/help',
      `/portal/help/${published}`,
      ...mine.items.map((t) => `/portal/tickets/${t.id}`),
    ]) {
      await page.goto(path)
      await expect(page.getByRole('heading', { level: 1 })).toBeVisible()
      await page.waitForLoadState('networkidle')
      expect.soft(await problems(page), path).toEqual([])
    }
  })
}
