#!/usr/bin/env bash
set -euo pipefail
.venv/bin/python -m uvicorn main:app --host 127.0.0.1 --port 3001 >server.log 2>&1 &
server=$!
cleanup() {
  if [[ $? != 0 ]]; then cat server.log; fi
  kill "$server" 2>/dev/null || true
  wait "$server" || true
}
trap cleanup EXIT
for attempt in {1..60}; do
  kill -0 "$server"
  if curl -fsS --max-time 2 http://127.0.0.1:3001/ >/dev/null 2>&1; then break; fi
  sleep 1
done
kill -0 "$server"

curl -sSf --max-time 10 "http://127.0.0.1:3001/version" | .venv/bin/python -c "import sys,json; d=json.load(sys.stdin); assert d['version'] == '3.0.0' and d['default_api'] == 'v3', f'bad version: {d}'"
echo "version OK"

curl -sSf --max-time 10 "http://127.0.0.1:3001/v2/health" | .venv/bin/python -c "import sys,json; d=json.load(sys.stdin); assert d['status'] == 'success', f'bad health: {d}'"
echo "health OK"

curl -sSf --max-time 15 "http://127.0.0.1:3001/v2/news" | .venv/bin/python -c "import sys,json; d=json.load(sys.stdin); assert len(d['data']['segments']) > 0, 'no news'"
echo "news OK"

curl -sSf --max-time 15 "http://127.0.0.1:3001/v3/news" | .venv/bin/python -c "import sys,json; d=json.load(sys.stdin); assert d['api_version'] == '3' and len(d['data']) > 0, 'no typed news'"
echo "typed news OK"

.venv/bin/python - <<'PYTHON'
import json
from urllib.request import urlopen

for region in ("na", "jp", "cn"):
    with urlopen(f"http://127.0.0.1:3001/v2/rankings?region={region}", timeout=15) as response:
        payload = json.load(response)
    assert payload["status"] == "success"
    rows = payload["data"]["segments"]
    assert isinstance(rows, list)
    if rows:
        break
else:
    raise AssertionError("no rankings across NA, JP or CN")
PYTHON
echo "rankings OK"

curl -sSf --max-time 15 "http://127.0.0.1:3001/v2/events" | .venv/bin/python -c "import sys,json; d=json.load(sys.stdin); assert len(d['data']['segments']) > 0, 'no events'"
echo "events OK"

echo "All smoke tests passed"
