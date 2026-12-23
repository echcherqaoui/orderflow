#!/usr/bin/env bash
set -euo pipefail

API="${API:-http://localhost:8080/api/v1/admin/licenses/batch}"
COUNT="${1:-45}"
KEYS_PER_ITEM=10

for i in $(seq -w 1 "$COUNT"); do
  keys=$(for k in $(seq 1 "$KEYS_PER_ITEM"); do
    printf '"KEY%s-%02d-%s",' "$i" "$k" "$(openssl rand -hex 6)"
  done)

  price=$((1000 + RANDOM % 9000))
  body="{\"itemName\":\"prod-digital-game-$i\",\"priceCents\":$price,\"keys\":[${keys%,}]}"

  status=$(curl -s -o /tmp/seed-response -w '%{http_code}' \
    -X POST "$API" -H 'Content-Type: application/json' -d "$body")

  if [[ "$status" == 2* ]]; then
    echo "item $i registered ($status)"
  else
    echo "item $i FAILED ($status): $(cat /tmp/seed-response)" >&2
    exit 1
  fi
done
