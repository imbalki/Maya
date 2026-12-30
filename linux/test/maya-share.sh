#!/usr/bin/env bash
# Tests linux/maya-share (safe packing, --list, zip repacking, refusal rules, real GET verification,
# failure output without URL) and linux/maya-claude-guard (PreToolUse account guard)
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
let deployCount = 0;
let deployMode = "ok";
let accountGrant = false;
let lastAccountBody = "";

function listZipNames(buf) {
  let eocd = -1;
  for (let i = buf.length - 22; i >= Math.max(0, buf.length - 65557); i--) {
    if (buf.readUInt32LE(i) === 0x06054b50) { eocd = i; break; }
  }
  if (eocd < 0) return [];
  const cdOff = buf.readUInt32LE(eocd + 16);
  const count = buf.readUInt16LE(eocd + 10);
  const names = [];
  let p = cdOff;
  for (let i = 0; i < count && p + 46 <= buf.length; i++) {
    if (buf.readUInt32LE(p) !== 0x02014b50) break;
    const nameLen = buf.readUInt16LE(p + 28);
    const extraLen = buf.readUInt16LE(p + 30);
    const commLen = buf.readUInt16LE(p + 32);
    names.push(buf.subarray(p + 46, p + 46 + nameLen).toString("utf8"));
    p += 46 + nameLen + extraLen + commLen;
  }
  return names.sort();
}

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
      res.end(JSON.stringify({ ...(lastDeploy || {}), deployCount }));
      return;
    }
    if (u.pathname === "/_last_account") {
      res.writeHead(200, { "Content-Type": "text/plain" });
      res.end(lastAccountBody);
      return;
    }

    // Mock Maya /notes?account one-shot endpoint
    if (u.pathname === "/notes" && u.searchParams.has("account") && req.method === "POST") {
      lastAccountBody = body.toString("utf8");
      if (accountGrant && lastAccountBody.trim().length > 0) {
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
      deployCount++;
      const ct = (req.headers["content-type"] || "").toLowerCase();
      const isZip = body.length >= 4 && body[0] === 0x50 && body[1] === 0x4b && body[2] === 0x03 && body[3] === 0x04;
      const entries = isZip ? listZipNames(body) : [];
      lastDeploy = { contentType: ct, size: body.length, isZip, entries };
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
        files: entries,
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

# Create sample HTML file, folder, and clean zip
cat > "$TMP/timer.html" <<'HTML'
<!doctype html>
<html><head><title>Garden Timer</title></head>
<body><h1>Garden Timer</h1><p>Tap start to begin watering.</p></body></html>
HTML
mkdir -p "$TMP/site"
cp "$TMP/timer.html" "$TMP/site/index.html"
echo "console.log('ready');" > "$TMP/site/app.js"

# Helper to build a raw zip with arbitrary entries (including private/hidden/traversal entries) via Node
cat > "$TMP/mkzip.mjs" <<'JS'
import fs from "node:fs";
import zlib from "node:zlib";
const outZip = process.argv[2];
const items = JSON.parse(fs.readFileSync(process.argv[3], "utf8"));
const crcTable = new Uint32Array(256);
for (let i = 0; i < 256; i++) { let c = i; for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1); crcTable[i] = c >>> 0; }
function crc32(buf) { let c = 0xffffffff; for (let i = 0; i < buf.length; i++) c = crcTable[(c ^ buf[i]) & 0xff] ^ (c >>> 8); return (c ^ 0xffffffff) >>> 0; }
const locals = [], centrals = [];
let offset = 0;
for (const it of items) {
  const name = Buffer.from(it.name, "utf8");
  const data = Buffer.from(it.content, "utf8");
  const crc = crc32(data);
  const comp = zlib.deflateRawSync(data);
  const lh = Buffer.alloc(30);
  lh.writeUInt32LE(0x04034b50,0); lh.writeUInt16LE(20,4); lh.writeUInt16LE(8,8);
  lh.writeUInt32LE(crc,14); lh.writeUInt32LE(comp.length,18); lh.writeUInt32LE(data.length,22); lh.writeUInt16LE(name.length,26);
  locals.push(lh, name, comp);
  const ch = Buffer.alloc(46);
  ch.writeUInt32LE(0x02014b50,0);
  ch.writeUInt16LE(it.symlink ? (3 << 8) | 20 : 20, 4);
  ch.writeUInt16LE(20,6); ch.writeUInt16LE(8,10);
  ch.writeUInt32LE(crc,16); ch.writeUInt32LE(comp.length,20); ch.writeUInt32LE(data.length,24); ch.writeUInt16LE(name.length,28);
  if (it.symlink) ch.writeUInt32LE((0o120777 << 16) >>> 0, 38);
  ch.writeUInt32LE(offset, 42);
  centrals.push(ch, name);
  offset += lh.length + name.length + comp.length;
}
const cdSize = centrals.reduce((a, b) => a + b.length, 0);
const eo = Buffer.alloc(22);
eo.writeUInt32LE(0x06054b50,0); eo.writeUInt16LE(items.length,8); eo.writeUInt16LE(items.length,10); eo.writeUInt32LE(cdSize,12); eo.writeUInt32LE(offset,16);
fs.writeFileSync(outZip, Buffer.concat([...locals, ...centrals, eo]));
JS

cat > "$TMP/clean_bundle.json" <<'JSON'
[{"name":"index.html","content":"<!doctype html><html><head><title>Garden Timer</title></head><body><h1>Garden Timer</h1><p>Tap start to begin watering.</p></body></html>"}]
JSON
node "$TMP/mkzip.mjs" "$TMP/bundle.zip" "$TMP/clean_bundle.json"

# 1. Upload single HTML file -> prints file list, sends application/zip, auto-checks via GET, prints URL, Lives, WORKS
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/timer.html" 2>&1)
code=$?
last=$(curl -s "$BASE/_last_deploy")
ok=0
[ "$code" = 0 ] && printf '%s' "$out" | grep -q '^Files (1):$' \
  && printf '%s' "$out" | grep -q '^index\.html$' \
  && printf '%s' "$out" | grep -q '^URL: http://127\.0\.0\.1:' \
  && printf '%s' "$out" | grep -q '^Lives: 7 days' \
  && printf '%s' "$out" | grep -q '^WORKS$' \
  && printf '%s' "$last" | grep -q '"isZip":true' && ok=1
check "maya-share upload single html" "$ok" "code=$code out='$out' last='$last'"

# 2. Upload folder -> prints file list and WORKS
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/site" 2>&1)
code=$?
ok=0
[ "$code" = 0 ] && printf '%s' "$out" | grep -q '^Files (2):$' \
  && printf '%s' "$out" | grep -q '^app\.js$' \
  && printf '%s' "$out" | grep -q '^index\.html$' \
  && printf '%s' "$out" | grep -q '^WORKS$' && ok=1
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

# 6. Upload fails when check fails (plain, pw, wrong): prints FAILED + why, NEVER prints the URL!
for mode in plain pw wrong; do
  curl -s "$BASE/_mode?set=$mode" >/dev/null
  out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/timer.html" 2>&1)
  code=$?
  ok=0
  [ "$code" != 0 ] \
    && printf '%s' "$out" | grep -q 'FAILED:' \
    && ! printf '%s' "$out" | grep -q 'WORKS' \
    && ! printf '%s' "$out" | grep -q 'http://127\.0\.0\.1:' \
    && ! printf '%s' "$out" | grep -q '/drop/' && ok=1
  check "maya-share upload fails cleanly without URL on $mode" "$ok" "code=$code out='$out'"
done

# 7. Upload fails cleanly when host returns HTTP 500
curl -s "$BASE/_mode?set=host500" >/dev/null
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/timer.html" 2>&1)
code=$?
ok=0
[ "$code" != 0 ] && printf '%s' "$out" | grep -q 'FAILED:' && ! printf '%s' "$out" | grep -q 'WORKS' && ok=1
check "maya-share upload fails on host 500" "$ok" "code=$code out='$out'"

# Reset mock server mode to ok for safety/packing tests
curl -s "$BASE/_mode?set=ok" >/dev/null

# 8. Private files & allowlist tests: folder containing web assets PLUS private/hidden/blocked files and symlinks
mkdir -p "$TMP/dirty" "$TMP/dirty/img" "$TMP/dirty/.ssh" "$TMP/dirty/.git" "$TMP/dirty/.hidden" \
  "$TMP/dirty/node_modules/pkg" "$TMP/dirty/__MACOSX" "$TMP/dirty/chats" "$TMP/dirty/logs" \
  "$TMP/outside_dir"
echo "OUTSIDE PRIVATE DATA" > "$TMP/outside_secret.txt"
echo "OUTSIDE DIR DATA" > "$TMP/outside_dir/leak.txt"
cp "$TMP/timer.html" "$TMP/dirty/index.html"
echo "body{margin:0}" > "$TMP/dirty/style.css"
echo "export const x=1;" > "$TMP/dirty/app.mjs"
echo '{"ok":true}' > "$TMP/dirty/data.json"
echo "<svg></svg>" > "$TMP/dirty/img/icon.svg"
echo "hello" > "$TMP/dirty/readme.txt"
echo '{"name":"Timer"}' > "$TMP/dirty/site.webmanifest"
# Private / forbidden items that must NEVER be listed or packed
echo "API_KEY=fake_demo_value" > "$TMP/dirty/.env"
echo "fake_ssh_key" > "$TMP/dirty/.ssh/id_rsa"
echo "[core]" > "$TMP/dirty/.git/config"
echo "<h1>Hidden</h1>" > "$TMP/dirty/.hidden/page.html"
echo "module.exports={}" > "$TMP/dirty/node_modules/pkg/index.js"
echo "<h1>Mac</h1>" > "$TMP/dirty/__MACOSX/index.html"
echo "private chat" > "$TMP/dirty/chats/history.txt"
echo "private log" > "$TMP/dirty/logs/debug.txt"
echo "ssh key" > "$TMP/dirty/id_ed25519.txt"
echo "pem" > "$TMP/dirty/cert.pem"
echo "key" > "$TMP/dirty/server.key"
echo '{"c":1}' > "$TMP/dirty/credentials.json"
echo "secret" > "$TMP/dirty/secret_config.txt"
echo '{"t":1}' > "$TMP/dirty/token.json"
echo "my notes" > "$TMP/dirty/notes.txt"
echo "SELECT 1;" > "$TMP/dirty/dump.sql"
echo "#!/bin/sh" > "$TMP/dirty/deploy.sh"
# Symlinks pointing outside the folder and to a hidden/private file inside (only when OS/FS creates real symlinks;
# MSYS/Git Bash on Windows copies on `ln -s` by default instead of creating a symlink).
ln -s "$TMP/outside_secret.txt" "$TMP/dirty/escape.txt" 2>/dev/null || true
if [ -L "$TMP/dirty/escape.txt" ]; then
  ln -s "$TMP/outside_dir" "$TMP/dirty/escape_dir" 2>/dev/null || true
  ln -s "$TMP/dirty/.env" "$TMP/dirty/link_env.txt" 2>/dev/null || true
else
  rm -f "$TMP/dirty/escape.txt"
fi

expected_list=$(printf 'Files (7):\napp.mjs\ndata.json\nimg/icon.svg\nindex.html\nreadme.txt\nsite.webmanifest\nstyle.css')
expected_entries='["app.mjs","data.json","img/icon.svg","index.html","readme.txt","site.webmanifest","style.css"]'

# 8a. --list prints only allowed files and does NOT upload
before_count=$(curl -s "$BASE/_last_deploy" | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8'));console.log(d.deployCount||0)")
out=$(MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share --list "$TMP/dirty" 2>&1)
code=$?
after_count=$(curl -s "$BASE/_last_deploy" | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8'));console.log(d.deployCount||0)")
ok=0
[ "$code" = 0 ] && [ "$out" = "$expected_list" ] && [ "$before_count" = "$after_count" ] && ok=1
check "maya-share --list dirty folder filters private files without uploading" "$ok" "code=$code out='$out' counts=$before_count/$after_count"

# 8b. Build a dirty zip with allowed + private/hidden/blocked/traversal/symlink entries and verify repacking
cat > "$TMP/dirty_zip.json" <<'JSON'
[
  {"name":"index.html","content":"<!doctype html><html><head><title>Garden Timer</title></head><body><h1>Garden Timer</h1><p>Tap start to begin watering.</p></body></html>"},
  {"name":"./style.css","content":"body{margin:0}"},
  {"name":"app.mjs","content":"export const x=1;"},
  {"name":"data.json","content":"{\"ok\":true}"},
  {"name":"img/icon.svg","content":"<svg></svg>"},
  {"name":"readme.txt","content":"hello"},
  {"name":"site.webmanifest","content":"{\"name\":\"Timer\"}"},
  {"name":".env","content":"API_KEY=fake"},
  {"name":".ssh/id_rsa","content":"key"},
  {"name":".hidden/page.html","content":"<h1>h</h1>"},
  {"name":"node_modules/pkg/index.js","content":"x"},
  {"name":"__MACOSX/index.html","content":"x"},
  {"name":"chats/history.txt","content":"chat"},
  {"name":"logs/debug.txt","content":"log"},
  {"name":"id_rsa.txt","content":"key"},
  {"name":"cert.pem","content":"pem"},
  {"name":"server.key","content":"key"},
  {"name":"credentials.json","content":"{}"},
  {"name":"secrets.txt","content":"s"},
  {"name":"token_store.json","content":"{}"},
  {"name":"notes.txt","content":"notes"},
  {"name":"dump.sql","content":"sql"},
  {"name":"../escape.txt","content":"bad"},
  {"name":"sym.txt","content":"/etc/passwd","symlink":true}
]
JSON
node "$TMP/mkzip.mjs" "$TMP/dirty.zip" "$TMP/dirty_zip.json"

# 8c. Test ALL available packers (node, python, zip) behave identically on BOTH dirty folder AND dirty zip
packers=("node")
if command -v python3 >/dev/null 2>&1 && python3 -c "import zipfile" >/dev/null 2>&1; then
  packers+=("python")
fi
if command -v zip >/dev/null 2>&1 && command -v unzip >/dev/null 2>&1; then
  packers+=("zip")
fi

for pk in "${packers[@]}"; do
  out=$(MAYA_SHARE_PACKER="$pk" bash ../maya-share --list "$TMP/dirty" 2>&1)
  code=$?
  check "packer=$pk --list dirty folder matches exact allowlist" "$([ "$code" = 0 ] && [ "$out" = "$expected_list" ] && echo 1 || echo 0)" "code=$code out='$out'"

  out=$(MAYA_SHARE_PACKER="$pk" MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/dirty" 2>&1)
  code=$?
  got_entries=$(curl -s "$BASE/_last_deploy" | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8'));console.log(JSON.stringify(d.entries||[]))")
  ok=0
  [ "$code" = 0 ] && printf '%s' "$out" | grep -q '^WORKS$' && [ "$got_entries" = "$expected_entries" ] && ok=1
  check "packer=$pk uploads only allowed files from dirty folder" "$ok" "code=$code entries=$got_entries out='$out'"

  out=$(MAYA_SHARE_PACKER="$pk" bash ../maya-share --list "$TMP/dirty.zip" 2>&1)
  code=$?
  check "packer=$pk --list dirty zip matches exact allowlist" "$([ "$code" = 0 ] && [ "$out" = "$expected_list" ] && echo 1 || echo 0)" "code=$code out='$out'"

  out=$(MAYA_SHARE_PACKER="$pk" MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/dirty.zip" 2>&1)
  code=$?
  got_entries=$(curl -s "$BASE/_last_deploy" | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8'));console.log(JSON.stringify(d.entries||[]))")
  ok=0
  [ "$code" = 0 ] && printf '%s' "$out" | grep -q '^WORKS$' && [ "$got_entries" = "$expected_entries" ] && ok=1
  check "packer=$pk repacks dirty zip stripping private files" "$ok" "code=$code entries=$got_entries out='$out'"
done

# 9. Refused folders: no top-level HTML, /, home folder, Maya's own work root, Download itself
mkdir -p "$TMP/no_html/sub" "$TMP/fakehome/.maya/work" "$TMP/Download"
cp "$TMP/timer.html" "$TMP/no_html/sub/index.html"
echo "just text" > "$TMP/no_html/readme.txt"
cp "$TMP/timer.html" "$TMP/fakehome/index.html"
cp "$TMP/timer.html" "$TMP/fakehome/.maya/work/index.html"
cp "$TMP/timer.html" "$TMP/Download/index.html"

before_count=$(curl -s "$BASE/_last_deploy" | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8'));console.log(d.deployCount||0)")

out=$(HOME="$TMP/fakehome" MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/no_html" 2>&1)
code=$?
check "refuses folder without top-level HTML" "$([ "$code" != 0 ] && printf '%s' "$out" | grep -qi "own folder" && echo 1 || echo 0)" "code=$code out='$out'"

out=$(HOME="$TMP/fakehome" MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share / 2>&1)
code=$?
check "refuses / root folder" "$([ "$code" != 0 ] && printf '%s' "$out" | grep -qi "own folder" && echo 1 || echo 0)" "code=$code out='$out'"

out=$(HOME="$TMP/fakehome" MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/fakehome" 2>&1)
code=$?
check "refuses home folder" "$([ "$code" != 0 ] && printf '%s' "$out" | grep -qi "own folder" && echo 1 || echo 0)" "code=$code out='$out'"

out=$(HOME="$TMP/fakehome" MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/fakehome/.maya/work" 2>&1)
code=$?
check "refuses Maya work root" "$([ "$code" != 0 ] && printf '%s' "$out" | grep -qi "own folder" && echo 1 || echo 0)" "code=$code out='$out'"

out=$(HOME="$TMP/fakehome" MAYA_SHARE_URL="$BASE/deploy" bash ../maya-share "$TMP/Download" 2>&1)
code=$?
check "refuses Download folder itself" "$([ "$code" != 0 ] && printf '%s' "$out" | grep -qi "own folder" && echo 1 || echo 0)" "code=$code out='$out'"

after_count=$(curl -s "$BASE/_last_deploy" | node -e "const d=JSON.parse(require('fs').readFileSync(0,'utf8'));console.log(d.deployCount||0)")
check "refused folders made zero uploads" "$([ "$before_count" = "$after_count" ] && echo 1 || echo 0)" "before=$before_count after=$after_count"

# 10. Claude Code PreToolUse hook (linux/maya-claude-guard)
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
  code=$?
  sent_body=$(curl -s "$BASE/_last_account")
  check "claude-guard sends command body and allows once after explicit confirm" "$([ "$code" = 0 ] && [ "$sent_body" = "surge login" ] && echo 1 || echo 0)" "code=$code body='$sent_body' out='$out'"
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
