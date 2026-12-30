export const LOGIN = '/oauth2/authorization/shop';

export const STATUS: Record<string, string> = {
  PENDING: 'Processing',
  REJECTED: 'Out of stock',
  AWAITING_PAYMENT: 'Awaiting payment',
  CONFIRMED: 'Confirmed',
  CANCELLED: 'Cancelled',
  PARTIALLY_REFUNDED: 'Partly refunded',
  REFUNDED: 'Refunded',
};

export const money = (amount: number, currency: string) =>
  new Intl.NumberFormat('en-IN', { style: 'currency', currency }).format(amount);
