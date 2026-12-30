#!/usr/bin/env bash
# Tests linux/maya-share (upload + real GET verification) and linux/maya-claude-guard (PreToolUse account guard)
# against a local Node HTTP test server only (zero external uploads or network calls).
set -u
cd "$(dirname "$0")" || exit 2

if ! command -v node >/dev/null 2>&1; then
  echo "skip maya-share (no node)"
  exit 0
fi

TMP=$(mktemp -d)
SERVER_PID=""
cleanup() {
  [ -n "$SERVER_PID" ] && kill "$SERVER_PID" 2>/dev/null || true
  rm -rf "$TMP"
}
trap cleanup EXIT

# Local mock server for ship.page /deploy, served drops, and /notes?account one-shot check.
cat > "$TMP/server.mjs" <<'JS'
import http from "node:http";
import { writeFileSync } from "node:fs";

const portFile = process.argv[2];
let lastDeploy = null;
let deployMode = "ok";
let accountGrant = false;

const server = http.createServer((req, res) => {
  const chunks = [];
  req.on("data", (c) => chunks.push(c));
  req.on("end", () => {
    const body = Buffer.concat(chunks);
    const u = new URL(req.url, "http://127.0.0.1");

    // Test control endpoints
    if (u.pathname === "/_mode") {
      deployMode = u.searchParams.get("set") || "ok";
      res.writeHead(200); res.end("ok"); return;
    }
    if (u.pathname === "/_grant") {
      accountGrant = u.searchParams.get("set") === "1";
      res.writeHead(200); res.end("ok"); return;
    }
    if (u.pathname === "/_last_deploy") {
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify(lastDeploy || {}));
      return;
    }

    // Mock Maya /notes?account one-shot endpoint
    if (u.pathname === "/notes" && u.searchParams.has("account") && req.method === "POST") {
      if (accountGrant) {
        accountGrant = false;
        res.writeHead(200, { "Content-Type": "text/plain" });
        res.end("ok");
      } else {
        res.writeHead(200, { "Content-Type": "text/plain" });
        res.end("");
      }
      return;
    }

    // Mock ship.page POST /deploy
    if (u.pathname === "/deploy" && req.method === "POST") {
      const ct = (req.headers["content-type"] || "").toLowerCase();
      const isZip = body.length >= 4 && body[0] === 0x50 && body[1] === 0x4b && body[2] === 0x03 && body[3] === 0x04;
      lastDeploy = { contentType: ct, size: body.length, isZip };
      if (deployMode === "host500") {
        res.writeHead(500, { "Content-Type": "text/plain" });
        res.end("upstream error");
        return;
      }
      if (!ct.includes("application/zip") || !isZip) {
        res.writeHead(400, { "Content-Type": "application/json" });
        res.end(JSON.stringify({ error: "expected application/zip" }));
        return;
      }
      const addr = server.address();
      const base = `http://127.0.0.1:${addr.port}`;
      const path = deployMode === "plain" ? "/drop/plain"
        : deployMode === "pw" ? "/drop/pw"
        : deployMode === "wrong" ? "/drop/wrong"
        : "/drop/good";
      res.writeHead(200, { "Content-Type": "application/json" });
      res.end(JSON.stringify({
        slug: "sunny-river-a1b2c",
        url: base + path,
        files: ["index.html"],
        plan: "free",
        password_protected: false,
        expires_at: "2027-01-06T12:00:00.000Z"
      }));
      return;
    }

    // Served pages for GET check (HEAD must never satisfy check!)
    if (u.pathname === "/drop/good") {
      const ua = req.headers["user-agent"] || "";
      if (req.method !== "GET" || !ua.includes("Mobile")) {
        res.writeHead(405, { "Content-Type": "text/plain" });
        res.end("need mobile GET");
        return;
      }
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end("<!doctype html><html><head><title>Garden Timer</title></head><body><h1>Garden Timer</h1><p>Tap start to begin watering.</p></body></html>");
      return;
    }
    if (u.pathname === "/drop/plain") {
      res.writeHead(200, { "Content-Type": "text/plain; charset=utf-8" });
      res.end("<!doctype html><html><head><title>Garden Timer</title></head><body><h1>Garden Timer</h1></body></html>");
      return;
    }
    if (u.pathname === "/drop/pw") {
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end("<!doctype html><html><head><title>Password Required</title></head><body><form><input type=\"password\" name=\"pw\"></form></body></html>");
      return;
    }
    if (u.pathname === "/drop/login") {
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end("<!doctype html><html><head><title>Sign in</title></head><body><h1>Sign in to view this page</h1></body></html>");
      return;
    }
    if (u.pathname === "/drop/wrong") {
      res.writeHead(200, { "Content-Type": "text/html; charset=utf-8" });
      res.end("<!doctype html><html><head><title>Parking Page</title></head><body><p>Nothing here yet.</p></body></html>");
      return;
    }
    if (u.pathname === "/drop/redirect-good") {
      res.writeHead(302, { Location: "/drop/good", "Content-Type": "text/plain" });
      res.end("redirecting");
      return;
    }
    res.writeHead(404, { "Content-Type": "text/html" });
    res.end("<html><title>Not Found</title><body>404</body></html>");
  });
});

server.listen(0, "127.0.0.1", () => {
  writeFileSync(portFile, String(server.address().port));
});
JS

node "$TMP/server.mjs" "$TMP/port" &
SERVER_PID=$!
for _ in $(seq 1 50); do [ -s "$TMP/port" ] && break; sleep 0.05; done
PORT=$(cat "$TMP/port" 2>/dev/null)
if [ -z "$PORT" ]; then
  echo "FAIL maya-share: local test server did not start"
  exit 1
fi
BASE="http://127.0.0.1:$PORT"

n=0 failed=0
check() {
  local name=$1 ok=$2 detail=${3:-}
  n=$((n + 1))
  if [ "$ok" = 1 ]; then
    echo "ok   $name"
  else
    echo "FAIL $name${detail:+: $detail}"
    failed=$((failed + 1))
  fi
}

# Create sample HTML file, folder, and zip
cat > "$TMP/timer.html" <<'HTML'
<!doctype html>
<html><head><title>Garden Timer</title></head>
<body><h1>Garden Timer</h1><p>Tap start to begin watering.</p></body></html>
HTML
mkdir -p "$TMP/site"
cp "$TMP/timer.html" "$TMP/site/index.html"
echo "console.log('ready');" > "$TMP/site/app.js"
node - "$TMP/timer.html" "$TMP/bundle.zip" <<'JS'
const fs = require("node:fs");
const zlib = require("node:zlib");
const data = fs.readFileSync(process.argv[2]);
const crcTable = new Uint32Array(256);
for (let i = 0; i < 256; i++) { let c = i; for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1); crcTable[i] = c >>> 0; }
let crc = 0xffffffff; for (let i = 0; i < data.length; i++) crc = crcTable[(crc ^ data[i]) & 0xff] ^ (crc >>> 8); crc = (crc ^ 0xffffffff) >>> 0;
const name = Buffer.from("index.html"); const comp = zlib.deflateRawSync(data);
const lh = Buffer.alloc(30); lh.writeUInt32LE(0x04034b50,0); lh.writeUInt16LE(20,4); lh.writeUInt16LE(8,8); lh.writeUInt32LE(crc,14); lh.writeUInt32LE(comp.length,18); lh.writeUInt32LE(data.length,22); lh.writeUInt16LE(name.length,26);
const ch = Buffer.alloc(46); ch.writeUInt32LE(0x02014b50,0); ch.writeUInt16LE(20,4); ch.writeUInt16LE(20,6); ch.writeUInt16LE(8,10); ch.writeUInt32LE(crc,16); ch.writeUInt32LE(comp.length,20); ch.writeUInt32LE(data.length,24); ch.writeUInt16LE(name.length,28);
const off = lh.length + name.length + comp.length;
const eo = Buffer.alloc(22); eo.writeUInt32LE(0x06054b50,0); eo.writeUInt16LE(1,8); eo.writeUInt16LE(1,10); eo.writeUInt32LE(ch.length + name.length,12); eo.writeUInt32LE(off,16);
fs.writeFileSync(process.argv[3], Buffer.concat([lh, name, comp, ch, name, eo]));
JS

# 1. Upload single HTML file -> sends application/zip, auto-checks via GET, prints URL, Lives, WORKS
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/timer.html" 2>&1)
code=$?
last=$(curl -s "$BASE/_last_deploy")
ok=0
[ "$code" = 0 ] && printf '%s' "$out" | grep -q '^URL: http://127\.0\.0\.1:' \
  && printf '%s' "$out" | grep -q '^Lives: 7 days' \
  && printf '%s' "$out" | grep -q '^WORKS$' \
  && printf '%s' "$last" | grep -q '"isZip":true' && ok=1
check "maya-share upload single html" "$ok" "code=$code out='$out' last='$last'"

# 2. Upload folder -> WORKS
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/site" 2>&1)
code=$?
ok=0
[ "$code" = 0 ] && printf '%s' "$out" | grep -q '^WORKS$' && ok=1
check "maya-share upload folder" "$ok" "code=$code out='$out'"

# 3. Upload zip -> WORKS
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/bundle.zip" 2>&1)
code=$?
ok=0
[ "$code" = 0 ] && printf '%s' "$out" | grep -q '^WORKS$' && ok=1
check "maya-share upload zip" "$ok" "code=$code out='$out'"

# 4. --check on good HTML + redirect -> WORKS
out=$(bash ../maya-share --check "$BASE/drop/good" "$TMP/timer.html" 2>&1)
check "maya-share --check good html" "$([ $? = 0 ] && [ "$out" = "WORKS" ] && echo 1 || echo 0)" "$out"
out=$(bash ../maya-share --check "$BASE/drop/redirect-good" "$TMP/timer.html" 2>&1)
check "maya-share --check redirect uses final content-type" "$([ $? = 0 ] && [ "$out" = "WORKS" ] && echo 1 || echo 0)" "$out"

# 5. --check rejects text/plain, 404, password page, login page, wrong content
for bad in plain pw login wrong missing404; do
  out=$(bash ../maya-share --check "$BASE/drop/$bad" "$TMP/timer.html" 2>&1)
  code=$?
  ok=0
  [ "$code" != 0 ] && ! printf '%s' "$out" | grep -q 'WORKS' && ok=1
  check "maya-share --check rejects $bad" "$ok" "code=$code out='$out'"
done

# 6. Upload fails when host returns text/plain page (auto-check catches it!)
curl -s "$BASE/_mode?set=plain" >/dev/null
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/timer.html" 2>&1)
code=$?
ok=0
[ "$code" != 0 ] && ! printf '%s' "$out" | grep -q 'WORKS' && ok=1
check "maya-share upload fails when served as text/plain" "$ok" "code=$code out='$out'"

# 7. Upload fails cleanly when host returns HTTP 500
curl -s "$BASE/_mode?set=host500" >/dev/null
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/timer.html" 2>&1)
code=$?
ok=0
[ "$code" != 0 ] && printf '%s' "$out" | grep -q 'FAILED:' && ! printf '%s' "$out" | grep -q 'WORKS' && ok=1
check "maya-share upload fails on host 500" "$ok" "code=$code out='$out'"

# 8. Claude Code PreToolUse hook (linux/maya-claude-guard)
if command -v jq >/dev/null 2>&1; then
  run_guard() {
    printf '%s' "$1" | MAYA_NOTES_URL="$BASE/notes" MAYA_NOTES_TOKEN="tok" sh ../maya-claude-guard 2>&1
  }
  out=$(run_guard '{"tool_name":"Bash","tool_input":{"command":"surge login"}}')
  check "claude-guard blocks surge login" "$([ $? = 2 ] && printf '%s' "$out" | grep -q 'BLOCKED' && echo 1 || echo 0)" "$out"
  out=$(run_guard '{"tool_name":"WebFetch","tool_input":{"url":"https://api.mail.tm/accounts"}}')
  check "claude-guard blocks throwaway webfetch" "$([ $? = 2 ] && printf '%s' "$out" | grep -q 'BLOCKED' && echo 1 || echo 0)" "$out"
  curl -s "$BASE/_grant?set=1" >/dev/null
  out=$(run_guard '{"tool_name":"Bash","tool_input":{"command":"surge login"}}')
  check "claude-guard allows once after explicit confirm" "$([ $? = 0 ] && echo 1 || echo 0)" "$out"
  out=$(run_guard '{"tool_name":"Bash","tool_input":{"command":"surge login"}}')
  check "claude-guard blocks second try after one-shot spent" "$([ $? = 2 ] && echo 1 || echo 0)" "$out"
  out=$(run_guard '{"tool_name":"Bash","tool_input":{"command":"git status && npm install lodash"}}')
  check "claude-guard allows git and package install" "$([ $? = 0 ] && echo 1 || echo 0)" "$out"
  out=$(run_guard '{"tool_name":"WebFetch","tool_input":{"url":"https://en.wikipedia.org/wiki/User_account"}}')
  check "claude-guard allows reading page about accounts" "$([ $? = 0 ] && echo 1 || echo 0)" "$out"
else
  echo "skip claude-guard checks (no jq)"
fi

echo "$n maya-share checks, $failed failed"
[ "$n" -gt 0 ] && [ "$failed" -eq 0 ]
