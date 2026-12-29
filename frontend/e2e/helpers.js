import { expect } from '@playwright/test';

export const accounts = {
  viewer: { username: 'viewer', password: 'ViewerDemo123!' },
  admin: { username: 'admin', password: 'AdminDemo123!' }
};

export async function signIn(page, { username, password }) {
  await page.goto('/');
  await page.getByLabel('Username').fill(username);
  await page.getByLabel('Password').fill(password);
  await page.getByRole('button', { name: 'Sign in' }).click();
}

export const status = page => page.getByTestId('search-status');
export const rows = page => page.locator('tbody tr');
export const searchBox = page => page.getByLabel('Product name starts with');

export async function setVisibility(request, id, active) {
  const login = await request.post('/api/auth/login', { data: accounts.admin });
  const { accessToken } = await login.json();
  const response = await request.patch(`/api/products/${id}/visibility`, {
    headers: { Authorization: `Bearer ${accessToken}` }, data: { active }
  });
  expect(response.status()).toBe(204);
}
