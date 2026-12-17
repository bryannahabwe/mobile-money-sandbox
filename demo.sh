#!/usr/bin/env bash
# Starts everything and walks through the hard cases. Needs Docker and curl.
set -euo pipefail
cd "$(dirname "$0")"

API="http://localhost:${API_PORT:-8080}"

title()  { printf '\n\033[1m%s\033[0m\n' "$*"; }
field()  { sed -E "s/.*\"$1\":\"?([^\",}]*).*/\1/"; }
pay()    { # path, idempotency key, phone number, amount
  curl -sS "$API/$1" -H "Idempotency-Key: $2" -H 'Content-Type: application/json' \
    -d "{\"phoneNumber\":\"$3\",\"amount\":$4,\"currency\":\"UGX\",\"reference\":\"DEMO\"}"
}
status() { curl -sS "$API/payments/$1" | sed -E 's/.*"status":"([A-Z]+)".*/\1/'; }
await()  { # payment id, expected status
  for _ in $(seq 60); do
    [ "$(status "$1")" = "$2" ] && { echo "  now $2"; return; }
    sleep 0.5
  done
  echo "  payment $1 did not become $2" >&2; exit 1
}
history()  { curl -sS "$API/payments/$1" | grep -oE '"source":"[^"]*","note":"[^"]*"' | sed -E 's/"source":"([^"]*)","note":"([^"]*)"/    \1: \2/'; }
balances() { curl -sS "$API/ledger/accounts" | grep -oE '"code":"[^"]*"|"balance":[0-9]+' | cut -d: -f2 | tr -d '"' | paste - - | sed 's/^/  /'; }

title "Starting PostgreSQL, the provider simulator and the payments API"
docker compose up --build --wait --quiet-pull

RUN="demo-$(date +%s)"

title "1. Collect UGX 100,000. The provider confirms it with a signed webhook."
id=$(pay collections "$RUN-1" 256770000010 100000 | field id)
await "$id" SUCCEEDED; history "$id"

title "2. Send the same request again with the same key. It is the same payment."
again=$(pay collections "$RUN-1" 256770000010 100000 | field id)
echo "  first  $id"; echo "  second $again"
[ "$id" = "$again" ]

title "3. Pay out UGX 30,000. The provider pays, but its answer is lost and no webhook comes."
id=$(pay disbursements "$RUN-3" 256770000003 30000 | field id)
echo "  now $(status "$id"), with the money reserved:"; balances
await "$id" SUCCEEDED; history "$id"

title "4. Pay out UGX 20,000. The provider answers 503 and never recorded it, so the money comes back."
id=$(pay disbursements "$RUN-4" 256770000006 20000 | field id)
await "$id" FAILED; history "$id"

title "5. Collect UGX 5,000. The webhooks arrive in the wrong order."
id=$(pay collections "$RUN-5" 256770000005 5000 | field id)
await "$id" SUCCEEDED; sleep 1; history "$id"

title "6. Collect UGX 8,000, which the provider's statement will show as 8,500."
id=$(pay collections "$RUN-6" 256770000007 8000 | field id)
await "$id" SUCCEEDED

title "Ledger"
balances

title "Reconciliation for today (UTC)"
curl -sS -X PUT "$API/reconciliations/$(date -u +%F)"; echo

title "Done"
echo "  API docs: $API/docs"
echo "  Stop and delete everything: docker compose down --volumes"
