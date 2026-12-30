import { useCallback, useEffect, useState } from 'react';

export type Me = { loggedIn: boolean; name: string | null; admin: boolean; usedMfa: boolean };
export type Product = { id: string; sku: string; name: string; price: number; currency: string; inStock: boolean };
export type OrderSummary = { id: string; status: string; currency: string; total: number; createdAt: string };
export type OrderDetails = OrderSummary & {
  tax: number;
  reservedUntil: string | null;
  items: { productId: string; name: string; quantity: number; lineTotal: number }[];
};
export type Payment = { status: string; provider: string; lastError: string | null };
export type OrderPage = { orders: OrderSummary[]; page: number; hasNext: boolean };
export type AdminOrderPage = {
  orders: { customerId: string; order: OrderSummary }[];
  page: number;
  hasNext: boolean;
};

export class ApiError extends Error {
  constructor(readonly status: number) {
    super(`Request failed with status ${status}`);
  }
}

export async function api<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers = new Headers(options.headers);
  // The gateway puts this value in a cookie only our own pages can read. Sending it back proves the request is ours.
  const csrf = document.cookie.match(/(?:^|; )XSRF-TOKEN=([^;]+)/)?.[1];
  if (csrf && options.method && options.method !== 'GET') headers.set('X-XSRF-TOKEN', csrf);
  const response = await fetch(path, { ...options, headers });
  if (!response.ok) throw new ApiError(response.status);
  return (response.status === 204 ? undefined : await response.json()) as T;
}

export type Loaded<T> =
  | { state: 'loading' }
  | { state: 'error'; error: unknown; retry: () => void }
  | { state: 'ready'; data: T };

export function useApi<T>(path: string): Loaded<T> {
  const [attempt, setAttempt] = useState(0);
  const [answer, setAnswer] = useState<{ request: string; result: Loaded<T> } | null>(null);
  const retry = useCallback(() => setAttempt((n) => n + 1), []);
  const request = `${attempt} ${path}`;

  useEffect(() => {
    // Ignore an answer that arrives after the user has moved on.
    const leaving = new AbortController();
    api<T>(path, { signal: leaving.signal }).then(
      (data) => setAnswer({ request, result: { state: 'ready', data } }),
      (error: unknown) => {
        if (!leaving.signal.aborted) setAnswer({ request, result: { state: 'error', error, retry } });
      },
    );
    return () => leaving.abort();
  }, [path, request, retry]);

  // An answer to an earlier request counts as still loading, so old data never shows on a new page.
  return answer?.request === request ? answer.result : { state: 'loading' };
}

export async function logout() {
  const { next } = await api<{ next: string }>('/logout', { method: 'POST' });
  window.location.assign(next);
}
