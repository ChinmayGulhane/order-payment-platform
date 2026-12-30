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

const orderId = '00000000-0000-7000-8000-0000000000cc';
const order = (status: string) => ({
  body: { id: orderId, status, currency: 'INR', tax: 89.82, total: 588.82, createdAt: '2026-12-30T10:00:00Z',
    reservedUntil: '2026-12-30T10:15:00Z', items: [{ productId: '1', name: 'Stoneware mug', quantity: 1, lineTotal: 499 }] },
});
const payment = (lastError: string | null) => ({ body: { status: 'AWAITING_CUSTOMER', provider: 'fake', lastError } });

test('buying places one order and opens its payment page', async () => {
  answers['/api/me'] = customer;
  answers['/api/v1/orders'] = { status: 500 };
  answers[`/api/v1/orders/${orderId}`] = order('PENDING');
  render(<App />);
  const buy = await screen.findByRole('button', { name: 'Buy Stoneware mug' });
  expect(screen.queryByRole('button', { name: 'Buy Lamp' })).toBeNull();
  fireEvent.click(buy);
  expect(await screen.findByText(/couldn’t place your order/)).toBeTruthy();
  answers['/api/v1/orders'] = { status: 201, body: { id: orderId } };
  fireEvent.click(buy);
  expect(await screen.findByText('Reserving your items…')).toBeTruthy();
  const keys = fetchMock.mock.calls.filter(([path]) => path === '/api/v1/orders')
    .map(([, options]) => new Headers(options?.headers).get('Idempotency-Key'));
  expect(keys).toHaveLength(2);
  expect(keys[0]).toBe(keys[1]);
});

test('a declined card can be retried until the order is confirmed', async () => {
  answers['/api/me'] = customer;
  answers[`/api/v1/orders/${orderId}`] = order('AWAITING_PAYMENT');
  answers[`/api/v1/payments/${orderId}`] = payment('card_declined');
  answers[`/api/v1/payments/${orderId}/test-card`] = {};
  window.location.hash = `#/pay/${orderId}`;
  render(<App />);
  expect((await screen.findByRole('alert')).textContent).toContain('declined');
  answers[`/api/v1/orders/${orderId}`] = order('CONFIRMED');
  fireEvent.click(screen.getByRole('button', { name: 'Pay with a good test card' }));
  expect(await screen.findByText(/Your order is confirmed/)).toBeTruthy();
  expect(screen.queryByRole('button', { name: /test card/ })).toBeNull();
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
