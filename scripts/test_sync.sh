#!/usr/bin/env bash
# Runs the app's sync tests against the real relay code, on this computer and with made-up data only.
# Needs Node 22 or newer. Everything the relay stores is thrown away at the end.
set -euo pipefail
cd "$(dirname "$0")/../relay"
export WRANGLER_SEND_METRICS=false CI=1
# A free one, so that this can never talk to a relay that another copy of the repo is running.
port="$(node -e 'const s = require("net").createServer().listen(0, "127.0.0.1", () => { console.log(s.address().port); s.close() })')"
data="$(mktemp -d)"
trap 'kill "${relay:-}" 2>/dev/null || true; wait 2>/dev/null || true; rm -rf "$data"' EXIT

[ -d node_modules ] || npm ci
npx wrangler d1 migrations apply DB --local --persist-to "$data" >"$data/log" 2>&1 || { cat "$data/log"; exit 1; }
node_modules/.bin/wrangler dev test/local.ts --local --persist-to "$data" --ip 127.0.0.1 --port "$port" --inspector-port 0 >>"$data/log" 2>&1 &
relay=$!
for _ in $(seq 60); do
  curl -sf --noproxy '*' "http://127.0.0.1:$port/test/records" >/dev/null && break
  kill -0 "$relay" 2>/dev/null || break
  sleep 1
done
kill -0 "$relay" 2>/dev/null && curl -sf --noproxy '*' "http://127.0.0.1:$port/test/records" >/dev/null || { cat "$data/log"; exit 1; }

cd ..
LAB_TEST_RELAY="http://127.0.0.1:$port" ./gradlew :claude:testDebugUnitTest --tests '*RealRelayTest' "$@"
