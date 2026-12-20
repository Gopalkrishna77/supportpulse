import { expect, test } from '@playwright/test'

test('service levels: the at-risk queue, a ticket’s timers, the setup pages and notifications', async ({ page }) => {
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  // The demo's history has overdue tickets, found by the check that ran when it was made.
  await page.goto('/tickets?queue=AT_RISK')
  const rows = page.getByRole('table', { name: 'Tickets' }).getByRole('row')
  await expect(rows.nth(1)).toBeVisible()
  await expect(page.getByRole('table', { name: 'Tickets' })).toContainText(/Overdue|Due soon/)

  // Each timer explains itself, in the team's own business hours.
  await rows.nth(1).getByRole('link').first().click()
  const sla = page.getByRole('region', { name: 'Service level' })
  await expect(sla.getByRole('progressbar').first()).toBeVisible()
  await sla.getByText('How this was worked out').first().click()
  await expect(sla).toContainText(/Clock: (London|Toronto) office hours, Mon–Fri/)
  await expect(sla).toContainText(/Used .* of /)

  // The setup pages show the demo's targets, calendars and rules.
  await page.goto('/settings/service-levels')
  await expect(page.getByLabel('Urgent: first reply within (hours)')).toHaveValue('1')
  await expect(page.getByLabel('Business hours for Customer Care')).toHaveValue(/.+/)
  await expect(page.getByRole('region', { name: 'Business calendars' })).toContainText('Mon–Fri 08:00–18:00')
  await page.goto('/settings/escalation-rules')
  await expect(page.getByText('Resolution overdue: escalate')).toBeVisible()
  await expect(
    page.getByText('When the resolution target is overdue: mark it escalated and tell the team leads.'),
  ).toBeVisible()

  // The visitor was assigned tickets in the demo's history, so the bell has news.
  const bell = page.getByRole('link', { name: /^Notifications, \d+ unread$/ }).first()
  await expect(bell).toBeVisible()
  await bell.click()
  await expect(page.getByRole('heading', { name: 'Notifications' })).toBeVisible()
  await page.getByRole('button', { name: 'Mark all as read' }).click()
  await expect(page.getByRole('link', { name: 'Notifications', exact: true }).first()).toBeVisible()
})
