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

# SM-1: the agent's deletes ask the user on Maya's card first. Here no card can be asked (no Maya), so a workspace
# file and a git reset --hard are refused and nothing is deleted; a temp file needs no card and goes.
guard_run() {
  local tmpf; tmpf=$(mktemp)
  echo keep > "$H/keep.txt"
  printf '#!%s\necho '"'"'{"type":"system","session_id":"abc"}'"'"'\nrm "%s/keep.txt" 2>/dev/null; echo $? > "%s/rc-keep"\nrm "%s"; echo $? > "%s/rc-tmp"\ngit reset --hard >/dev/null 2>&1; echo $? > "%s/rc-git"\n' \
    "$H/bin/bash" "$H" "$H" "$tmpf" "$H" "$H" > "$H/.local/bin/claude"
  chmod +x "$H/.local/bin/claude"
  HOME=$H MAYA_TEST_EVENTS="$H/events-guard" bash ../maya-run test ask runguard claude 0 hi >/dev/null 2>&1
  local got
  got="keep=$(cat "$H/rc-keep" 2>/dev/null) file=$([ -f "$H/keep.txt" ] && echo kept || echo gone) tmp=$(cat "$H/rc-tmp" 2>/dev/null)"
  got="$got tmpfile=$([ -e "$tmpf" ] && echo kept || echo gone) git=$(cat "$H/rc-git" 2>/dev/null)"
  n=$((n + 1))
  if [ "$got" = "keep=1 file=kept tmp=0 tmpfile=gone git=1" ]; then echo "ok   run guard-deletes"
  else echo "FAIL run guard-deletes: $got"; failed=$((failed + 1)); fi
  /bin/rm -f "$H/keep.txt" "$H"/rc-* "$tmpf"
}
guard_run
# which commands ask before they delete (maya-run guardcheck)
for c in "ask:git reset --hard" "ok:git reset HEAD" "ask:git clean -fd" "ok:git clean -n" "ask:git push --force origin main" \
  "ok:git push origin main" "ask:git push origin :old" "ask:git branch -D x" "ask:git rm a.txt" "ok:git rm --cached a.txt" \
  "ask:git stash drop" "ok:git status" "ask:rm -rf src" "ok:rm -rf /tmp/build" "ask:rm -rf /tmp/../root" "ok:rm -rf node_modules" \
  "ask:rmdir old" "ask:gh repo delete me/x" "ok:gh pr list"; do
  want=${c%%:*}; cmd=${c#*:}
  got=$(HOME=$H bash ../maya-run test guardcheck $cmd)
  n=$((n + 1))
  if [ "$got" = "$want" ]; then echo "ok   guardcheck $cmd"
  else echo "FAIL guardcheck $cmd: $got, expected $want"; failed=$((failed + 1)); fi
done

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
# the chat's folder goes all the same, and the next one's removals are still made.
forget_fails() {
  local S=$H/.maya/sessions/forgetbad F=$H/.maya/forget-failed-forgetbad
  mkdir -p "$S" "$H/.copilot/session-state/c-bad"
  printf 'ses_bad' > "$S/opencode-session"; printf 'c-bad' > "$S/copilot-session"
  printf '#!%s\necho "Error: database is locked" >&2\nexit 1\n' "$H/bin/bash" > "$H/.local/bin/opencode"
  chmod +x "$H/.local/bin/opencode"
  HOME=$H bash ../maya-run test delete forgetbad forget >/dev/null 2>&1
  local code=$? said
  said=$(cat "$F" 2>/dev/null)
  n=$((n + 1))
  if [ "$code" = 3 ] && [ "$said" = "Error: database is locked" ] && [ ! -d "$S" ] && [ ! -e "$H/.copilot/session-state/c-bad" ]
  then echo "ok   run forget-failed"
  else echo "FAIL run forget-failed: exit $code, said '$said'"; failed=$((failed + 1)); fi
  rm -rf "$H/.local/bin/opencode" "$F" "$H/.copilot"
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
# tried again. Not in lite, a chat goes on with its one conversation and the config has no compaction key. A stand-in
# for OpenCode 2.3 (where its npm package puts it) logs what it was given and answers with a new id, or the one in -s.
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
  '{resumed:\$s, title:\$t, config:(\$c | fromjson? // "invalid")}' >> "$H/oc-log"
echo '{"type":"step_start","sessionID":"'"\$sid"'"}'
if [ -n "\${OC_FAIL:-}" ]; then echo "Error: session ended" >&2; exit 1; fi
left=\$(cat "$H/oc-reset-left" 2>/dev/null || echo 0)
if [ "\$left" -gt 0 ]; then
  echo \$((left - 1)) > "$H/oc-reset-left"
  echo '{"type":"error","sessionID":"'"\$sid"'","error":{"name":"APIError","data":{"message":"read ECONNRESET"}}}'
  echo "Error: read ECONNRESET" >&2; exit 1
fi
echo '{"type":"text","sessionID":"'"\$sid"'","part":{"text":"done"}}'
echo '{"type":"step_finish","sessionID":"'"\$sid"'","part":{"reason":"stop"}}'
EOF
chmod +x "$OC/bin/opencode"
ln -sf "$OC/bin/opencode" "$H/.local/bin/opencode"
for t in sort dirname readlink; do p=$(command -v "$t") && ln -sf "$p" "$H/bin/$t"; done
oc_run() { # oc_run <chat> [lite]: one message; prints the stand-in's log line for it
  : > "$H/oc-log"
  HOME=$H MAYA_TEST_EVENTS="$H/events-oc" bash ../maya-run test ask "$1" opencode 0 hi "" "" "" "" "${2:-}" >/dev/null 2>&1
  cat "$H/oc-log"
}
oc_check() { # oc_check <case> <got> <want>
  n=$((n + 1))
  if [ "$2" = "$3" ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$2', expected '$3'"; failed=$((failed + 1)); fi
}
q='[.resumed, .title, (.config | if type == "object" then (.compaction | tojson) + " " + (.mcp.servers | keys | join(",")) else . end)] | join(" ")'
rm -f "$H/oc-calls"
oc_check opencode-lite-first "$(oc_run runlite lite | jq -r "$q")" 'ses_new1 Maya {"auto":false} phone'
oc_check opencode-lite-second "$(oc_run runlite lite | jq -r "$q")" 'ses_new2 Maya {"auto":false} phone'
oc_check opencode-lite-ids "$(cat "$H/.maya/sessions/runlite/opencode-session") $(paste -sd, "$H/.maya/sessions/runlite/opencode-session.old")" \
  'ses_new2 ses_new1'
oc_check opencode-full-first "$(oc_run runfull | jq -r "$q")" 'ses_new3 - null phone'
oc_check opencode-full-second "$(oc_run runfull | jq -r "$q")" 'ses_new3 - null phone'
oc_check opencode-full-ids "$(cat "$H/.maya/sessions/runfull/opencode-session") $([ -e "$H/.maya/sessions/runfull/opencode-session.old" ] && echo old || echo none)" \
  'ses_new3 none'
# a failed run whose error names a session: tried again as a new conversation, but never in lite (that one was new)
oc_run runlite lite >/dev/null
oc_check opencode-lite-failed-once "$(OC_FAIL=1 oc_run runlite lite | wc -l | tr -d ' ')" 1
oc_check opencode-full-failed-retried "$(OC_FAIL=1 oc_run runfull | jq -r .resumed | paste -sd, -)" "ses_new3,ses_new$(( $(cat "$H/oc-calls") ))"
# AG-1: a dropped connection (ECONNRESET) is tried once more in the same conversation, without OpenCode's error;
# dropped twice, the chat gets one plain message
echo 1 > "$H/oc-reset-left"; : > "$H/events-oc"
oc_check opencode-reset-retried "$(oc_run runfull | jq -r .resumed | sort | uniq -c | awk '{print $1}') $(cat "$H/oc-reset-left")" "2 0"
oc_check opencode-reset-quiet "$(jq -r 'select(.type == "result" and .is_error == true) | .result' "$H/events-oc" | wc -l | tr -d ' ')" 0
oc_check opencode-reset-step "$(jq -r 'select(.type == "maya_step") | .text' "$H/events-oc")" "The connection to the model dropped. Trying once more…"
echo 2 > "$H/oc-reset-left"; : > "$H/events-oc"
oc_check opencode-reset-twice "$(oc_run runfull | wc -l | tr -d ' ') $(jq -r 'select(.type == "maya_error") | .text' "$H/events-oc" | grep -c 'dropped twice')" "2 1"
rm -f "$H/oc-reset-left"
rm -rf "$H/.local/bin/opencode" "$H/.local/lib" "$H/oc-log" "$H/oc-calls" "$H/.maya/sessions/runlite" "$H/.maya/sessions/runfull"

# OpenCode's database for backups, without its sign-ins (linux/opencode-db.js)
n=$((n + 1))
bash ./opencode-db.sh || failed=$((failed + 1))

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
# Hermes Agent (AG-3, untested on the phone): a stand-in for Hermes answers on stdout, says its session id on stderr as
# Hermes does, and logs the arguments it got; a stand-in for its Python takes the settings write (hermes_phone). The
# chat hears its answer, then the result; the id is kept and the next message resumes it; a normal chat gets only the
# phone, web, todo and memory toolsets; a failure says why without the id line; a rule's run is refused.
mkdir -p "$H/.local/share/hermes/hermes-agent/bin"
printf '#!%s\nexit 0\n' "$H/bin/bash" > "$H/.local/share/hermes/hermes-agent/bin/python"
chmod +x "$H/.local/share/hermes/hermes-agent/bin/python"
cat > "$H/.local/bin/hermes" <<EOF
#!$H/bin/bash
printf '%s\n' "\$@" > "$H/hermes-args"
if [ -n "\${HERMES_FAIL:-}" ]; then echo "Error: no provider is set up" >&2; echo >&2; echo "session_id: 20261220_x1" >&2; exit 1; fi
echo; echo "Hello from Hermes."; echo; echo "Second line."; echo
echo >&2; echo "session_id: 20261220_x1" >&2
EOF
chmod +x "$H/.local/bin/hermes"
hermes_run() { # hermes_run <case> <dev> <expected event types> <check on its arguments (grep -E), or ->
  local ev="$H/events-$1" got argsok=1
  : > "$ev"; rm -f "$H/hermes-args"
  HOME=$H MAYA_TEST_EVENTS=$ev bash ../maya-run test ask runhermes hermes "$2" hi >/dev/null 2>&1
  got=$(jq -r '.type' "$ev" 2>/dev/null | paste -sd, -)
  [ "$4" = - ] || grep -qE -- "$4" "$H/hermes-args" 2>/dev/null || argsok=0
  n=$((n + 1))
  if [ "$got" = "$3" ] && [ "$argsok" = 1 ]; then echo "ok   run $1"
  else echo "FAIL run $1: got '$got' (args: $(paste -sd' ' "$H/hermes-args" 2>/dev/null)), expected '$3'"; failed=$((failed + 1)); fi
}
rm -rf "$H/.maya/sessions/runhermes"
hermes_run hermes-first 0 'assistant,result,maya_done' '^mcp-phone,web,todo,memory$'
oc_check hermes-answer "$(jq -r 'select(.type == "assistant") | .message.content[0].text' "$H/events-hermes-first")" \
  $'Hello from Hermes.\n\nSecond line.'
oc_check hermes-session-kept "$(cat "$H/.maya/sessions/runhermes/hermes-session" 2>/dev/null)" 20261220_x1
hermes_run hermes-resumed 0 'assistant,result,maya_done' '^20261220_x1$'
oc_check hermes-resume-flag "$(grep -c -x -- --resume "$H/hermes-args")" 1
hermes_run hermes-dev 1 'assistant,result,maya_done' '^--yolo$'
HERMES_FAIL=1 hermes_run hermes-failed 0 'maya_error,maya_done' -
oc_check hermes-failed-says-why "$(jq -r 'select(.type == "maya_error") | .text' "$H/events-hermes-failed")" \
  'Hermes Agent failed: Error: no provider is set up'
hermes_run hermes-rule rule 'maya_error,maya_done' -
oc_check hermes-rule-not-started "$([ -e "$H/hermes-args" ] && echo started || echo refused)" refused
rm -rf "$H/.local/bin/hermes" "$H/.local/share/hermes" "$H/hermes-args" "$H/.maya/sessions/runhermes"

n=$((n + 1))
if command -v javac >/dev/null && command -v java >/dev/null; then bash ../../tools/limits-test.sh || failed=$((failed + 1))
else echo "skip limits-test (no JDK)"; fi
echo "$n fixtures and runs, $failed failed"
[ "$n" -gt 0 ] && [ "$failed" -eq 0 ]
