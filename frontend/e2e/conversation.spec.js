import { expect, test } from '@playwright/test'

test('notes stay internal, replies reach the customer with their files, and duplicates merge', async ({ page }) => {
  test.setTimeout(90_000)
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  await page.goto('/tickets?queue=OPEN')
  await page.getByRole('link', { name: 'Locked out after password reset' }).click()
  const composer = page.getByRole('region', { name: /Reply to the customer|Add an internal note/ })

  // A note for colleagues.
  await composer.getByRole('button', { name: 'Internal note' }).click()
  await composer.getByLabel('Note').fill('Admin account was locked by 5 failed sign-ins. Unlocking now.')
  await composer.getByRole('button', { name: 'Add note' }).click()
  await expect(page.getByText('Note added.')).toBeVisible()

  // A reply with a saved reply, a file, and waiting on the customer.
  await composer.getByRole('button', { name: 'Reply', exact: true }).click()
  await composer.getByLabel(/Saved reply/).selectOption({ label: 'Thanks for your patience' })
  await expect(composer.getByLabel(/^Reply/)).toHaveValue(/^Hi Henry,/)
  await composer.getByLabel(/^Reply/).fill('Hi Henry,\n\nYour account is unlocked. Steps are in the attached guide.')
  await composer.getByLabel(/Attachments/).setInputFiles({
    name: 'unlock-guide.txt',
    mimeType: 'text/plain',
    buffer: Buffer.from('1. Sign in\n2. Choose a new password\n'),
  })
  await composer.getByLabel('Then').selectOption('PENDING')
  await composer.getByRole('button', { name: 'Send reply' }).click()
  await expect(page.getByText('Reply sent.')).toBeVisible()

  const conversation = page.getByRole('region', { name: 'Conversation' })
  await expect(conversation).toContainText('added an internal note')
  await expect(conversation.getByRole('link', { name: /unlock-guide.txt/ })).toBeVisible()
  await expect(conversation).toContainText('Emailed to henry@kensingtonphysio.example: kept in Sent emails')
  await expect(page.getByText('Pending', { exact: true }).first()).toBeVisible()
  const ticketUrl = page.url()

  // The email has the reply and never the note.
  await page.goto('/settings/emails')
  await page
    .getByText(/Locked out after password reset/)
    .first()
    .click()
  await expect(page.getByText(/Your account is unlocked\./).first()).toBeVisible()
  await expect(page.getByText('Admin account was locked by 5 failed sign-ins')).toHaveCount(0)

  // Henry writes in again about the same problem: merge it into the first ticket.
  await page.goto('/tickets/new')
  await page.getByLabel('Find a contact').fill('henry')
  await page.getByLabel('Contact', { exact: true }).selectOption({ index: 1 })
  await page.getByLabel('Subject').fill('Still locked out')
  await page.getByLabel('Description').fill('I still cannot sign in.')
  await page.getByRole('button', { name: 'Create ticket' }).click()
  await expect(page.getByRole('heading', { name: 'Still locked out' })).toBeVisible()
  await page.getByRole('button', { name: 'Merge into another ticket…' }).click()
  await page.getByLabel('Find the other ticket').fill('Locked out after')
  await page.getByLabel('Merge into').selectOption({ index: 1 })
  await page.getByRole('button', { name: 'Merge', exact: true }).click()
  await expect(page.getByText(/^Merged into/)).toBeVisible()

  await page.goto(ticketUrl)
  await expect(page.getByText(/Includes the conversation of/)).toBeVisible()
  await expect(page.getByRole('region', { name: 'Conversation' })).toContainText('I still cannot sign in.')
})
