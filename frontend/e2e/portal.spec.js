import { expect, test } from '@playwright/test'

test('a customer answers in the portal, rates the help, and staff see both', async ({ page }) => {
  test.setTimeout(90_000)
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  // Switching sides asks for nothing the customer may not see.
  const refused = []
  page.on('response', (r) => r.status() === 403 && refused.push(r.url()))
  await page.getByRole('button', { name: 'See the customer portal as Rosa Diaz' }).click()
  await expect(page.getByRole('heading', { name: 'My requests' })).toBeVisible()
  await expect(page.getByText('Waiting for your reply')).toBeVisible()

  // Answer the request that waits on her, with a file.
  await page.getByRole('link', { name: 'Reminder timing' }).click()
  await page.getByLabel('Your message').fill('48 hours before would be ideal. Screenshot attached.')
  await page
    .getByLabel(/Files/)
    .setInputFiles({ name: 'settings.txt', mimeType: 'text/plain', buffer: Buffer.from('Reminders: 24h') })
  await page.getByRole('button', { name: 'Send', exact: true }).click()
  await expect(page.getByText('Sent. We’ll reply as soon as we can.')).toBeVisible()
  await expect(page.getByText('In progress').first()).toBeVisible()
  await expect(
    page.getByRole('region', { name: 'Conversation' }).getByRole('link', { name: /settings.txt/ }),
  ).toBeVisible()

  // Rate the resolved one. Its internal note is nowhere in sight.
  await page.getByRole('navigation', { name: 'Portal' }).getByRole('link', { name: 'My requests' }).click()
  await page.getByRole('button', { name: 'Resolved and closed' }).click()
  await page.getByRole('link', { name: 'Refund a class pass' }).click()
  await expect(page.getByRole('region', { name: 'Conversation' })).toContainText('All done')
  await expect(page.getByText('Checked the account settings')).toHaveCount(0)
  await page.getByText('Good', { exact: true }).click()
  await page.getByLabel(/Anything to add/).fill('Sorted the same day.')
  await page.getByRole('button', { name: 'Send rating' }).click()
  await expect(page.getByRole('region', { name: 'Your rating' })).toContainText('Sorted the same day.')

  // Back at the help desk, the team sees her answer and her rating.
  await page.getByRole('button', { name: 'Back to the help desk' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible()
  await page.goto('/tickets?queue=ALL&q=Refund a class pass')
  await page.getByRole('link', { name: 'Refund a class pass' }).click()
  await expect(page.getByRole('region', { name: 'Customer', exact: true })).toContainText('Sorted the same day.')
  await page.goto('/tickets?queue=ALL&q=Reminder timing')
  await page.getByRole('link', { name: 'Reminder timing' }).click()
  await expect(page.getByText('Open', { exact: true }).first()).toBeVisible()
  await expect(page.getByRole('region', { name: 'Conversation' })).toContainText('48 hours before would be ideal')

  // Invite someone else to the portal.
  await page.goto('/customers?tab=contacts')
  await page.getByRole('link', { name: 'Claire Dubois' }).click()
  await page.getByRole('button', { name: 'Invite to the portal' }).click()
  await expect(page.getByRole('region', { name: 'Customer portal' })).toContainText('Invited')
  expect(refused).toEqual([])
})
