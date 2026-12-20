import { expect, test } from '@playwright/test'

test('an article is drafted, published, found by a customer, and used in a reply', async ({ page, context }) => {
  await page.goto('/login')
  await page.getByRole('button', { name: 'Try the live demo' }).click()
  await expect(page.getByRole('heading', { name: 'Welcome, Demo' })).toBeVisible({ timeout: 30_000 })

  // Rules suggest a category for an emailed ticket; the agent accepts only part of it.
  await page.goto('/tickets?queue=ALL')
  await page.getByRole('link', { name: 'Importing patients from a spreadsheet' }).click()
  const suggestions = page.getByRole('region', { name: 'Suggestions' })
  await expect(suggestions).toContainText('Category: Account & login')
  await expect(suggestions).toContainText('Moving data in: found')
  await suggestions.getByLabel('Add #import').uncheck()
  await suggestions.getByRole('button', { name: 'Accept' }).click()
  await expect(suggestions).toBeHidden()
  await expect(page.getByRole('region', { name: 'History' })).toContainText('set the category to Account & login')

  // Write and publish an article.
  await page.goto('/knowledge')
  await page.getByRole('link', { name: 'New article' }).click()
  await page.getByLabel('Title').fill('Book two services together')
  await page
    .getByLabel('Article')
    .fill('Clients can book a massage and a sauna together.\n\n1. Open **Services**.\n2. Choose **Combine**.')
  await page.getByRole('button', { name: 'Save draft' }).click()
  await expect(page.getByText('Draft', { exact: true })).toBeVisible()
  await page.getByRole('button', { name: 'Publish', exact: true }).click()
  await expect(page.getByText('Published', { exact: true })).toBeVisible()

  // It is offered on the ticket that asks about it.
  await page.goto('/tickets?queue=ALL')
  await page.getByRole('link', { name: 'Can clients book two services at once?' }).click()
  await page.getByRole('button', { name: 'Insert Book two services together' }).click()
  await expect(page.getByLabel('Reply', { exact: true })).toHaveValue(/1\. Open Services\./)

  // A customer finds it, in the help centre and while writing a request.
  await page.goto('/')
  await page.getByRole('button', { name: 'See the customer portal as Rosa Diaz' }).click()
  await page.getByRole('link', { name: 'Help centre' }).click()
  await page.getByLabel('Search the help centre').fill('sauna')
  await page.getByRole('link', { name: 'Book two services together' }).click()
  await expect(page.getByRole('listitem').filter({ hasText: 'Choose Combine.' })).toBeVisible()
  await page.getByRole('button', { name: 'Yes' }).click()
  await expect(page.getByText('Thanks for telling us.')).toBeVisible()
  await page.getByRole('link', { name: 'New request' }).click()
  await page.getByLabel('Subject').fill('Book two services for one client')
  const opened = context.waitForEvent('page')
  await page.getByRole('link', { name: /^Book two services together/ }).click()
  await expect((await opened).getByRole('heading', { name: 'Book two services together' })).toBeVisible()
  await expect(page.getByLabel('Subject')).toHaveValue('Book two services for one client')
})
