import { useEffect, useState } from 'react';
import { api, ApiError, type OrderDetails, type Payment } from './api';
import { LOGIN, money, STATUS } from './shared';

const POLL_MS = 2000;
const WAITING = ['PENDING', 'AWAITING_PAYMENT'];

/** Follows one order until it is settled, because the shop's services answer each other in the background. */
export function Pay({ orderId }: { orderId: string }) {
  const [order, setOrder] = useState<OrderDetails | null>(null);
  const [payment, setPayment] = useState<Payment | null>(null);
  const [problem, setProblem] = useState<number | null>(null);
  const [paying, setPaying] = useState(false);
  const [refresh, setRefresh] = useState(0);

  useEffect(() => {
    let timer: number | undefined;
    const leaving = new AbortController();
    const load = async () => {
      let done = false;
      try {
        const latest = await api<OrderDetails>(`/api/v1/orders/${orderId}`, { signal: leaving.signal });
        setOrder(latest);
        if (latest.status === 'AWAITING_PAYMENT') {
          setPayment(await api<Payment>(`/api/v1/payments/${orderId}`, { signal: leaving.signal }));
        }
        setProblem(null);
        done = !WAITING.includes(latest.status);
      } catch (error) {
        if (leaving.signal.aborted) return;
        const status = error instanceof ApiError ? error.status : 0;
        setProblem(status);
        done = status === 401 || status === 403 || status === 404;
      }
      if (!done && !leaving.signal.aborted) timer = window.setTimeout(load, POLL_MS);
    };
    void load();
    return () => {
      leaving.abort();
      window.clearTimeout(timer);
    };
  }, [orderId, refresh]);

  async function pay(approve: boolean) {
    setPaying(true);
    try {
      await api(`/api/v1/payments/${orderId}/test-card`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ approve }),
      });
    } catch {
      // The payment may still have gone through, so the refresh below shows what really happened.
    }
    setPaying(false);
    setRefresh((n) => n + 1);
  }

  if (problem === 401) {
    return (
      <div className="notice">
        <p>Log in to pay for this order.</p>
        <a className="button" href={LOGIN}>
          Log in
        </a>
      </div>
    );
  }
  if (problem === 403 || problem === 404) return <p className="notice error">We couldn’t find this order.</p>;

  const open = order?.status === 'AWAITING_PAYMENT' && payment?.status === 'AWAITING_CUSTOMER';
  return (
    <>
      <h1>Pay for your order</h1>
      {problem !== null && (
        <p className="notice error" role="alert">
          We’re having trouble reaching the shop. Trying again…
        </p>
      )}
      {order && (
        <dl className="summary">
          {order.items.map((item) => (
            <div key={item.productId}>
              <dt>
                {item.name} × {item.quantity}
              </dt>
              <dd>{money(item.lineTotal, order.currency)}</dd>
            </div>
          ))}
          <div>
            <dt>Tax</dt>
            <dd>{money(order.tax, order.currency)}</dd>
          </div>
          <div className="total">
            <dt>Total</dt>
            <dd>{money(order.total, order.currency)}</dd>
          </div>
        </dl>
      )}
      <output className="notice message">{message(order, payment, open)}</output>
      {open && payment.lastError && (
        <p className="notice error" role="alert">
          Your card was declined. You haven’t been charged. Try another card.
        </p>
      )}
      {open && payment.provider === 'fake' && (
        <div className="actions">
          <button type="button" className="button" disabled={paying} onClick={() => pay(true)}>
            Pay with a good test card
          </button>
          <button type="button" disabled={paying} onClick={() => pay(false)}>
            Try a declined card
          </button>
        </div>
      )}
    </>
  );
}

function message(order: OrderDetails | null, payment: Payment | null, open: boolean) {
  if (!order) return 'Loading your order…';
  if (order.status === 'PENDING') return 'Reserving your items…';
  if (open) {
    if (payment?.provider !== 'fake') return 'Card payment isn’t available on this page yet.';
    const until = new Date(order.reservedUntil!).toLocaleTimeString('en-IN', { timeStyle: 'short' });
    return `Your items are held until ${until}. This is a test shop: no real money moves.`;
  }
  if (order.status === 'AWAITING_PAYMENT') return payment ? 'Confirming your payment…' : 'Getting your payment ready…';
  if (order.status === 'CONFIRMED') return 'Payment received. Your order is confirmed.';
  if (order.status === 'REJECTED') return 'Sorry, there isn’t enough stock. You haven’t been charged.';
  if (order.status === 'CANCELLED') return 'This order wasn’t paid in time, so it was cancelled. You haven’t been charged.';
  return STATUS[order.status] ?? order.status;
}
