import { cleanup, fireEvent, render, screen } from '@testing-library/react';
import { afterEach, beforeEach, expect, test, vi } from 'vitest';
import { App } from './App';

type Answer = { status?: number; body?: unknown };
let answers: Record<string, Answer>;
const fetchMock = vi.fn(async (path: string, _options?: RequestInit) => {
  const { status = 200, body = null } = answers[path] ?? { status: 404 };
  return new Response(JSON.stringify(body), { status });
});

const visitor = { body: { loggedIn: false, name: null, admin: false, usedMfa: false } };
const customer = { body: { loggedIn: true, name: 'asha', admin: false, usedMfa: false } };
const mug = { id: '1', sku: 'MUG-01', name: 'Stoneware mug', price: 499, currency: 'INR', inStock: true };

beforeEach(() => {
  vi.stubGlobal('fetch', fetchMock);
  window.location.hash = '';
  answers = { '/api/me': visitor, '/api/v1/products': { body: [mug, { ...mug, id: '2', name: 'Lamp', inStock: false }] } };
});
afterEach(() => {
  cleanup();
  vi.unstubAllGlobals();
  fetchMock.mockClear();
});

test('a visitor sees a loading state, then products and a login link', async () => {
  render(<App />);
  expect(screen.getByRole('status').textContent).toContain('Loading products');
  expect(await screen.findByRole('heading', { name: 'Stoneware mug' })).toBeTruthy();
  expect(screen.getAllByText('₹499.00')).toHaveLength(2);
  expect(screen.getByText('Out of stock')).toBeTruthy();
  expect(screen.getByRole('link', { name: 'Log in' }).getAttribute('href')).toBe('/oauth2/authorization/shop');
  expect(screen.queryByRole('link', { name: 'Your orders' })).toBeNull();
});

test('a failed request can be retried', async () => {
  answers['/api/v1/products'] = { status: 503 };
  render(<App />);
  expect((await screen.findByRole('alert')).textContent).toContain('We couldn’t load products');
  answers['/api/v1/products'] = { body: [] };
  fireEvent.click(screen.getByRole('button', { name: 'Try again' }));
  expect(await screen.findByText(/Nothing is on sale/)).toBeTruthy();
});

test('orders show readable statuses, and an empty list says so', async () => {
  answers['/api/me'] = customer;
  answers['/api/v1/orders?page=0'] = {
    body: { page: 0, hasNext: true, orders: [{ id: 'aaaabbbbcccc', status: 'REJECTED', currency: 'INR', total: 5, createdAt: '2026-12-30T10:00:00Z' }] },
  };
  answers['/api/v1/orders?page=1'] = { body: { page: 1, hasNext: false, orders: [] } };
  window.location.hash = '#/orders';
  render(<App />);
  expect(await screen.findByText('Out of stock')).toBeTruthy();
  fireEvent.click(screen.getByRole('button', { name: 'Older' }));
  expect(await screen.findByText(/haven’t ordered/)).toBeTruthy();
});

test('an administrator without a second factor is sent to verify', async () => {
  answers['/api/me'] = { body: { loggedIn: true, name: 'admin', admin: true, usedMfa: false } };
  answers['/api/v1/admin/orders?page=0'] = { status: 403 };
  window.location.hash = '#/admin';
  render(<App />);
  const link = await screen.findByRole('link', { name: 'Verify it’s you' });
  expect(link.getAttribute('href')).toBe('/oauth2/authorization/shop?level=mfa');
});

test('logout sends the CSRF token', async () => {
  answers['/api/me'] = customer;
  answers['/logout'] = { status: 500 };
  document.cookie = 'XSRF-TOKEN=abc';
  render(<App />);
  fireEvent.click(await screen.findByRole('button', { name: 'Log out' }));
  expect(await screen.findByText(/Logout failed/)).toBeTruthy();
  const [, options] = fetchMock.mock.calls.find(([path]) => path === '/logout')!;
  expect(options?.method).toBe('POST');
  expect(new Headers(options?.headers).get('X-XSRF-TOKEN')).toBe('abc');
});
