import { type ReactNode, useEffect, useState } from 'react';
import {
  type AdminOrderPage,
  api,
  ApiError,
  type Loaded,
  logout,
  type Me,
  type OrderPage,
  type OrderSummary,
  type Product,
  useApi,
} from './api';
import { Pay } from './Pay';
import { LOGIN, money, STATUS } from './shared';

const ADMIN_LOGIN = `${LOGIN}?level=mfa`;

const date = (iso: string) =>
  new Intl.DateTimeFormat('en-IN', { dateStyle: 'medium', timeStyle: 'short' }).format(new Date(iso));

function useHash() {
  const [hash, setHash] = useState(window.location.hash);
  useEffect(() => {
    const update = () => setHash(window.location.hash);
    window.addEventListener('hashchange', update);
    return () => window.removeEventListener('hashchange', update);
  }, []);
  return hash;
}

export function App() {
  const hash = useHash();
  const me = useApi<Me>('/api/me');
  const user = me.state === 'ready' ? me.data : null;
  const loginFailed = new URLSearchParams(window.location.search).get('login') === 'failed';
  const payFor = hash.match(/^#\/pay\/([0-9a-f-]{36})$/)?.[1];
  const page = payFor ? '#/pay' : hash === '#/orders' || hash === '#/admin' ? hash : '#/';

  return (
    <>
      <a className="skip" href="#main">
        Skip to content
      </a>
      <header>
        <div className="bar">
          <a className="brand" href="#/">
            Fernway Goods
          </a>
          <nav aria-label="Main">
            <NavLink to="#/" current={page}>
              Shop
            </NavLink>
            {user?.loggedIn && (
              <NavLink to="#/orders" current={page}>
                Your orders
              </NavLink>
            )}
            {user?.admin && (
              <NavLink to="#/admin" current={page}>
                All orders
              </NavLink>
            )}
          </nav>
          <Account user={user} failed={me.state === 'error'} />
        </div>
      </header>
      <main id="main" tabIndex={-1}>
        {loginFailed && !user?.loggedIn && (
          <p className="notice error" role="alert">
            We couldn’t log you in. Please try again.
          </p>
        )}
        {page === '#/' && <Shop loggedIn={user?.loggedIn ?? false} />}
        {payFor && <Pay key={payFor} orderId={payFor} />}
        {page === '#/orders' && <YourOrders />}
        {page === '#/admin' && <AllOrders />}
      </main>
    </>
  );
}

function NavLink({ to, current, children }: { to: string; current: string; children: ReactNode }) {
  return (
    <a href={to} aria-current={to === current ? 'page' : undefined}>
      {children}
    </a>
  );
}

function Account({ user, failed }: { user: Me | null; failed: boolean }) {
  const [problem, setProblem] = useState(false);
  if (failed) return <span className="account">Account unavailable</span>;
  if (!user) return <span className="account" aria-hidden="true" />;
  if (!user.loggedIn) {
    return (
      <span className="account">
        <a className="button" href={LOGIN}>
          Log in
        </a>
      </span>
    );
  }
  return (
    <span className="account">
      <span className="who">{user.name}</span>
      <button type="button" onClick={() => logout().catch(() => setProblem(true))}>
        Log out
      </button>
      {problem && <span role="alert">Logout failed. Try again.</span>}
    </span>
  );
}

/** Every page shows the same loading, error and logged-out states. */
function Show<T>({ result, what, children }: { result: Loaded<T>; what: string; children: (data: T) => ReactNode }) {
  if (result.state === 'ready') return children(result.data);
  if (result.state === 'loading') {
    return (
      <output className="loading">
        <span className="hidden">Loading {what}</span>
        <span className="skeleton" />
        <span className="skeleton" />
        <span className="skeleton" />
      </output>
    );
  }
  const status = result.error instanceof ApiError ? result.error.status : 0;
  if (status === 401) {
    return (
      <div className="notice">
        <p>Log in to see {what}.</p>
        <a className="button" href={LOGIN}>
          Log in
        </a>
      </div>
    );
  }
  if (status === 403) {
    return (
      <div className="notice">
        <p>This page is for administrators who logged in with a second step.</p>
        <a className="button" href={ADMIN_LOGIN}>
          Verify it’s you
        </a>
      </div>
    );
  }
  return (
    <div className="notice error" role="alert">
      <p>{status === 429 ? 'Too many requests. Wait a minute, then try again.' : `We couldn’t load ${what}.`}</p>
      <button type="button" onClick={result.retry}>
        Try again
      </button>
    </div>
  );
}

function Shop({ loggedIn }: { loggedIn: boolean }) {
  const products = useApi<Product[]>('/api/v1/products');
  return (
    <>
      <h1>Shop</h1>
      <Show result={products} what="products">
        {(list) =>
          list.length === 0 ? (
            <p className="notice">Nothing is on sale right now. Please check back soon.</p>
          ) : (
            <ul className="products">
              {list.map((product) => (
                <li key={product.id}>
                  <h2>{product.name}</h2>
                  <p className="sku">{product.sku}</p>
                  <p className="price">{money(product.price, product.currency)}</p>
                  <p className={product.inStock ? 'stock' : 'stock out'}>
                    {product.inStock ? 'In stock' : 'Out of stock'}
                  </p>
                  {product.inStock && loggedIn && <Buy product={product} />}
                </li>
              ))}
            </ul>
          )
        }
      </Show>
    </>
  );
}

function Buy({ product }: { product: Product }) {
  // Kept for the life of the button, so a second click or a retry cannot create a second order.
  const [key] = useState(() => crypto.randomUUID());
  const [state, setState] = useState<'idle' | 'busy' | 'failed'>('idle');

  async function buy() {
    setState('busy');
    try {
      const order = await api<OrderSummary>('/api/v1/orders', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json', 'Idempotency-Key': key },
        body: JSON.stringify({ items: [{ productId: product.id, quantity: 1 }] }),
      });
      window.location.hash = `#/pay/${order.id}`;
    } catch {
      setState('failed');
    }
  }

  return (
    <>
      <button type="button" className="button" disabled={state === 'busy'} aria-label={`Buy ${product.name}`} onClick={buy}>
        Buy
      </button>
      {state === 'failed' && <span role="alert">We couldn’t place your order. Try again.</span>}
    </>
  );
}

function YourOrders() {
  const [page, setPage] = useState(0);
  const orders = useApi<OrderPage>(`/api/v1/orders?page=${page}`);
  return (
    <>
      <h1>Your orders</h1>
      <Show result={orders} what="your orders">
        {(data) => (
          <OrderTable
            rows={data.orders.map((order) => ({ order }))}
            empty="You haven’t ordered anything yet."
            page={page}
            hasNext={data.hasNext}
            onPage={setPage}
          />
        )}
      </Show>
    </>
  );
}

function AllOrders() {
  const [page, setPage] = useState(0);
  const orders = useApi<AdminOrderPage>(`/api/v1/admin/orders?page=${page}`);
  return (
    <>
      <h1>All orders</h1>
      <Show result={orders} what="all orders">
        {(data) => (
          <OrderTable
            rows={data.orders}
            empty="No customer has ordered yet."
            page={page}
            hasNext={data.hasNext}
            onPage={setPage}
          />
        )}
      </Show>
    </>
  );
}

type Row = { order: OrderSummary; customerId?: string };

function OrderTable(props: {
  rows: Row[];
  empty: string;
  page: number;
  hasNext: boolean;
  onPage: (page: number) => void;
}) {
  const { rows, empty, page, hasNext, onPage } = props;
  const showCustomer = rows.some((row) => row.customerId);
  return (
    <>
      {rows.length === 0 ? (
        <p className="notice">{empty}</p>
      ) : (
        <table>
          <thead>
            <tr>
              <th scope="col">Order</th>
              {showCustomer && <th scope="col">Customer</th>}
              <th scope="col">Placed</th>
              <th scope="col">Status</th>
              <th scope="col" className="number">
                Total
              </th>
            </tr>
          </thead>
          <tbody>
            {rows.map(({ order, customerId }) => (
              <tr key={order.id}>
                {/* The end of the ID, because the start is a timestamp that nearby orders share. */}
                <td data-label="Order">
                  <code>{order.id.slice(-8)}</code>
                </td>
                {showCustomer && (
                  <td data-label="Customer">
                    <code>{customerId?.slice(-8)}</code>
                  </td>
                )}
                <td data-label="Placed">{date(order.createdAt)}</td>
                <td data-label="Status">
                  <span className={`status ${order.status.toLowerCase()}`}>{STATUS[order.status] ?? order.status}</span>
                  {!showCustomer && order.status === 'AWAITING_PAYMENT' && (
                    <a className="pay" href={`#/pay/${order.id}`}>
                      Pay now
                    </a>
                  )}
                </td>
                <td data-label="Total" className="number">
                  {money(order.total, order.currency)}
                </td>
              </tr>
            ))}
          </tbody>
        </table>
      )}
      {(page > 0 || hasNext) && (
        <nav className="pages" aria-label="Order pages">
          <button type="button" disabled={page === 0} onClick={() => onPage(page - 1)}>
            Newer
          </button>
          <span>Page {page + 1}</span>
          <button type="button" disabled={!hasNext} onClick={() => onPage(page + 1)}>
            Older
          </button>
        </nav>
      )}
    </>
  );
}
