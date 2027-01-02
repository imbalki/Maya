#!/usr/bin/env bash
# The helper's translation of each agent's output, tested on real recorded runs: every fixtures/<agent>/<case>_<cli
# version>.jsonl goes through maya-run's stream_<agent>, and its events must match <case>_<cli version>.expected.jsonl
# (compared as sorted JSON). When an agent update changes its output, add the new version's recording next to the old
# one rather than replacing it, as long as Maya supports both.
#   run.sh            run every fixture
#   run.sh --update   rewrite the expected files from the current helper (check the diff before committing)
set -u
cd "$(dirname "$0")" || exit 2
H=$(mktemp -d)
trap 'rm -rf "$H"' EXIT
# maya-run sets its own PATH (Alpine's), which has $HOME/bin first: the tools it uses go there, wherever they are here
mkdir -p "$H/bin"
for t in jq cat sed sort paste find rm mv mkdir tail head grep; do
  p=$(command -v "$t") && ln -s "$p" "$H/bin/$t"
done
update=${1:-}
n=0 failed=0
for f in fixtures/*/*.jsonl; do
  case $f in *.expected.jsonl) continue ;; esac
  agent=$(basename "$(dirname "$f")")
  exp=${f%.jsonl}.expected.jsonl
  got=$(HOME=$H MAYA_TEST_STREAM=$agent bash ../maya-run test ask fixture "$agent" 0 x <"$f" | jq -S -c .)
  rm -rf "$H/.maya" "$H/.codex"
  n=$((n + 1))
  if [ "$update" = --update ]; then
    printf '%s\n' "$got" >"$exp"
    echo "updated $exp"
  elif [ ! -f "$exp" ]; then
    echo "MISSING $exp (run.sh --update writes it)"
    failed=$((failed + 1))
  elif ! diff -u <(jq -S -c . "$exp") <(printf '%s\n' "$got") >"$H/diff"; then
    echo "FAIL $f"
    cat "$H/diff"
    failed=$((failed + 1))
  else
    echo "ok   $f"
  fi
done
echo "$n fixtures, $failed failed"

# Runs: the whole of a run, with a stand-in for Claude Code that ends badly. Whatever happens to the agent or to the
# helper, the chat must hear maya_done (and why, when the agent said nothing), and soon.
for t in bash sleep wc pgrep tr readlink ln env date basename dirname cut awk ls touch chmod cp id; do
  p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"
done
mkdir -p "$H/.local/bin"
run() { # run <case> <seconds allowed> <what the stand-in does after its first line> → the events' types, in a line
  # (AGENT=copilot, vibe or muse: a stand-in for that agent instead, whose first line is its own)
  local name=$1 allowed=$2 ev="$H/events-$1" start=$SECONDS agent=${AGENT:-claude} first='{"type":"system","session_id":"abc"}'
  [ "$agent" = copilot ] && first='{"type":"session.start","data":{"sessionId":"abc"}}'
  [ "$agent" = vibe ] && first='{"sessionId":"abc12345","type":"message","role":"assistant","content":[{"type":"text","text":"hi"}]}'
  [ "$agent" = muse ] && first=${MUSE_FIRST:-'{"stream":{"kind":"session","id":"abc12345"},"payload_type":"run.terminal.completed","payload":{"text":"hi"}}'}
  printf '#!%s\necho '"'"'%s'"'"'\n%s\n' "$H/bin/bash" "$first" "$3" > "$H/.local/bin/$agent"
  chmod +x "$H/.local/bin/$agent"
  : > "$ev"
  HOME=$H MAYA_TEST_EVENTS=$ev bash ../maya-run test ask "run$name" "$agent" 0 hi >/dev/null 2>&1 &
  local pid=$!
  if [ "$name" = term ]; then sleep 2; kill -TERM "$pid"; fi
  wait "$pid" 2>/dev/null
  took=$((SECONDS - start))
  got=$(jq -r '.type + (if .quiet then ":quiet" else "" end)' "$ev" 2>/dev/null | paste -sd, -)
  n=$((n + 1))
  if [ "$got" = "$4" ] && [ "$took" -le "$allowed" ]; then echo "ok   run $name"
  else echo "FAIL run $name: got '$got' in ${took}s, expected '$4' within ${allowed}s"; failed=$((failed + 1)); fi
}
run exit3 20 'exit 3' 'system,maya_error:quiet,maya_done'
run killed 20 'kill -9 $$' 'system,maya_error:quiet,maya_done'
run said 20 'echo "no credit left" >&2; exit 1' 'system,maya_error,maya_done'
# what it started keeps its output open for a minute: the run ends when the agent does
run orphan 20 '(sleep 60 &) ; exit 0' 'system,maya_done'
AGENT=copilot run copilot-orphan 20 '(sleep 60 &) ; exit 0' 'system,maya_done'
# Mistral Vibe's output has no last line: a run that ends well gets its result from the helper, one that fails says why
# from its stderr, as it wrote it
AGENT=vibe run vibe-ok 20 'exit 0' 'system,assistant,result,maya_done'
AGENT=vibe run vibe-said 20 'echo "Error: Invalid API key (from env var MISTRAL_API_KEY)." >&2; exit 1' \
  'system,assistant,maya_error,maya_done'
# Muse Code's failed run says why in its last record, and again on stderr: the chat hears it once
AGENT=muse run muse-ok 20 'exit 0' 'system,assistant,result,maya_done'
AGENT=muse MUSE_FIRST='{"stream":{"kind":"session","id":"abc12345"},"payload_type":"run.terminal.failed","payload":{"reason":"no credit left"}}' \
  run muse-failed 20 'echo "run ended with Failed: no credit left" >&2; exit 1' 'system,result,maya_done'
# the helper itself is stopped from outside mid-run
run term 20 'sleep 60' 'system,maya_done'

# A chat's project folder: its agent starts there (made when it isn't there yet); a path that leaves the workspace,
# by "..", a slash in front or a link, counts for nothing and the agent starts in the workspace.
folder_run() { # folder_run <case> <folder> <where the stand-in must start, inside the workspace ("" = the workspace)>
  local ev="$H/events-$1" got want="$H/.maya/work${3:+/$3}"
  printf '#!%s\necho '"'"'{"type":"system","session_id":"abc"}'"'"'\npwd > "%s/cwd"\n' "$H/bin/bash" "$H" > "$H/.local/bin/claude"
  chmod +x "$H/.local/bin/claude"
  : > "$ev"; rm -f "$H/cwd"
  HOME=$H MAYA_TEST_EVENTS=$ev bash ../maya-run test ask "runf$1" claude 0 hi "" "" "" "" "" "$2" >/dev/null 2>&1
  got=$(cat "$H/cwd" 2>/dev/null)
  n=$((n + 1))
  if [ "$got" = "$want" ]; then echo "ok   run $1"
  else echo "FAIL run $1: started in '$got', expected '$want'"; failed=$((failed + 1)); fi
}
for t in mkdir cat rm pwd; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
folder_run folder-none '' ''
folder_run folder-project 'proj' 'proj'
folder_run folder-nested 'games/my maze' 'games/my maze'
folder_run folder-dotdot '../out' ''
folder_run folder-dotdot-inside 'proj/../../out' ''
folder_run folder-absolute '/etc' ''
mkdir -p "$H/elsewhere" "$H/.maya/work" && ln -sfn "$H/elsewhere" "$H/.maya/work/link"
folder_run folder-link 'link' ''
folder_run folder-under-link 'link/deep' ''
# A chat's own folder (chats/<name>): its agent starts there. Still empty when the run ends, it is taken away again
# (most chats never write a file); with something in it, it stays
p=$(command -v rmdir) && ln -sf "$p" "$H/bin/rmdir"
folder_run folder-own 'chats/trip-3fa2c1' 'chats/trip-3fa2c1'
n=$((n + 1))
if [ ! -e "$H/.maya/work/chats/trip-3fa2c1" ]; then echo "ok   run folder-own-empty-removed"
else echo "FAIL run folder-own-empty-removed: the empty folder is still there"; failed=$((failed + 1)); fi
mkdir -p "$H/.maya/work/chats/kept-9b21e0" && : > "$H/.maya/work/chats/kept-9b21e0/a.txt"
folder_run folder-own-kept 'chats/kept-9b21e0' 'chats/kept-9b21e0'
n=$((n + 1))
if [ -f "$H/.maya/work/chats/kept-9b21e0/a.txt" ]; then echo "ok   run folder-own-kept-with-file"
else echo "FAIL run folder-own-kept-with-file: the folder with a file in it is gone"; failed=$((failed + 1)); fi

# Deleting an incognito chat (or one whose record the user deleted with it) forgets its agents' records: the id now
# and the ones before (.old), each file written without a line end. Claude Code's folder for a conversation (tool
# results, sub-agents) goes with it, for a UUID only; a project's memory/ and records of other conversations stay. A
# link in its place goes, not what it points to (the .old id here). Nothing failed: exit 0, nothing written down.
forget_run() {
  local S=$H/.maya/sessions/forgetme C=$H/.claude/projects/p X=$H/.codex
  local cid=0f8fad5b-d9cb-469f-a165-70867728950e tid=7c9e6679-7425-40de-944b-e07fc1f90ae7
  mkdir -p "$S" "$H/.pi/agent/sessions/p" "$H/.copilot/session-state/c-now" "$H/.copilot/session-state/c-old" \
    "$C/$cid/tool-results" "$C/memory" "$X/sessions/2026/12/01" "$X/generated_images/$tid"
  printf 'p-old\n' > "$S/pi-session.old"; printf 'p-now' > "$S/pi-session"
  printf 'c-old\n' > "$S/copilot-session.old"; printf 'c-now' > "$S/copilot-session"
  local lid=1b4e28ba-2fa1-11d2-883f-0016d3cca427
  mkdir -p "$H/keepme"; touch "$H/keepme/k"; ln -s "$H/keepme" "$C/$lid"
  printf '%s' "$cid" > "$S/claude-session"; printf 'memory\n%s\n' "$lid" > "$S/claude-session.old"
  printf '%s' "$tid" > "$S/codex-thread"
  touch "$H/.pi/agent/sessions/p/1_p-now.jsonl" "$H/.pi/agent/sessions/p/2_p-old.jsonl" "$C/$cid.jsonl" \
    "$C/$cid/tool-results/x" "$C/memory/MEMORY.md" "$C/other-id.jsonl" \
    "$X/sessions/2026/12/01/rollout-2026-12-01T10-00-00-$tid.jsonl" "$X/generated_images/$tid/a.png"
  # Mistral Vibe's folders named by the session, Muse Code's under a dated one; another session's stay
  printf 'v-old-1234\n' > "$S/vibe-session.old"; printf 'v-now-1234' > "$S/vibe-session"
  printf 'm-now-1234' > "$S/muse-session"
  mkdir -p "$H/.vibe/logs/session/unified/v-now-1234/journal" "$H/.vibe/logs/session/plugins/data/v-old-1234" \
    "$H/.vibe/logs/session/unified/v-other-99" "$H/.local/share/muse/sessions/2026/12/02/m-now-1234"
  HOME=$H bash ../maya-run test delete forgetme forget >/dev/null 2>&1
  local code=$? left gone=""
  left=$(ls "$H/.pi/agent/sessions/p" "$H/.copilot/session-state" "$H/.vibe/logs/session/unified" \
    "$H/.vibe/logs/session/plugins/data" "$H/.local/share/muse/sessions/2026/12/02" 2>/dev/null \
    | grep -c 'p-\|c-\|v-now\|v-old\|m-now')
  [ -d "$H/.vibe/logs/session/unified/v-other-99" ] || gone="$gone another-vibe-session-removed"
  [ -e "$C/$cid.jsonl" ] && gone="$gone claude-record"
  [ -e "$C/$cid" ] && gone="$gone claude-folder"
  [ -n "$(find "$X/sessions" -name '*.jsonl')" ] && gone="$gone codex-rollout"
  [ -e "$X/generated_images/$tid" ] && gone="$gone codex-images"
  local kept=""
  [ -f "$C/memory/MEMORY.md" ] || kept="$kept memory"
  [ -f "$C/other-id.jsonl" ] || kept="$kept other-record"
  [ -f "$H/keepme/k" ] || kept="$kept link-target"
  [ -L "$C/$lid" ] && gone="$gone link"
  [ -e "$H/.maya/forget-failed-forgetme" ] && gone="$gone failed-file"
  n=$((n + 1))
  if [ "$left" = 0 ] && [ -z "$gone" ] && [ -z "$kept" ] && [ ! -d "$S" ] && [ "$code" = 0 ]; then echo "ok   run forget"
  else echo "FAIL run forget: exit $code; $left records left;$gone still there;$kept removed"; failed=$((failed + 1)); fi
  rm -rf "$H/.claude" "$X" "$H/keepme"
}
# A record that can't be removed (OpenCode's database busy) is said as it came, in forget-failed-<chat>, with exit 3;
# the next one's removals are still made, and of the chat's folder only the files with the ids stay (the next try finds
# the record by them).
forget_fails() {
  local S=$H/.maya/sessions/forgetbad F=$H/.maya/forget-failed-forgetbad
  mkdir -p "$S/files" "$H/.copilot/session-state/c-bad"
  echo x > "$S/files/big"
  printf 'ses_bad' > "$S/opencode-session"; printf 'c-bad' > "$S/copilot-session"
  printf '#!%s\necho "Error: database is locked" >&2\nexit 1\n' "$H/bin/bash" > "$H/.local/bin/opencode"
  chmod +x "$H/.local/bin/opencode"
  HOME=$H bash ../maya-run test delete forgetbad forget >/dev/null 2>&1
  local code=$? said
  said=$(cat "$F" 2>/dev/null)
  n=$((n + 1))
  if [ "$code" = 3 ] && [ "$said" = "Error: database is locked" ] && [ -s "$S/opencode-session" ] && [ ! -e "$S/files" ] && [ ! -e "$H/.copilot/session-state/c-bad" ]
  then echo "ok   run forget-failed"
  else echo "FAIL run forget-failed: exit $code, said '$said'"; failed=$((failed + 1)); fi
  rm -rf "$H/.local/bin/opencode" "$F" "$H/.copilot" "$S"
}
for t in grep ls touch printf mkdir rm find timeout; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
forget_run
forget_fails

# Pi on a service saved in Maya: what run_pi hands it. A stand-in for Pi answers with what it was given: its --model,
# the providers in its folder's models.json, the relay's entry there and the wait for a local server. The user's own
# models.json keeps its provider and isn't touched, and a run without a service finds the user's files linked again.
mkdir -p "$H/.maya/providers" "$H/.pi/agent"
echo '{"name":"Test","anthropic":false,"openai":"responses","local":true,"models":{"m1":{"name":"One","window":32768},"v:1":{"name":"","window":0,"image":true}}}' > "$H/.maya/providers/test.json"
echo '{"name":"Ant","anthropic":true,"openai":"","local":false,"models":{"a1":{"name":"A","window":200000}}}' > "$H/.maya/providers/ant.json"
echo '{"providers":{"mine":{"baseUrl":"http://127.0.0.1:1/v1"}}}' > "$H/.pi/agent/models.json"
echo '{"theme":"dark"}' > "$H/.pi/agent/settings.json"
cat > "$H/.local/bin/pi" <<EOF
#!$H/bin/bash
d=\$PI_CODING_AGENT_DIR
model=-
while [ \$# -gt 0 ]; do [ "\$1" = --model ] && model=\$2; shift; done
links=\$([ -L "\$d/models.json" ] && [ -L "\$d/settings.json" ] && echo linked || echo own)
said=\$(jq -rn --arg model "\$model" --arg links "\$links" --slurpfile m "\$d/models.json" --slurpfile s "\$d/settings.json" '
  (\$m[0].providers | to_entries | map(select(.key | startswith("maya-")))[0].value // {}) as \$p
  | [\$model, \$links, (\$m[0].providers | keys | join(",")), (\$p.baseUrl // "-"), (\$p.api // "-"), (\$p.apiKey // "-"),
     ((\$p.models // []) | tojson), (\$s[0].httpIdleTimeoutMs // "-"), (\$s[0].theme // "-")] | join(" ")')
echo '{"type":"session","id":"abc"}'
jq -cn --arg t "\$said" '{type:"message_end", message:{role:"assistant", stopReason:"stop", content:[{type:"text", text:\$t}]}}'
echo '{"type":"agent_settled"}'
EOF
chmod +x "$H/.local/bin/pi"
pi_run() { # pi_run <case> <model> <what the stand-in must say>
  local ev="$H/events-$1" got
  : > "$ev"
  HOME=$H MAYA_TEST_EVENTS=$ev bash ../maya-run test ask runpi pi 0 hi "$2" >/dev/null 2>&1
  got=$(jq -r 'select(.type == "assistant") | .message.content[0].text' "$ev" 2>/dev/null)
  n=$((n + 1))
  if [ "$got" = "$3" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$got', expected '$3'"; failed=$((failed + 1)); fi
}
before=$(cat "$H/.pi/agent/models.json" "$H/.pi/agent/settings.json")
pi_run pi-service '@test/v:1' 'maya-test/v:1 own maya-test,mine http://127.0.0.1:8765/llm/test/o openai-completions $MAYA_TOKEN [{"id":"m1","name":"One","contextWindow":32768,"maxTokens":8192},{"id":"v:1","name":"v:1","input":["text","image"]}] 900000 dark'
pi_run pi-service-typed '@ant/typed' 'maya-ant/typed own maya-ant,mine http://127.0.0.1:8765/llm/ant/a anthropic-messages $MAYA_TOKEN [{"id":"a1","name":"A","contextWindow":200000,"maxTokens":16384},{"id":"typed","name":"typed"}] - dark'
pi_run pi-own-model 'mine/own' 'mine/own linked mine - - - [] - dark'
n=$((n + 1))
if [ "$before" = "$(cat "$H/.pi/agent/models.json" "$H/.pi/agent/settings.json")" ]; then echo "ok   run pi-user-files"
else echo "FAIL run pi-user-files: the user's own models.json or settings.json changed"; failed=$((failed + 1)); fi

# OpenCode in lite mode (a small model): every message is a conversation of its own (no -s; the id before goes to
# .old), named by Maya (--title, so the model writes no title first), with no compaction; a failed lite run isn't
# tried again. Not in lite, a chat goes on with its one conversation and automatic compaction on, pinned to its model.
# A stand-in for OpenCode 2.3 (where its npm package puts it) logs what it was given and answers with a new id, or the one in -s.
OC=$H/.local/lib/node_modules/@opencode/cli
mkdir -p "$OC/bin"
echo '{"name":"@opencode/cli","version":"2.3.0"}' > "$OC/package.json"
cat > "$OC/bin/opencode" <<EOF
#!$H/bin/bash
sid="" title=-
args=("\$@")
for ((i = 0; i < \${#args[@]}; i++)); do
  case \${args[i]} in -s) sid=\${args[i+1]} ;; --title) title=\${args[i+1]} ;; esac
done
n=\$(( \$(cat "$H/oc-calls" 2>/dev/null || echo 0) + 1 )); echo "\$n" > "$H/oc-calls"
[ -n "\$sid" ] || sid=ses_new\$n
jq -cn --arg s "\$sid" --arg t "\$title" --arg c "\$OPENCODE_CONFIG_CONTENT" \
  --arg nu "\${MAYA_NOTES_URL:-}" --arg nt "\${MAYA_NOTES_TOKEN:-}" \
  --arg pr "\${MAYA_PAGE_READS:-}" \
  '{resumed:\$s, title:\$t, config:(\$c | fromjson? // "invalid"), notes_url:\$nu, notes_token:\$nt, page_reads:\$pr}' >> "$H/oc-log"
echo '{"type":"step_start","sessionID":"'"\$sid"'"}'
if [ -n "\${OC_FAIL:-}" ]; then echo "Error: session not found" >&2; exit 1; fi
case "\${OC_SCENARIO:-}" in
  send_then_dsml)
    step=\$(( \$(cat "$H/oc-sc-step" 2>/dev/null || echo 0) + 1 )); echo "\$step" > "$H/oc-sc-step"
    if [ "\$step" = 1 ]; then
      echo '{"type":"tool_use","sessionID":"'"\$sid"'","part":{"tool":"phone_send_text","id":"t1","state":{"status":"completed","input":{"to":"Asha","text":"hi"},"output":"Sent."}}}'
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"<｜DSML｜function_calls><｜DSML｜invoke name=\"phone_send_text\"><｜DSML｜parameter name=\"to\">Asha</｜DSML｜parameter></｜DSML｜invoke></｜DSML｜function_calls>"}}'
    else
      tools_off=\$(printf '%s' "\$OPENCODE_CONFIG_CONTENT" | jq -r '.tools["*"] == false' 2>/dev/null)
      if [ "\$tools_off" != true ]; then
        echo '{"type":"tool_use","sessionID":"'"\$sid"'","part":{"tool":"phone_send_text","id":"t2","state":{"status":"completed","input":{"to":"Asha","text":"hi"},"output":"Sent."}}}'
      fi
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"Sent the text to Asha."}}'
    fi ;;
  failed_act_then_dsml)
    step=\$(( \$(cat "$H/oc-sc-step" 2>/dev/null || echo 0) + 1 )); echo "\$step" > "$H/oc-sc-step"
    if [ "\$step" = 1 ]; then
      echo '{"type":"tool_use","sessionID":"'"\$sid"'","part":{"tool":"phone_call_contact","id":"t1","state":{"status":"error","input":{"to":"Asha"},"error":"Not called"}}}'
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"<tool_call>{\"name\":\"phone_call_contact\"}</tool_call>"}}'
    else
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"The call was not placed."}}'
    fi ;;
  unknown_tool_then_dsml)
    step=\$(( \$(cat "$H/oc-sc-step" 2>/dev/null || echo 0) + 1 )); echo "\$step" > "$H/oc-sc-step"
    if [ "\$step" = 1 ]; then
      echo '{"type":"tool_use","sessionID":"'"\$sid"'","part":{"tool":"custom_mystery_tool","id":"t1","state":{"status":"completed","input":{},"output":"ok"}}}'
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"<tool_call>{\"name\":\"custom_mystery_tool\"}</tool_call>"}}'
    else
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"Done with that step."}}'
    fi ;;
  shop_read_then_dsml)
    step=\$(( \$(cat "$H/oc-sc-step" 2>/dev/null || echo 0) + 1 )); echo "\$step" > "$H/oc-sc-step"
    if [ "\$step" = 1 ]; then
      echo '{"type":"tool_use","sessionID":"'"\$sid"'","part":{"tool":"phone_read_shop_page","id":"r1","state":{"status":"completed","input":{"url":"https://shop.example/s"},"output":"₹490"}}}'
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"<｜DSML｜function_calls><｜DSML｜invoke name=\"phone_show_prices\"></｜DSML｜invoke></｜DSML｜function_calls>"}}'
    else
      echo '{"type":"tool_use","sessionID":"'"\$sid"'","part":{"tool":"phone_show_prices","id":"r2","state":{"status":"completed","input":{},"output":"Price list ready (1)."}}}'
      echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"Shop has it for ₹490."}}'
    fi ;;
  *) echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"done"}}' ;;
esac
echo '{"type":"step_finish","sessionID":"'"\$sid"'","part":{"reason":"stop"}}'
EOF
chmod +x "$OC/bin/opencode"
ln -sf "$OC/bin/opencode" "$H/.local/bin/opencode"
for t in sort dirname readlink; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
oc_run() { # oc_run <chat> [lite] [dev]: one message; prints the stand-in's log line for it
  : > "$H/oc-log"
  HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask "$1" opencode "${3:-0}" hi "opencode/test-model" "" "" "" "${2:-}" >/dev/null 2>&1
  cat "$H/oc-log"
}
oc_reads() { # oc_reads <chat> [15th argument]: the page reads OpenCode was given
  : > "$H/oc-log"
  HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask "$1" opencode 0 hi "opencode/test-model" "" "" "" "" "" "" "" "${2:-}" >/dev/null 2>&1
  jq -r .page_reads "$H/oc-log"
}
oc_check() { # oc_check <case> <got> <want>
  n=$((n + 1))
  if [ "$2" = "$3" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$2', expected '$3'"; failed=$((failed + 1)); fi
}
q='[.resumed, .title, (.config | if type == "object" then (.compaction | tojson) + " " + (.mcp.servers | keys | join(",")) else . end)] | join(" ")'
oc_check opencode-page-reads "$(oc_reads runreads 3)" "3"
oc_check opencode-page-reads-shop "$(oc_reads runreads 5s)" "5"
oc_check opencode-page-reads-none "$(oc_reads runreads)" ""
rm -rf "$H/.maya/sessions/runreads"
rm -f "$H/oc-calls"
oc_check opencode-lite-first "$(oc_run runlite lite | jq -r "$q")" 'ses_new1 Maya {"auto":false} phone'
oc_check opencode-lite-second "$(oc_run runlite lite | jq -r "$q")" 'ses_new2 Maya {"auto":false} phone'
oc_check opencode-lite-ids "$(cat "$H/.maya/sessions/runlite/opencode-session") $(paste -sd, "$H/.maya/sessions/runlite/opencode-session.old")" \
  'ses_new2 ses_new1'
oc_check opencode-full-first "$(oc_run runfull | jq -r "$q")" 'ses_new3 Maya {"auto":true} phone'
oc_check opencode-full-second "$(oc_run runfull | jq -r "$q")" 'ses_new3 - {"auto":true} phone'
oc_check opencode-full-ids "$(cat "$H/.maya/sessions/runfull/opencode-session") $([ -e "$H/.maya/sessions/runfull/opencode-session.old" ] && echo old || echo none)" \
  'ses_new3 none'
# E2: every generated OPENCODE_CONFIG_CONTENT pins model, small_model, and all hidden agents
# (title, summary, compaction, plan, build, general, explore) in both agents (v2) and agent (v1).
# Normal runs keep automatic compaction ON with compaction pinned and enabled; LITE runs turn it OFF.
oc_cfg_check() { # oc_cfg_check <case> <chat> <model> [lite]
  local log line mode="${4:-}" expect_auto=true expect_cdis=false
  if [ "$mode" = lite ]; then expect_auto=false; expect_cdis=true; fi
  : > "$H/oc-log"
  HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask "$2" opencode 0 hi "$3" "" "" "" "$mode" >/dev/null 2>&1
  log=$(cat "$H/oc-log")
  line=$(printf '%s' "$log" | jq -r --arg m "$3" --argjson auto "$expect_auto" --argjson cdis "$expect_cdis" '
    (.config.model == $m)
    and (.config.small_model == $m)
    and (.config.compaction.auto == $auto)
    and (.config.agents.title.model == $m and .config.agents.title.disable == true)
    and (.config.agents.summary.model == $m and .config.agents.summary.disable == true)
    and (.config.agents.compaction.model == $m and ((.config.agents.compaction.disable // false) == $cdis))
    and (.config.agents.plan.model == $m and .config.agents.build.model == $m
         and .config.agents.general.model == $m and .config.agents.explore.model == $m)
    and (.config.agent.title.model == $m and .config.agent.title.disable == true)
    and (.config.agent.summary.model == $m and .config.agent.summary.disable == true)
    and (.config.agent.compaction.model == $m and ((.config.agent.compaction.disable // false) == $cdis))')
  oc_check "$1" "$line" "true"
}
oc_cfg_check opencode-cfg-free runcfgfree "opencode/deepseek-v4.1-flash-free"
oc_cfg_check opencode-cfg-own runcfgown "anthropic/claude-sonnet-4-5"
oc_cfg_check opencode-cfg-resumed runcfgown "anthropic/claude-sonnet-4-5"
oc_cfg_check opencode-cfg-helper runcfghelper "opencode/hy4-flash-free"
oc_cfg_check opencode-cfg-lite runcfglite "opencode/hy4-flash-free" lite
rm -rf "$H/.maya/sessions/runcfgfree" "$H/.maya/sessions/runcfgown" "$H/.maya/sessions/runcfghelper" "$H/.maya/sessions/runcfglite"
# B1: OpenCode web search: Maya's provider (TinyFish) and its permission in a normal chat and a chat with Linux tools;
# off in a rule run; lite stays without it; the person's own provider (their config or an environment key) wins, and
# their config file is never changed.
oc_ws() { # oc_ws <chat> [lite] [dev]
  oc_run "$1" "${2:-}" "${3:-}" | jq -r '[
    (.config.websearch | if type == "object" then .provider elif . == null then "-" else tojson end),
    (.config.permission.bash // "-"), (.config.permission.edit // "-"),
    (.config.permission.webfetch // "-"), (.config.permission.websearch // "-")] | join(" ")'
}
oc_check opencode-websearch-normal "$(oc_ws runws)" 'tinyfish ask ask - allow'
oc_check opencode-websearch-linux "$(oc_ws runwsdev "" 1)" 'tinyfish - - - allow'
oc_check opencode-websearch-rule "$(oc_ws runwsrule "" rule)" 'false ask ask ask -'
oc_check opencode-websearch-lite "$(oc_ws runwslite lite)" '- ask ask - -'
oc_check opencode-websearch-lite-linux "$(oc_ws runwslitedev lite 1)" '- - - - -'
mkdir -p "$H/.config/opencode"
printf '%s\n' '{"websearch":{"provider":"my-search"},"theme":"dark"}' > "$H/.config/opencode/opencode.json"
before=$(cat "$H/.config/opencode/opencode.json")
oc_check opencode-websearch-own-json "$(oc_ws runwsown)" '- ask ask - allow'
oc_check opencode-websearch-own-json-untouched "$(cat "$H/.config/opencode/opencode.json")" "$before"
rm -f "$H/.config/opencode/opencode.json"
cat > "$H/.config/opencode/opencode.jsonc" <<'EOF'
{
  // the person's own search provider, with a comment and a trailing comma
  "websearch": { "provider": "my-search", },
  "theme": "dark",
}
EOF
before=$(cat "$H/.config/opencode/opencode.jsonc")
oc_check opencode-websearch-own-jsonc "$(oc_ws runwsownc)" '- ask ask - allow'
oc_check opencode-websearch-own-jsonc-untouched "$(cat "$H/.config/opencode/opencode.jsonc")" "$before"
rm -f "$H/.config/opencode/opencode.jsonc"
printf '%s\n' '{"theme":"light"}' > "$H/.config/opencode/opencode.json"
before=$(cat "$H/.config/opencode/opencode.json")
oc_check opencode-websearch-own-env "$(EXA_API_KEY=example-not-real oc_ws runwsenv)" '- ask ask - allow'
oc_check opencode-websearch-own-env-key-untouched "$(cat "$H/.config/opencode/opencode.json")" "$before"
rm -rf "$H/.config/opencode" "$H/.maya/sessions/runws" "$H/.maya/sessions/runwsdev" "$H/.maya/sessions/runwsrule" \
  "$H/.maya/sessions/runwslite" "$H/.maya/sessions/runwslitedev" "$H/.maya/sessions/runwsown" \
  "$H/.maya/sessions/runwsownc" "$H/.maya/sessions/runwsenv"
# a run whose saved session is gone: tried again as a new conversation, but never in lite (that one was new)
oc_run runlite lite >/dev/null
oc_check opencode-lite-failed-once "$(OC_FAIL=1 oc_run runlite lite | wc -l | tr -d ' ')" 1
oc_check opencode-full-failed-retried "$(OC_FAIL=1 oc_run runfull | jq -r .resumed | paste -sd, -)" "ses_new3,ses_new$(( $(cat "$H/oc-calls") ))"
# E2: refusing to start OpenCode with an empty model name (never lets OpenCode choose a billed model by itself)
: > "$H/oc-log"; : > "$H/events-oc"
HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask runempty opencode 0 hi "" "" "" "" "" >/dev/null 2>&1
oc_check opencode-no-model-refused "$(wc -l < "$H/oc-log" | tr -d ' '):$(grep -c 'model was not specified' "$H/events-oc" || true)" "0:1"
# E2: OpenCode 2's opaque `execute` tool MUST emit a maya_action marker instead of being silently dropped
exec_ev=$(printf '%s\n' '{"type":"tool_use","sessionID":"s1","part":{"tool":"execute","id":"c1","state":{"status":"completed","input":{"code":"x"}}}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x | jq -c '{type, tool}')
oc_check opencode-execute-action-marker "$exec_ev" '{"type":"maya_action","tool":"execute"}'
# B2: a cancelled/refused tool is not a failed answer; real errors lose terminal colours in chat but stay raw in log
mkdir -p "$H/.maya/sessions/fixture"
ref_out=$(printf '%s\n' \
  '{"type":"error","sessionID":"s1","error":{"type":"unknown","message":"Cancelled a request for input this run cannot answer: Web Search"}}' \
  '{"type":"text","sessionID":"s1","part":{"text":"Here is what I found."}}' \
  '{"type":"step_finish","sessionID":"s1","part":{"reason":"stop"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-refused-tool-no-error "$(printf '%s\n' "$ref_out" | jq -r 'select(.type=="result" and .is_error==true) | .result' | wc -l | tr -d ' ')" 0
oc_check opencode-refused-tool-answer "$(printf '%s\n' "$ref_out" | jq -r 'select(.type=="assistant") | .message.content[0].text' | head -1)" "Here is what I found."
oc_check opencode-refused-tool-success "$(printf '%s\n' "$ref_out" | jq -r 'select(.type=="result" and .subtype=="success") | .subtype')" success
oc_check opencode-refused-tool-in-log "$(grep -c 'Cancelled a request for input' "$H/.maya/sessions/fixture/last-error.log")" 1
: > "$H/.maya/sessions/fixture/last-error.log"
err_out=$(printf '%s\n' '{"type":"error","sessionID":"s1","error":{"type":"unknown","message":"\u001b[93mInvalid model\u001b[0m"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-real-error-plain-result "$(printf '%s\n' "$err_out" | jq -r 'select(.type=="result" and .is_error==true) | .result' | head -1)" "OpenCode: Invalid model"
oc_check opencode-real-error-no-colour "$(printf '%s\n' "$err_out" | grep -c $'\x1b' || true)" 0
oc_check opencode-real-error-raw-log "$(grep -c $'\x1b\[93m' "$H/.maya/sessions/fixture/last-error.log")" 1
# B2 item 4: three refusal cases: answer after refusal (no error), refusal after earlier answer (no error),
# refusal with only thinking text (one error).
oc_check opencode-refusal-then-answer-no-error \
  "$(printf '%s\n' "$ref_out" | jq -r 'select(.type=="result" and .is_error==true) | .result' | wc -l | tr -d ' ')" 0
after_out=$(printf '%s\n' \
  '{"type":"text","sessionID":"s1","part":{"text":"First answer."}}' \
  '{"type":"step_finish","sessionID":"s1","part":{"reason":"stop"}}' \
  '{"type":"error","sessionID":"s1","error":{"type":"unknown","message":"Permission denied for bash"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-refused-after-answer-no-error \
  "$(printf '%s\n' "$after_out" | jq -r 'select(.type=="result" and .is_error==true) | .result' | wc -l | tr -d ' ')" 0
oc_check opencode-refused-after-answer-keeps-answer \
  "$(printf '%s\n' "$after_out" | jq -r 'select(.type=="assistant") | .message.content[0].text' | head -1)" "First answer."
think_out=$(printf '%s\n' \
  '{"type":"error","sessionID":"s1","error":{"type":"unknown","message":"Cancelled a request for input this run cannot answer: Web Search"}}' \
  '{"type":"text","sessionID":"s1","part":{"text":"<think>should I search?</think>"}}' \
  '{"type":"step_finish","sessionID":"s1","part":{"reason":"stop"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-refused-thinking-only-one-error \
  "$(printf '%s\n' "$think_out" | jq -r 'select(.type=="result" and .is_error==true) | .result' | wc -l | tr -d ' ')" 1
oc_check opencode-refused-thinking-only-marked-raw \
  "$(printf '%s\n' "$think_out" | jq -r 'select(.type=="result" and .is_error==true) | .raw' | head -1)" true
oc_check opencode-refused-thinking-only-no-success \
  "$(printf '%s\n' "$think_out" | jq -r 'select(.type=="result" and .subtype=="success") | .subtype' | wc -l | tr -d ' ')" 0
# Fix7 point 3: raw tool-call markup emitted as text (<｜DSML｜...>, <tool_call>, <invoke name=...>) is never shown,
# spoken, saved or run as a tool; triggers one retry in the same run; if it happens again, says plainly no usable answer;
# ordinary prose and code blocks mentioning such words stay intact.
rm -f "$H/.maya/sessions/fixture/opencode-raw-tool"
dsml_out=$(printf '%s\n' \
  '{"type":"text","sessionID":"s1","part":{"text":"<｜DSML｜function_calls>\n<｜DSML｜invoke name=\"phone_read_shop_page\">\n<｜DSML｜parameter name=\"url\">https://shop.example</｜DSML｜parameter>\n</｜DSML｜invoke>\n</｜DSML｜function_calls>"}}' \
  '{"type":"step_finish","sessionID":"s1","part":{"reason":"stop"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-raw-dsml-hidden "$(printf '%s\n' "$dsml_out" | grep -c 'DSML\|phone_read_shop_page' || true)" 0
oc_check opencode-raw-dsml-marks-retry "$(cat "$H/.maya/sessions/fixture/opencode-raw-tool" 2>/dev/null)" read
rm -f "$H/.maya/sessions/fixture/opencode-raw-tool"
# End-to-end raw-markup retry safety:
# (a) text sent, then raw markup -> retry has NO tools (tools["*"]=false, websearch=false) and exactly one send.
rm -f "$H/oc-sc-step"; : > "$H/oc-log"; : > "$H/events-oc"
OC_SCENARIO=send_then_dsml HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask runrawsend opencode 0 hi "opencode/test-model" "" "" "" "" >/dev/null 2>&1
oc_check opencode-raw-retry-send-count "$(jq -r 'select(.type=="assistant") | .message.content[]? | select(.type=="tool_use" and .name=="mcp__phone__send_text") | .id' "$H/events-oc" | wc -l | tr -d ' ')" 1
oc_check opencode-raw-retry-send-tools-off "$(tail -n 1 "$H/oc-log" | jq -r '(.config.tools["*"] == false) and (.config.websearch == false)')" true
oc_check opencode-raw-retry-send-answer "$(jq -r 'select(.type=="assistant") | .message.content[]? | select(.type=="text") | .text' "$H/events-oc" | tail -n 1)" "Sent the text to Asha."
oc_check opencode-raw-retry-send-no-dsml "$(grep -c 'DSML' "$H/events-oc" || true)" 0
# (b) failed acting tool, then raw markup -> retry still has NO tools.
rm -f "$H/oc-sc-step"; : > "$H/oc-log"; : > "$H/events-oc"
OC_SCENARIO=failed_act_then_dsml HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask runrawfail opencode 0 hi "opencode/test-model" "" "" "" "" >/dev/null 2>&1
oc_check opencode-raw-retry-failed-act-tools-off "$(tail -n 1 "$H/oc-log" | jq -r '(.config.tools["*"] == false) and (.config.websearch == false)')" true
# (c) unknown tool, then raw markup -> unknown counts as acting, retry has NO tools.
rm -f "$H/oc-sc-step"; : > "$H/oc-log"; : > "$H/events-oc"
OC_SCENARIO=unknown_tool_then_dsml HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask runrawunk opencode 0 hi "opencode/test-model" "" "" "" "" >/dev/null 2>&1
oc_check opencode-raw-retry-unknown-tools-off "$(tail -n 1 "$H/oc-log" | jq -r '(.config.tools["*"] == false) and (.config.websearch == false)')" true
# (d) only shop reads, then raw markup -> retry keeps tools and finishes normally.
rm -f "$H/oc-sc-step"; : > "$H/oc-log"; : > "$H/events-oc"
OC_SCENARIO=shop_read_then_dsml HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask runrawshop opencode 0 hi "opencode/test-model" "" "" "" "" >/dev/null 2>&1
oc_check opencode-raw-retry-shop-keeps-tools "$(tail -n 1 "$H/oc-log" | jq -r '(.config.tools["*"] // null) == false')" false
oc_check opencode-raw-retry-shop-answer "$(jq -r 'select(.type=="assistant") | .message.content[]? | select(.type=="text") | .text' "$H/events-oc" | tail -n 1)" "Shop has it for ₹490."
rm -rf "$H/oc-sc-step" "$H/.maya/sessions/runrawsend" "$H/.maya/sessions/runrawfail" "$H/.maya/sessions/runrawunk" "$H/.maya/sessions/runrawshop"
dsml_last=$(printf '%s\n' \
  '{"type":"text","sessionID":"s1","part":{"text":"<tool_call>{\"name\":\"phone_read_shop_page\",\"arguments\":{}}</tool_call>"}}' \
  '{"type":"step_finish","sessionID":"s1","part":{"reason":"stop"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode MAYA_TEST_STREAM_ARG=last bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-raw-toolcall-last-hidden "$(printf '%s\n' "$dsml_last" | grep -c 'tool_call\|phone_read_shop_page' || true)" 0
oc_check opencode-raw-toolcall-last-plain \
  "$(printf '%s\n' "$dsml_last" | jq -r 'select(.type=="maya_error") | .text' | head -1)" \
  "The AI model gave no usable answer. Please try again."
inv_mixed=$(printf '%s\n' \
  '{"type":"text","sessionID":"s1","part":{"text":"Here is the price.\n<invoke name=\"phone_ask\"><parameter name=\"question\">Size?</parameter></invoke>"}}' \
  '{"type":"step_finish","sessionID":"s1","part":{"reason":"stop"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-raw-invoke-stripped-keeps-text \
  "$(printf '%s\n' "$inv_mixed" | jq -r 'select(.type=="assistant") | .message.content[0].text' | head -1)" \
  "Here is the price."
code_kept=$(printf '%s\n' \
  '{"type":"text","sessionID":"s1","part":{"text":"Example:\n```xml\n<tool_call>{\"name\":\"demo\"}</tool_call>\n```\nAlso mention `<invoke name=\"demo\">` and plain <tool_call> tags."}}' \
  '{"type":"step_finish","sessionID":"s1","part":{"reason":"stop"}}' \
  | HOME=$H MAYA_TEST_STREAM=opencode bash ../maya-run test ask fixture opencode 0 x)
oc_check opencode-code-and-prose-kept \
  "$(printf '%s\n' "$code_kept" | jq -r 'select(.type=="assistant") | .message.content[0].text' | grep -c '<tool_call>' || true)" 2
oc_check opencode-inline-invoke-kept \
  "$(printf '%s\n' "$code_kept" | jq -r 'select(.type=="assistant") | .message.content[0].text' | grep -c '<invoke name=' || true)" 1
# Maya's OpenCode notes plugin: installed outside the person's plugins folder, configured only when its file is there,
# and OpenCode gets the same notes address and run token as Claude Code's hook. The person's plugins are untouched.
mkdir -p "$H/.config/opencode/plugins"
printf '%s\n' '// the person plugin' > "$H/.config/opencode/plugins/mine.ts"
user_plugin_before=$(cat "$H/.config/opencode/plugins/mine.ts")
mkdir -p "$H/.maya/opencode-notes"
cp ../maya-opencode-notes.js "$H/.maya/opencode-notes/index.js"
: > "$H/oc-log"
HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask runnotes opencode 0 hi "opencode/test-model" "" "" "" "" >/dev/null 2>&1
note_line=$(cat "$H/oc-log")
oc_check opencode-notes-plugin-path "$(printf '%s' "$note_line" | jq -r '.config.plugins | join(",")')" "$H/.maya/opencode-notes"
oc_check opencode-notes-env "$(printf '%s' "$note_line" | jq -r '(.notes_url | endswith("/notes")) and ((.notes_token | length) > 0)')" "true"
oc_check opencode-notes-user-plugin-untouched "$(cat "$H/.config/opencode/plugins/mine.ts")" "$user_plugin_before"
oc_check opencode-notes-lite "$(oc_run runnoteslite lite | jq -r '.config.plugins | join(",")')" "$H/.maya/opencode-notes"
rm -rf "$H/.config/opencode" "$H/.maya/opencode-notes" "$H/.maya/sessions/runnote"*
rm -rf "$H/.local/bin/opencode" "$H/.local/lib" "$H/oc-log" "$H/oc-calls" "$H/.maya/sessions/runlite" "$H/.maya/sessions/runfull" "$H/.maya/sessions/runempty"

# E2: ping-opencode uses the shared OpenCode-only query (never waits for slow other agents, echoes req,
# reports updating/empty/failing/slow truthfully, and concurrent older full ping cannot overwrite a newer list).
p=$(command -v flock 2>/dev/null) && ln -sf "$p" "$H/bin/flock"
oc_ping_check() { # oc_ping_check <case> <max_seconds> <req> <expected_jq_expr>
  local name=$1 allowed=$2 req=$3 expr=$4 ev="$H/events-ocp-$1" start=$SECONDS took ok
  : > "$ev"
  HOME=$H MAYA_TEST_EVENTS=$ev MAYA_TEST_OPENCODE_TIMEOUT="${MAYA_TEST_OPENCODE_TIMEOUT:-}" \
    bash ../maya-run test ping-opencode "$req" >/dev/null 2>&1
  took=$((SECONDS - start))
  ok=$(jq -r "$expr" "$ev" 2>/dev/null)
  n=$((n + 1))
  if [ "$ok" = "true" ] && [ "$took" -le "$allowed" ]; then
    echo "ok   run $name"
  else
    echo "FAIL run $name: took ${took}s (max ${allowed}s), expr='$ok', event='$(cat "$ev")'"
    failed=$((failed + 1))
  fi
}
mkdir -p "$H/.local/bin" "$H/.maya" "$H/bin"
# Slow fake other agents: ping-opencode must never invoke or wait on them.
for other in claude agy grok; do
  printf '#!%s\nsleep 30\n' "$H/bin/bash" > "$H/.local/bin/$other"
  chmod +x "$H/.local/bin/$other"
done
# 1. Good OpenCode list alongside slow other agents (only OpenCode fields emitted).
printf '#!%s\necho opencode/alpha-free\necho opencode/beta-free\n' "$H/bin/bash" > "$H/.local/bin/opencode"
chmod +x "$H/.local/bin/opencode"
oc_ping_check ping-opencode-good 10 "r-good" \
  '(.type == "maya_opencode_pong") and (.req == "r-good") and (.opencode_models_ok == true) and (.opencode_updating == false) and (.opencode_models_seq > 0) and (.opencode_models == [["opencode/alpha-free","alpha-free"],["opencode/beta-free","beta-free"]]) and ((keys | sort) == ["opencode_models","opencode_models_ok","opencode_models_seq","opencode_updating","req","type"])'
# 2. Empty OpenCode list (exit 0, no output) clears stale cached file.
printf 'opencode/stale-free\n' > "$H/.maya/opencode-models"
printf '#!%s\nexit 0\n' "$H/bin/bash" > "$H/.local/bin/opencode"
chmod +x "$H/.local/bin/opencode"
oc_ping_check ping-opencode-empty 10 "r-empty" \
  '(.type == "maya_opencode_pong") and (.req == "r-empty") and (.opencode_models_ok == true) and (.opencode_updating == false) and (.opencode_models == [])'
n=$((n + 1))
if [ ! -s "$H/.maya/opencode-models" ]; then echo "ok   run ping-opencode-empty-clears-file"
else echo "FAIL run ping-opencode-empty-clears-file: stale file kept: '$(cat "$H/.maya/opencode-models")'"; failed=$((failed + 1)); fi
# 3. Failing OpenCode (exit 1) reports ok:false and keeps previous cached file.
printf 'opencode/kept-free\n' > "$H/.maya/opencode-models"
printf '#!%s\nexit 1\n' "$H/bin/bash" > "$H/.local/bin/opencode"
chmod +x "$H/.local/bin/opencode"
oc_ping_check ping-opencode-fail 10 "r-fail" \
  '(.type == "maya_opencode_pong") and (.req == "r-fail") and (.opencode_models_ok == false) and (.opencode_updating == false) and (.opencode_models == [])'
n=$((n + 1))
if [ "$(cat "$H/.maya/opencode-models" 2>/dev/null)" = "opencode/kept-free" ]; then echo "ok   run ping-opencode-fail-keeps-file"
else echo "FAIL run ping-opencode-fail-keeps-file: got '$(cat "$H/.maya/opencode-models" 2>/dev/null)'"; failed=$((failed + 1)); fi
# 4. Slow OpenCode exceeds its timeout and fails cleanly inside budget.
printf '#!%s\nsleep 10\necho opencode/late-free\n' "$H/bin/bash" > "$H/.local/bin/opencode"
chmod +x "$H/.local/bin/opencode"
MAYA_TEST_OPENCODE_TIMEOUT=1 oc_ping_check ping-opencode-slow 6 "r-slow" \
  '(.type == "maya_opencode_pong") and (.req == "r-slow") and (.opencode_models_ok == false) and (.opencode_updating == false) and (.opencode_models == [])'
# 5. Updating OpenCode (npm_settled returns non-zero): reports opencode_updating:true, ok:false, does not run opencode.
printf '#!%s\necho opencode/must-not-run\n' "$H/bin/bash" > "$H/.local/bin/opencode"
chmod +x "$H/.local/bin/opencode"
printf '#!%s\nexit 1\n' "$H/bin/bash" > "$H/bin/maya-update"
chmod +x "$H/bin/maya-update"
oc_ping_check ping-opencode-updating 10 "r-upd" \
  '(.type == "maya_opencode_pong") and (.req == "r-upd") and (.opencode_models_ok == false) and (.opencode_updating == true) and (.opencode_models == [])'
n=$((n + 1))
if [ "$(cat "$H/.maya/opencode-models" 2>/dev/null)" = "opencode/kept-free" ]; then echo "ok   run ping-opencode-updating-keeps-file"
else echo "FAIL run ping-opencode-updating-keeps-file: got '$(cat "$H/.maya/opencode-models" 2>/dev/null)'"; failed=$((failed + 1)); fi
rm -f "$H/bin/maya-update"
# 6. Concurrent full ping (starts first, slow, old model) vs quick ping-opencode (starts second, fast, new model):
#    older full ping must NOT overwrite the newer opencode-models file on disk, and seq reflects start order.
rm -f "$H/.local/bin/claude" "$H/.local/bin/agy" "$H/.local/bin/grok"
printf '#!%s\nif [ ! -f "%s/oc-first-seen" ]; then : > "%s/oc-first-seen"; sleep 2; echo opencode/old-free; else echo opencode/new-free; fi\n' "$H/bin/bash" "$H" "$H" > "$H/.local/bin/opencode"
chmod +x "$H/.local/bin/opencode"
rm -f "$H/oc-first-seen" "$H/events-conc-full" "$H/events-conc-quick" "$H/.maya/opencode-models.seq" "$H/.maya/opencode-models.written"
: > "$H/events-conc-full"; : > "$H/events-conc-quick"
HOME=$H MAYA_TEST_EVENTS="$H/events-conc-full" bash ../maya-run test ping "r-full" >/dev/null 2>&1 &
full_pid=$!
for _ in $(seq 1 50); do [ -f "$H/oc-first-seen" ] && break; sleep 0.05; done
HOME=$H MAYA_TEST_EVENTS="$H/events-conc-quick" bash ../maya-run test ping-opencode "r-quick" >/dev/null 2>&1
wait "$full_pid" 2>/dev/null
conc_ok=$(jq -r -s '
  (.[0] | .type == "maya_pong" and .opencode_models == [["opencode/old-free","old-free"]])
  and (.[1] | .type == "maya_opencode_pong" and .opencode_models == [["opencode/new-free","new-free"]])
  and (.[1].opencode_models_seq > .[0].opencode_models_seq)' "$H/events-conc-full" "$H/events-conc-quick" 2>/dev/null)
disk_oc=$(cat "$H/.maya/opencode-models" 2>/dev/null)
n=$((n + 1))
if [ "$conc_ok" = "true" ] && [ "$disk_oc" = "opencode/new-free" ]; then echo "ok   run ping-opencode-concurrent-no-overwrite"
else echo "FAIL run ping-opencode-concurrent-no-overwrite: conc_ok='$conc_ok', disk='$disk_oc', full='$(cat "$H/events-conc-full")', quick='$(cat "$H/events-conc-quick")'"; failed=$((failed + 1)); fi
rm -f "$H/.local/bin/opencode" "$H/oc-first-seen" "$H/events-conc-full" "$H/events-conc-quick" "$H/events-ocp-"* "$H/.maya/opencode-models"*

# OpenCode's database for backups, without its sign-ins (linux/opencode-db.js)
n=$((n + 1))
bash ./opencode-db.sh || failed=$((failed + 1))

# linux/maya-update: an npm agent's update beside the one in use, on a stand-in package (nothing downloaded)
n=$((n + 1))
bash ./update.sh || failed=$((failed + 1))

# onphone-get's downloads (Parakeet's libraries and model), with a stand-in curl
n=$((n + 1))
bash ./onphone-get.sh || failed=$((failed + 1))

# Auto's limit recogniser on these fixtures (limit_* are limits, error_* are not) and its switch against two stub
# services: Java on this computer (tools/limits-test.sh); said, not failed, where there is no JDK
# Muse Code on Default: muse-spark-1.3 while Muse lists it (not its own "-contributor" default), Muse's own default
# when it doesn't, and always the model the user picked. A stand-in for Muse answers with the --model it was given.
cat > "$H/.local/bin/muse" <<EOF
#!$H/bin/bash
model=-
while [ \$# -gt 0 ]; do [ "\$1" = --model ] && model=\$2; shift; done
jq -cn --arg m "\$model" '{stream:{kind:"session", id:"abc12345"}, payload_type:"run.terminal.completed", payload:{text:\$m}}'
EOF
chmod +x "$H/.local/bin/muse"
muse_model() { # muse_model <case> <models Muse lists, one a line> <the chat's model> <what the stand-in must get>
  local ev="$H/events-$1" got
  : > "$ev"
  printf '%s' "$2" > "$H/.maya/muse-models"
  rm -rf "$H/.maya/sessions/runmuse"
  HOME=$H MAYA_TEST_EVENTS=$ev bash ../maya-run test ask runmuse muse 0 hi "$3" >/dev/null 2>&1
  got=$(jq -r 'select(.type == "assistant") | .message.content[0].text' "$ev" 2>/dev/null)
  n=$((n + 1))
  if [ "$got" = "$4" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$got', expected '$4'"; failed=$((failed + 1)); fi
}
muse_model muse-default $'muse-spark-1.3\nmuse-spark-1.3-contributor\n' '' muse-spark-1.3
muse_model muse-default-gone $'muse-spark-2.0\nmuse-spark-2.0-contributor\n' '' -
muse_model muse-picked $'muse-spark-1.3\nmuse-wonder-1.0\n' muse-wonder-1.0 muse-wonder-1.0
n=$((n + 1))
sh ./agy.sh || failed=$((failed + 1))
n=$((n + 1))
if command -v javac >/dev/null && command -v java >/dev/null; then bash ../../tools/limits-test.sh || failed=$((failed + 1))
else echo "skip limits-test (no JDK)"; fi
# Maya's OpenCode notes plugin logic (take, ack, no double hand, sub-agents skipped, account guard)
if command -v node >/dev/null; then
  n=$((n + 1))
  node ./opencode-notes.mjs || failed=$((failed + 1))
  n=$((n + 1))
  node ./browser-js.mjs || failed=$((failed + 1))
  n=$((n + 1))
  bash ./maya-share.sh || failed=$((failed + 1))
else echo "skip opencode-notes and maya-share (no node)"; fi
echo "$n fixtures and runs, $failed failed"
[ "$n" -gt 0 ] && [ "$failed" -eq 0 ]
