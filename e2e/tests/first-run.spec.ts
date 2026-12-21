import { expect, test, type Browser, type Page } from '@playwright/test'

// Uses the sample people the dev profile loads (password Workflow-God-1):
// meera (admin), asha (starts proposals), priya (technical review), vikram (final approval).
const PASSWORD = process.env.WG_E2E_PASSWORD || 'Workflow-God-1'
const run = Date.now().toString(36).slice(-5)

async function signIn(browser: Browser, who: string): Promise<Page> {
  const page = await (await browser.newContext()).newPage()
  await page.goto('/')
  await page.getByLabel('User id or email').fill(who)
  await page.getByLabel('Password', { exact: true }).fill(PASSWORD)
  await page.getByRole('button', { name: 'Sign in' }).click()
  await expect(page.getByRole('navigation', { name: 'Main' })).toBeVisible()
  // The first-time tour shows once per person; it isn't what these tests are about.
  const skip = page.getByRole('button', { name: 'Skip the tour' })
  if (await skip.isVisible({ timeout: 2_000 }).catch(() => false)) await skip.click()
  await expect(skip).toBeHidden()
  return page
}

async function takeFromQueue(page: Page, caseTitle: string) {
  await page.goto('/#/')
  await page.getByRole('tab', { name: /Team queues/ }).click()
  const row = page.getByRole('link').filter({ hasText: caseTitle })
  await row.getByRole('button', { name: 'Take' }).click()
  await expect(page).toHaveURL(/#\/runs\//)
}

test('an admin names the workspace and makes a workflow from a ready-made one', async ({ browser }) => {
  const page = await signIn(browser, 'meera')

  await page.goto('/#/admin/setup')
  await expect(page.getByRole('heading', { level: 1 })).toContainText('Set up')
  await page.getByLabel('Workspace name').fill(`E2E workspace ${run}`)
  await page.getByRole('button', { name: /^(Save|Rename)$/ }).click()
  await expect(page.getByRole('heading', { level: 1 })).toContainText(`E2E workspace ${run}`)

  await page.goto('/#/admin/workflows/new')
  const dialog = page.getByRole('dialog', { name: 'New workflow' })
  await dialog.getByRole('radio', { name: /Time off request/ }).click()
  await dialog.getByRole('button', { name: /Next/ }).click()
  await dialog.getByLabel('Name', { exact: true }).fill(`Time off ${run}`)
  await dialog.getByRole('button', { name: /Make the workflow/ }).click()
  await expect(page).toHaveURL(/#\/design/)
  // The guide is open, or folded to one line when every step is already done.
  await expect(page.getByText(/Build guide/).first()).toBeVisible()

  await page.goto('/#/admin/workflows')
  await expect(page.getByText(`Time off ${run}`).first()).toBeVisible()
})

test('a proposal goes from intake through review to approval', async ({ browser }) => {
  const title = `E2E proposal ${run}`

  // Asha starts a proposal and fills in the intake form.
  const asha = await signIn(browser, 'asha')
  // With many workflows the start card has a find box and shows only the first few.
  const find = asha.getByLabel('Find a workflow to start')
  if (await find.isVisible().catch(() => false)) await find.fill('Proposal review')
  await asha.getByRole('button', { name: /^Proposal review/ }).first().click()
  await expect(asha).toHaveURL(/#\/runs\//)
  await asha.getByLabel('Project name').fill(title)
  await asha.getByLabel('Department').selectOption('Engineering')
  await asha.getByLabel('Total budget').fill('1000')
  await asha.getByLabel('What the proposal is about').fill('A small change, checked by a browser test.')
  // Answers are kept as she types: reopening the task brings them back.
  await expect(asha.getByText(/^Kept /)).toBeVisible()
  await asha.reload()
  await expect(asha.getByText(/We brought back the answers/)).toBeVisible()
  await expect(asha.getByLabel('Project name')).toHaveValue(title)
  await asha.getByRole('button', { name: /Send for review/ }).click()
  await expect(asha).toHaveURL(/#\/cases\//)
  await expect(asha.getByText(/Now: Technical review/)).toBeVisible()

  // A missing required answer is listed at the top, in plain words.
  const priya = await signIn(browser, 'priya')
  await takeFromQueue(priya, title)
  await priya.getByRole('button', { name: 'Approve', exact: true }).click()
  await expect(priya.getByRole('alert').filter({ hasText: 'need' })).toBeVisible()
  await priya.getByLabel('Technical verdict').selectOption('Looks good')
  await priya.getByRole('button', { name: 'Approve', exact: true }).click()
  await expect(priya).toHaveURL(/#\/cases\//)

  // Vikram gives the final approval; small proposals skip legal review.
  const vikram = await signIn(browser, 'vikram')
  await takeFromQueue(vikram, title)
  await vikram.getByLabel('Approval notes').fill('Go ahead.')
  await vikram.getByRole('button', { name: /Approve proposal/ }).click()
  await expect(vikram).toHaveURL(/#\/cases\//)
  await expect(vikram.getByText('Finished. Every step is done.')).toBeVisible()
})
