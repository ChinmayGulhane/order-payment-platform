#!/bin/sh
# Checks a running stack from the outside. Real Keycloak needs a browser to log in, so the ordering checks run only
# where login completes by itself, as with the stand-in login server used in development.
set -eu
BASE="${BASE_URL:-https://localhost:8443}"
MUG="00000000-0000-7000-8000-000000000001"
LAMP="00000000-0000-7000-8000-000000000003"
RUN="smoke-$(date +%s)"
JAR=$(mktemp); trap 'rm -f "$JAR"' EXIT

fail() { echo "FAILED: $1" >&2; exit 1; }
web() { curl -ksS -b "$JAR" -c "$JAR" "$@"; } # -k, because the certificate is self-signed.
status() { web -o /dev/null -w '%{http_code}' "$BASE$1"; }

web "$BASE/api/v1/products" | grep -q "$MUG" || fail "demo products are missing"
echo "ok: products are listed"
[ "$(status /api/v1/orders)" = 401 ] || fail "orders are visible without login"
echo "ok: orders need a login"
case "$(web "$BASE/internal/products?ids=$MUG")" in *priceMinor*) fail "an internal path is public" ;; esac
echo "ok: internal paths are not public"

case "$BASE" in https:*) # Webhooks enter through Nginx, which local development does not have.
  forged=$(web -o /dev/null -w '%{http_code}' -H 'Stripe-Signature: t=1,v1=00' -d '{}' "$BASE/webhooks/payments")
  [ "$forged" = 400 ] || fail "a forged webhook got $forged"
  echo "ok: a forged webhook is refused" ;;
esac

web -L --max-redirs 5 -o /dev/null "$BASE/oauth2/authorization/shop"
case "$(web "$BASE/api/me")" in
  *'"loggedIn":true'*) echo "ok: logged in" ;;
  *) echo "NOT CHECKED: ordering, because this login needs a browser"; exit 0 ;;
esac

place() { # key, product
  csrf=$(awk '$6 == "XSRF-TOKEN" { print $7 }' "$JAR")
  web -f "$BASE/api/v1/orders" -H "Idempotency-Key: $1" -H "X-XSRF-TOKEN: $csrf" \
    -H 'Content-Type: application/json' -d "{\"items\":[{\"productId\":\"$2\",\"quantity\":1}]}"
}
order_id() { sed -E 's/^\{"id":"([^"]+)".*/\1/'; }
wait_for() { # order ID, expected text, description
  tries=0
  while [ "$tries" -lt 30 ]; do
    body=$(web "$BASE/api/v1/orders/$1")
    case "$body" in *"$2"*) echo "ok: $3"; return ;; esac
    tries=$((tries + 1)); sleep 0.5
  done
  fail "$3. Last answer: $body"
}

first=$(place "$RUN-mug" "$MUG" | order_id)
wait_for "$first" '"reservedUntil":"' "stock is held for an available product"
again=$(place "$RUN-mug" "$MUG" | order_id)
[ "$first" = "$again" ] || fail "a repeated request created a second order"
echo "ok: a repeated request returns the same order"
pay() { # order ID, true or false
  csrf=$(awk '$6 == "XSRF-TOKEN" { print $7 }' "$JAR")
  web -f "$BASE/api/v1/payments/$1/test-card" -H "X-XSRF-TOKEN: $csrf" \
    -H 'Content-Type: application/json' -d "{\"approve\":$2}"
}
wait_for "$first" '"status":"AWAITING_PAYMENT"' "the order is ready to be paid"
pay "$first" false
web "$BASE/api/v1/payments/$first" | grep -q '"lastError":"card_declined"' || fail "the decline was not recorded"
echo "ok: a declined card leaves the payment open"
pay "$first" true
wait_for "$first" '"status":"CONFIRMED"' "a paid order is confirmed"
refused=$(place "$RUN-lamp" "$LAMP" | order_id)
wait_for "$refused" '"status":"REJECTED"' "an out-of-stock order is refused"
