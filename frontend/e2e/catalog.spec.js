import { test, expect } from '@playwright/test';
import { accounts, rows, searchBox, setVisibility, signIn, status } from './helpers.js';

const isSearch = url => url.pathname === '/api/products/search';
const reply = (name, total = 1) => ({
  json: { items: [{ id: name, name, category: 'TOOLS', priceCents: 100 }], page: 0, size: 20, total, totalPages: 1 }
});

test('invalid credentials show an error and keep the user signed out', async ({ page }) => {
  await signIn(page, { username: 'viewer', password: 'wrong' });
  await expect(page.getByRole('alert')).toHaveText('Incorrect username or password.');
  await expect(searchBox(page)).toHaveCount(0);
});

test('viewer searches and filters, and cannot hide products', async ({ page }) => {
  await signIn(page, accounts.viewer);
  await searchBox(page).fill(' ALPHA ');
  await page.getByLabel('Category').selectOption('TOOLS');
  await expect(status(page)).toHaveText('3 products found');
  await expect(rows(page).locator('td:first-child')).toHaveText(['FIX-001', 'FIX-002', 'FIX-003']);
  await expect(rows(page).first()).toContainText('$100.00');
  await expect(page.getByRole('button', { name: /^Hide/ })).toHaveCount(0);

  await searchBox(page).fill('.*');
  await expect(status(page)).toHaveText('No products match your search.');
  await expect(rows(page)).toHaveCount(0);
});

test('paging works, and a new query or category returns to the first page', async ({ page }) => {
  await signIn(page, accounts.viewer);
  const previous = page.getByRole('button', { name: 'Previous' });
  const next = page.getByRole('button', { name: 'Next' });
  await searchBox(page).fill('item 00');
  await expect(rows(page).first()).toContainText('Item 000001');
  await expect(previous).toBeDisabled();
  await next.click();
  await expect(page.getByText(/^Page 2 of/)).toBeVisible();
  await expect(rows(page).first()).not.toContainText('Item 000001');
  await previous.click();
  await expect(rows(page).first()).toContainText('Item 000001');

  await next.click();
  await expect(page.getByText(/^Page 2 of/)).toBeVisible();
  await page.getByLabel('Category').selectOption('OFFICE');
  await expect(page.getByText(/^Page 1 of/)).toBeVisible();
  await next.click();
  await expect(page.getByText(/^Page 2 of/)).toBeVisible();
  await searchBox(page).fill('item 01');
  await expect(page.getByText(/^Page 1 of/)).toBeVisible();
});

test('rapid typing sends one request', async ({ page }) => {
  const queries = [];
  await page.route(isSearch, route => {
    const q = new URL(route.request().url()).searchParams.get('q');
    queries.push(q);
    return route.fulfill(reply(`result-${q}`));
  });
  await signIn(page, accounts.viewer);
  await expect(rows(page)).toContainText(['result-']);
  await searchBox(page).pressSequentially('alpha', { delay: 40 });
  await expect(rows(page).first()).toContainText('result-alpha');
  expect(queries).toEqual(['', 'alpha']);
});

test('a slow older response never replaces a newer one', async ({ page }) => {
  let releaseOld;
  const oldMayFinish = new Promise(resolve => { releaseOld = resolve; });
  let oldFinished;
  const oldDone = new Promise(resolve => { oldFinished = resolve; });
  // Ignore cancellation in the page so that the late response really reaches the UI code.
  await page.addInitScript(() => {
    const realFetch = window.fetch;
    window.fetch = (url, options) => realFetch(url, { ...options, signal: undefined });
  });
  await page.route(isSearch, async route => {
    const q = new URL(route.request().url()).searchParams.get('q');
    if (q === 'old') await oldMayFinish;
    await route.fulfill(reply(`result-${q}`));
    if (q === 'old') oldFinished();
  });
  await signIn(page, accounts.viewer);
  await expect(rows(page)).toContainText(['result-']);
  const oldRequest = page.waitForRequest(request => request.url().includes('q=old'));
  await searchBox(page).fill('old');
  await oldRequest;
  await searchBox(page).fill('new');
  await expect(rows(page).first()).toContainText('result-new');
  const oldResponse = page.waitForResponse(response => response.url().includes('q=old'));
  releaseOld();
  await Promise.all([oldDone, oldResponse]);
  await page.waitForTimeout(200);
  await expect(rows(page).first()).toContainText('result-new');
  await expect(status(page)).toHaveText('1 product found');
});

test('an expired session returns to sign-in', async ({ page }) => {
  await signIn(page, accounts.viewer);
  await expect(status(page)).toContainText('products found');
  await page.route(isSearch, route => route.fulfill({ status: 401 }));
  await searchBox(page).fill('alpha');
  await expect(page.getByText('Your session has expired. Please sign in again.')).toBeVisible();
  await expect(page.getByLabel('Password')).toBeVisible();
});

test('a failed search is visible and can be retried', async ({ page }) => {
  await signIn(page, accounts.viewer);
  await expect(status(page)).toContainText('products found');
  await page.route(isSearch, route => route.fulfill({ status: 500 }));
  await searchBox(page).fill('alpha');
  await expect(page.getByRole('alert')).toContainText('Could not load products');
  await expect(rows(page)).toHaveCount(0);
  await page.unroute(isSearch);
  await page.getByRole('button', { name: 'Retry' }).click();
  await expect(status(page)).toHaveText('4 products found');
});

test.describe('admin', () => {
  test.beforeEach(({ request }) => setVisibility(request, 'FIX-003', true));
  test.afterEach(({ request }) => setVisibility(request, 'FIX-003', true));

  test('hides a product, which disappears from search', async ({ page }) => {
    await signIn(page, accounts.admin);
    await searchBox(page).fill('alpha dri');
    await expect(status(page)).toHaveText('3 products found');
    await page.getByRole('button', { name: 'Hide Alpha Driver (FIX-003)' }).click();
    await expect(page.getByText('Alpha Driver (FIX-003) is now hidden.')).toBeVisible();
    await expect(status(page)).toHaveText('2 products found');
    await expect(rows(page).locator('td:first-child')).toHaveText(['FIX-001', 'FIX-002']);
  });
});
