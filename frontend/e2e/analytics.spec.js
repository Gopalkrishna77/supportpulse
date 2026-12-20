import { readFileSync } from 'node:fs'

import { expect, test } from '@playwright/test'

test('the dashboard leads to analytics, which can be narrowed and exported', async ({ page }) => {
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })
  await expect(page.getByRole('region', { name: 'Last 4 weeks' })).toContainText('First reply in time')
  await page.getByRole('link', { name: 'See analytics' }).click()

  const summary = page.getByRole('region', { name: 'Summary' })
  await expect(summary).toContainText('Typical resolution')
  await page.getByLabel('Period').selectOption('26')
  await expect(page).toHaveURL(/weeks=26/)
  const created = page.getByRole('button', { name: 'Show as table: Created and resolved each week' })
  await created.click()
  const rows = page.getByRole('region', { name: 'Created and resolved each week, as a table' }).getByRole('row')
  await expect(rows).toHaveCount(27)

  await page.getByLabel('Team').selectOption({ label: 'Technical Support' })
  await expect(page).toHaveURL(/team=/)
  const download = page.waitForEvent('download')
  await page.getByRole('link', { name: 'Tickets as CSV' }).click()
  const csv = readFileSync(await (await download).path(), 'utf8')
  expect(csv.split('\r\n').length).toBeGreaterThan(50)
  expect(csv).toContain('Technical Support')
  expect(csv).not.toContain('Customer Care')
})
