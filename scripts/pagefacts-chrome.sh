#!/usr/bin/env bash
# Load the small pageFacts HTML fixtures in headless Chrome, call __maya.pageFacts,
# and write one JSON file per page. Unit tests fail when these files are missing.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
PAGES="$ROOT/app/src/test/resources/pagefacts"
JS="$ROOT/app/src/main/assets/browser.js"
OUT="${MAYA_PAGEFACTS_DIR:-$ROOT/app/build/pagefacts}"
mkdir -p "$OUT"

CHROME="${CHROME:-}"
if [ -z "$CHROME" ]; then
  for c in google-chrome google-chrome-stable chromium-browser chromium google-chrome-stable; do
    if command -v "$c" >/dev/null 2>&1; then CHROME=$(command -v "$c"); break; fi
  done
fi
if [ -z "$CHROME" ]; then
  for c in /usr/bin/google-chrome /usr/bin/google-chrome-stable /usr/bin/chromium-browser /usr/bin/chromium; do
    if [ -x "$c" ]; then CHROME=$c; break; fi
  done
fi
if [ -z "$CHROME" ]; then
  echo "pageFacts: Chrome is missing" >&2
  exit 1
fi

wrap() {
  local html="$1"
  local tmp="$2"
  python3 - "$html" "$JS" "$tmp" <<'PY'
import sys
html_path, js_path, out_path = sys.argv[1], sys.argv[2], sys.argv[3]
html = open(html_path, encoding="utf-8").read()
js = open(js_path, encoding="utf-8").read()
snippet = (
    "<script>\n" + js + "\n</script>\n"
    "<script>(function(){"
    "var el=document.querySelector('[data-maya-control],button,a[href],[role=button],input[type=submit]');"
    "var ref=-1;"
    "if(el){el.setAttribute('data-maya-ref','1');if(window.__maya)window.__maya.seq=Math.max(window.__maya.seq||0,1);ref=1;}"
    "var r=window.__maya.pageFacts(ref);"
    "var p=document.createElement('pre');p.id='maya-pagefacts';"
    "p.textContent=JSON.stringify(r);document.body.appendChild(p);"
    "var targets={};var tlist=document.querySelectorAll('[data-maya-target]');"
    "for(var i=0;i<tlist.length;i++){"
    "var te=tlist[i];var tid=te.getAttribute('data-maya-target')||('t'+i);var tref=10+i;"
    "te.setAttribute('data-maya-ref',String(tref));"
    "if(window.__maya)window.__maya.seq=Math.max(window.__maya.seq||0,tref);"
    "targets[tid]=window.__maya.target(tref);}"
    "var fields={};var flist=document.querySelectorAll('[data-maya-field]');"
    "for(var j=0;j<flist.length;j++){"
    "var fe=flist[j];var fid=fe.getAttribute('data-maya-field')||('f'+j);var fref=50+j;"
    "fe.setAttribute('data-maya-ref',String(fref));"
    "if(window.__maya)window.__maya.seq=Math.max(window.__maya.seq||0,fref);"
    "try{fe.focus();}catch(e){}"
    "fields[fid]=window.__maya.fieldRead(fref);}"
    "var notices={};var nlist=document.querySelectorAll('[data-maya-notice]');"
    "for(var q=0;q<nlist.length;q++){nlist[q].setAttribute('data-maya-ref',String(90+q));"
    "if(window.__maya)window.__maya.seq=Math.max(window.__maya.seq||0,90+q);"
    "p.hidden=true;notices[nlist[q].getAttribute('data-maya-notice')]=window.__maya.notice(90+q);p.hidden=false;}"
    "var x=document.createElement('pre');x.id='maya-targets';"
    "var rd=null;if(document.body.hasAttribute('data-maya-read')){p.hidden=true;rd=window.__maya.read();p.hidden=false;}"
    "x.textContent=JSON.stringify({targets:targets,fields:fields,notices:notices,read:rd});document.body.appendChild(x);"
    "})();</script>\n"
)
lower = html.lower()
idx = lower.rfind("</body>")
if idx >= 0:
    html = html[:idx] + snippet + html[idx:]
else:
    html = html + snippet
open(out_path, "w", encoding="utf-8").write(html)
PY
}

extract() {
  python3 - "$1" <<'PY'
import sys, re
html = open(sys.argv[1], encoding="utf-8", errors="replace").read()
m = re.search(r'<pre id="maya-pagefacts"[^>]*>(.*?)</pre>', html, re.S)
if not m:
    sys.exit("pageFacts output missing in dump-dom")
text = m.group(1)
text = (text.replace("&quot;", '"').replace("&#34;", '"')
        .replace("&amp;", "&").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">"))
text = text.strip()
if not text or text[0] not in "{[":
    sys.exit("pageFacts output missing")
sys.stdout.write(text)
PY
}

extract_targets() {
  python3 - "$1" "$2" "$3" <<'PY'
import json, re, sys
dump, out_dir, name = sys.argv[1], sys.argv[2], sys.argv[3]
html = open(dump, encoding="utf-8", errors="replace").read()
m = re.search(r'<pre id="maya-targets"[^>]*>(.*?)</pre>', html, re.S)
if not m:
    sys.exit(0)
text = m.group(1)
text = (text.replace("&quot;", '"').replace("&#34;", '"')
        .replace("&amp;", "&").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">"))
text = text.strip()
if not text or text[0] not in "{[":
    sys.exit(0)
open("%s/%s.targets.json" % (out_dir, name), "w", encoding="utf-8").write(text)
try:
    data = json.loads(text)
except Exception:
    sys.exit(0)
for k, v in (data.get("targets") or {}).items():
    open("%s/%s.target.%s.json" % (out_dir, name, k), "w", encoding="utf-8").write(json.dumps(v))
for k, v in (data.get("notices") or {}).items():
    open("%s/%s.notice.%s.json" % (out_dir, name, k), "w", encoding="utf-8").write(json.dumps(v))
for k, v in (data.get("fields") or {}).items():
    open("%s/%s.field.%s.json" % (out_dir, name, k), "w", encoding="utf-8").write(json.dumps(v))
PY
}

failed=0
for src in "$PAGES"/*.html; do
  name=$(basename "$src" .html)
  tmp="$OUT/$name.wrap.html"
  dump="$OUT/$name.dump.html"
  wrap "$src" "$tmp"
  uri="file://$tmp"
  if ! "$CHROME" --headless=new --disable-gpu --no-sandbox --allow-file-access-from-files \
      --window-size=1080,1920 --virtual-time-budget=8000 --dump-dom "$uri" > "$dump" 2>"$OUT/$name.chrome.log"; then
    echo "pageFacts: Chrome failed on $name" >&2
    failed=1
    continue
  fi
  if ! extract "$dump" > "$OUT/$name.json"; then
    echo "pageFacts output missing for $name" >&2
    failed=1
  fi
  extract_targets "$dump" "$OUT" "$name" || true
done
exit $failed
