import { expect, test } from '@playwright/test'

test('an agent works a ticket from the queue and raises a new one for a new customer', async ({ page }) => {
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  await page.getByRole('link', { name: 'Tickets', exact: true }).first().click()
  await expect(page.getByRole('heading', { name: 'Tickets', exact: true })).toBeVisible()
  await expect(page.getByRole('table', { name: 'Tickets' }).getByRole('row')).toHaveCount(3)

  // Take the newest unassigned booking problem.
  await page
    .getByRole('navigation', { name: 'Queues' })
    .getByRole('link', { name: /^Unassigned/ })
    .click()
  await page.getByRole('link', { name: 'Double bookings since this morning' }).click()
  await expect(page.getByRole('heading', { name: 'Double bookings since this morning' })).toBeVisible()
  await page.getByRole('button', { name: 'Take it' }).click()
  await expect(page.getByRole('button', { name: 'Hand back' })).toBeVisible()
  const details = page.getByRole('region', { name: 'Details' })
  await details.getByLabel('Status').selectOption('PENDING')
  await details.getByRole('button', { name: 'Save changes' }).click()
  const history = page.getByRole('region', { name: 'History' })
  await expect(history).toContainText('Demo Visitor assigned it to Demo Visitor')
  await expect(history).toContainText('changed the status from Open to Pending')

  // A phone call from someone new at a known company.
  await page.goto('/tickets/new')
  await page.getByRole('button', { name: 'Someone new' }).click()
  await page.getByLabel('Name').fill('Tom Reyes')
  await page.getByLabel('Email address').fill('tom@lakesideyoga.example')
  await page.getByLabel('Subject').fill('Studio closed on 1 January')
  await page.getByLabel('Description').fill('Please block the whole day for all instructors.')
  await page.getByLabel('Category').selectOption({ label: 'Bookings & calendar' })
  await page.getByLabel('Tags').fill('holidays')
  await page.getByRole('button', { name: 'Create ticket' }).click()
  await expect(page.getByRole('heading', { name: 'Studio closed on 1 January' })).toBeVisible()
  const customer = page.getByRole('region', { name: 'Customer', exact: true })
  await expect(customer).toContainText('Lakeside Yoga')
  await expect(page.getByRole('region', { name: 'Assigned to' })).toContainText('in Customer Care')

  await customer.getByRole('link', { name: 'Lakeside Yoga' }).click()
  await expect(page.getByRole('region', { name: 'People' })).toContainText('Tom Reyes')
  await expect(page.getByRole('region', { name: 'Tickets' })).toContainText('Studio closed on 1 January')

  await page.goto('/settings/audit')
  await expect(page.getByText(/assigned CH-\d+ to Demo Visitor/).first()).toBeVisible()
})
