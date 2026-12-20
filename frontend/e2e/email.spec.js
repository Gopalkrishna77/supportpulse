import { expect, test } from '@playwright/test'

test('emails become tickets once, replies join them, and team rules give them out', async ({ page }) => {
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  // The demo's own emails went through the same checks.
  await page.goto('/settings/incoming-email')
  const received = page.getByRole('region', { name: 'Received' })
  for (const result of ['New ticket', 'Added to ticket', 'Follow-up ticket', 'Automatic reply']) {
    await expect(received.getByText(result, { exact: true })).toBeVisible()
  }

  // Someone new writes in; delivering the email twice still makes one ticket.
  const inbox = page.getByRole('region', { name: 'Simulated inbox' })
  await inbox.getByLabel('Sender’s name').fill('Emma Novak')
  await inbox.getByLabel('Sender’s email address').fill('emma@oakstudio.example')
  await inbox.getByLabel('Subject').fill('Can we change our plan?')
  await inbox.getByLabel('Message').fill('We would like the yearly plan.')
  await inbox.getByRole('button', { name: 'Send email' }).click()
  await expect(inbox.getByRole('status')).toContainText('New ticket.')
  await inbox.getByRole('button', { name: 'Deliver the same email again' }).click()
  await expect(inbox.getByRole('status')).toContainText('Duplicate.')

  // The team's rule has assigned it, and the history says so.
  await inbox.getByRole('link', { name: /^Open CH-/ }).click()
  await expect(page.getByRole('heading', { name: 'Can we change our plan?' })).toBeVisible()
  await expect(page.getByRole('region', { name: 'History' })).toContainText(/SupportPulse assigned it to/)
  await expect(page.getByRole('region', { name: 'Conversation' })).toContainText('by email')

  // Lucas is away with an open ticket.
  await page.goto('/tickets?queue=AWAY')
  await expect(page.getByRole('link', { name: 'VAT number missing on invoice' })).toBeVisible()

  // Going away yourself.
  await page.getByLabel('Available for new tickets').click()
  await expect(page.getByText(/You’re away/)).toBeVisible()
})
