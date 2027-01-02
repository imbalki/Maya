// Tests Maya's OpenCode 2 notes plugin (linux/maya-opencode-notes.js) without OpenCode: it is loaded as a module,
// registered on a fake context, and driven with a fake /notes endpoint. Notes must be taken then acknowledged before
// they are added, never added twice, and skipped for sub-agents and failed steps.
import { readFileSync } from "node:fs";

const src = readFileSync(new URL("../maya-opencode-notes.js", import.meta.url), "utf8");
const plugin = (await import("data:text/javascript;base64," + Buffer.from(src).toString("base64"))).default;
if (!plugin || plugin.id !== "maya.notes" || typeof plugin.setup !== "function") {
  console.error("FAIL opencode-notes: default export is not the Maya notes plugin");
  process.exit(1);
}
let failed = 0, n = 0;
function check(name, ok) {
  n++;
  if (ok) console.log("ok   opencode-notes " + name);
  else { console.log("FAIL opencode-notes " + name); failed++; }
}
let hook, beforeHook, sessionCalls = 0, failSession = null;
const ctx = {
  tool: {
    async hook(name, fn) {
      if (name === "execute.before") beforeHook = fn;
      else {
        check("registers execute.after", name === "execute.after");
        hook = fn;
      }
    },
  },
  session: {
    async get({ sessionID }) {
      sessionCalls++;
      if (sessionID === failSession) throw new Error("session lookup failed");
      return { id: sessionID, parentID: sessionID === "child" ? "main" : undefined };
    },
  },
};
await plugin.setup(ctx);
check("hook registered", typeof hook === "function");
check("page read hook registered", typeof beforeHook === "function");
let read = { tool: "webfetch", input: { url: "http://example.invalid/" } };
await beforeHook(read);
check("page read limited to 8 s", read.input.timeout === 8 && read.input.url === "http://example.invalid/");
read = { tool: "webfetch", input: { url: "x", timeout: 120 } };
await beforeHook(read);
check("longer page read cut to 8 s", read.input.timeout === 8);
read = { tool: "webfetch", input: { url: "x", timeout: 3 } };
await beforeHook(read);
check("shorter page read kept", read.input.timeout === 3);
read = { tool: "shell", input: { command: "ls" } };
await beforeHook(read);
check("other tools untouched", read.input.timeout === undefined);

// Page reads of a watched look-up: the 4th and later are refused, unless Maya says "keep looking" lifted it.
const REFUSED = "No more page reads for this look-up. If you have what was asked, answer now. If not, open the best "
  + "site for it on the phone with open_url (with the date and places in the address when you know how), and use its filter.";
const freshRun = async (tag) => {
  const p = (await import("data:text/javascript;base64," + Buffer.from(src + "\n//" + tag).toString("base64"))).default;
  let fn;
  await p.setup({ tool: { async hook(name, f) { if (name === "execute.before") fn = f; } }, session: ctx.session });
  return async (tool, sessionID = "main", input = { url: "x" }) => {
    try { await fn({ tool, sessionID, input }); return ""; } catch (e) { return e.message; }
  };
};
{
  const realFetch = globalThis.fetch;
  const env = ["MAYA_PAGE_READS", "MAYA_NOTES_URL", "MAYA_NOTES_TOKEN"].map((k) => [k, process.env[k]]);
  delete process.env.MAYA_PAGE_READS;
  process.env.MAYA_NOTES_URL = "http://127.0.0.1:1/notes";
  process.env.MAYA_NOTES_TOKEN = "run-token";
  let asked = [], answer = "";
  globalThis.fetch = async (url) => { asked.push(String(url)); return new Response(answer, { status: 200 }); };
  let run = await freshRun("free");
  let refused = 0;
  for (let i = 0; i < 8; i++) if (await run("webfetch")) refused++;
  check("no limit without the variable", refused === 0 && asked.length === 0);

  process.env.MAYA_PAGE_READS = "3";
  run = await freshRun("limited");
  const first = [await run("webfetch"), await run("webfetch", "child"), await run("websearch"), await run("webfetch")];
  check("three page reads go through", first.join("") === "" && asked.length === 0);
  check("the 4th is refused in these words", (await run("webfetch")) === REFUSED);
  check("a sub-agent's counts too", (await run("webfetch", "child")) === REFUSED);
  check("web search and phone tools are not limited", (await run("websearch")) === "" && (await run("phone_open_url")) === "");
  check("Maya was asked about the lift only", asked.length === 2 && asked.every((u) => u.endsWith("/notes?reads")));
  answer = "lifted";
  check("keep looking lifts it", (await run("webfetch")) === "");
  globalThis.fetch = async () => { throw new Error("network"); };
  check("no answer from Maya keeps the limit", (await run("webfetch")) === REFUSED);

  process.env.MAYA_SHOPPING = "1";
  run = await freshRun("shop-cap");
  check("shopping webfetch on a shop URL tells to use phone_read_shop_page",
    (await run("webfetch")) === "Use phone_read_shop_page for shop pages.");
  for (let i = 0; i < 3; i++) await run("phone_read_shop_page");
  const oneShop = await run("phone_read_shop_page");
  check("cap counts phone_read_shop_page and stops cleanly with fewer than two shops",
    oneShop.startsWith("No more page reads for this look-up. ")
      && oneShop.includes("say which shop could not be read."));
  const product = { url: "https://shop.example/item", fields: "delivery" };
  check("a product tool call can still consult the chat cache after the cap",
    (await run("phone_read_shop_page", "main", product)) === "" && product.cache_only === true);
  delete process.env.MAYA_SHOPPING;

  globalThis.fetch = realFetch;
  for (const [k, v] of env) if (v === undefined) delete process.env[k]; else process.env[k] = v;
}

{
  const SEARCH_TEXT = "Search text is only to find the shop page. Use phone_read_shop_page on the "
    + "shop's own page (sorted search pages first) before giving a price. Any price only seen in search "
    + "results must be called 'seen in search results, not checked', never 'cheapest'.";
  const FIRST_LINE = "Read the page and take the current price of the exact asked version — not a "
    + "struck-out (was) price, add-on, or similar product; if the page shows another version, say so. "
    + "Say this shop's result in one line before your next step. Then a second shop, "
    + "or say which could not be read and why. Exchange: say only 'exchange available, up to X'; "
    + "never subtract an 'up to' amount. After a price look-up call show_prices once and write only "
    + "one or two short sentences, without repeating the list. Lead with the best bank offer, exchange up to, "
    + "delivery and any notable returns or warranty that the product pages showed.";
  const env = ["MAYA_PAGE_READS", "MAYA_SHOPPING", "MAYA_NOTES_URL", "MAYA_NOTES_TOKEN"].map((k) => [k, process.env[k]]);
  delete process.env.MAYA_NOTES_URL;
  delete process.env.MAYA_NOTES_TOKEN;
  const loadAfter = async (tag) => {
    const p = (await import("data:text/javascript;base64," + Buffer.from(src + "\n//" + tag).toString("base64"))).default;
    let fn;
    await p.setup({ tool: { async hook(name, f) { if (name === "execute.after") fn = f; } }, session: ctx.session });
    return fn;
  };
  delete process.env.MAYA_PAGE_READS;
  delete process.env.MAYA_SHOPPING;
  let afterFn = await loadAfter("hint-free");
  let ev = { tool: "websearch", sessionID: "main", status: "completed", result: { content: "₹1,15,990 ShopOne" } };
  await afterFn(ev);
  check("no search hint without the variable", ev.result.content === "₹1,15,990 ShopOne");

  process.env.MAYA_PAGE_READS = "5";
  afterFn = await loadAfter("hint-reads");
  ev = { tool: "websearch", sessionID: "main", status: "completed", result: { content: "₹1,15,990 ShopOne" } };
  await afterFn(ev);
  check("a non-shopping look-up does not get the shop-page hint", ev.result.content === "₹1,15,990 ShopOne");

  process.env.MAYA_SHOPPING = "1";
  afterFn = await loadAfter("hint-on");
  ev = { tool: "websearch", sessionID: "main", status: "completed", result: { content: "₹1,15,990 ShopOne" } };
  await afterFn(ev);
  check("websearch tells to use phone_read_shop_page", ev.result.content.includes("₹1,15,990 ShopOne")
    && ev.result.content.endsWith(SEARCH_TEXT));

  ev = { tool: "phone_read_shop_page", sessionID: "main", status: "completed",
    input: { url: "https://www.google.com/search?q=phone" }, result: { content: "₹1,15,990 from search" } };
  await afterFn(ev);
  check("a search-engine page is not a shop", ev.result.content === "₹1,15,990 from search");

  ev = { tool: "phone_read_shop_page", sessionID: "main", status: "completed",
    input: { url: "https://shop1.example/item" }, result: { content: "no price here" } };
  await afterFn(ev);
  check("a shop page without a price is silent", ev.result.content === "no price here");

  ev = { tool: "phone_read_shop_page", sessionID: "main", status: "completed",
    input: { url: "https://shop1.example/item" }, result: { content: "Could not be read (shop1.example): HTTP 503." } };
  await afterFn(ev);
  check("a could-not-be-read shop page does not trigger first-shop line",
    ev.result.content === "Could not be read (shop1.example): HTTP 503.");

  ev = { tool: "phone_read_shop_page", sessionID: "main", status: "completed",
    input: { url: "https://shop1.example/item" }, result: { content: "Nova X10 ₹1,41,999" } };
  await afterFn(ev);
  check("first priced shop page says to tell it now", ev.result.content.endsWith(FIRST_LINE));

  ev = { tool: "phone_read_shop_page", sessionID: "main", status: "completed",
    input: { url: "https://shop2.example/item" }, result: { content: "₹1,39,999" } };
  await afterFn(ev);
  check("later shop pages do not repeat it", ev.result.content === "₹1,39,999");

  ev = { tool: "phone_read_shop_page", sessionID: "main", status: "error",
    input: { url: "https://shop2.example/item" }, result: { content: "₹1,41,999" } };
  await afterFn(ev);
  check("a failed page read is not a shop result", !ev.result.content.endsWith(FIRST_LINE));

  for (const [k, v] of env) if (v === undefined) delete process.env[k]; else process.env[k] = v;
}

{
  const env = ["MAYA_PAGE_READS", "MAYA_SHOPPING", "MAYA_NOTES_URL", "MAYA_NOTES_TOKEN"].map((k) => [k, process.env[k]]);
  process.env.MAYA_NOTES_URL = "http://127.0.0.1:1/notes";
  process.env.MAYA_NOTES_TOKEN = "run-token";
  delete process.env.MAYA_SHOPPING;
  process.env.MAYA_PAGE_READS = "5";
  globalThis.fetch = async () => { throw new Error("network"); };
  let run = await freshRun("limit6");
  const queries = ["museum entry fee", "city art gallery cost", "parking hours downtown",
    "bus route map", "weather tomorrow rain", "train timetable station"];
  let ok = true;
  for (const q of queries) if ((await run("websearch", "main", { query: q })) !== "") ok = false;
  check("six different look-ups go through", ok);
  const seventh = await run("websearch", "main", { query: "airport shuttle fare" });
  check("the 7th web question look-up stops with uncertainty",
    seventh.includes("6 look-ups") && seventh.includes("not certain"));

  run = await freshRun("repeatsearch");
  check("first search ok", (await run("websearch", "main", { query: "museum ticket price" })) === "");
  const repeat = await run("websearch", "main", { query: "museum ticket price delhi" });
  check("a search changing a word or two is refused", repeat.includes("only changes a word or two"));
  check("a different search still goes", (await run("websearch", "main", { query: "airport shuttle fare" })) === "");

  process.env.MAYA_PAGE_READS = "20";
  process.env.MAYA_SHOPPING = "1";
  run = await freshRun("shopsteps");
  for (let i = 0; i < 15; i++) {
    await run("phone_read_shop_page", "main", { url: "https://www.shopone.example/p/" + i });
  }
  const shopStop = await run("phone_read_shop_page", "main", { url: "https://www.shopone.example/p/16" });
  check("a shop stops after 15 steps with one line", shopStop.includes("15 steps") && shopStop.includes("next shop"));
  check("URL-less calls in other apps are not blocked", (await run("phone_tap", "main", {})) === ""
    && (await run("phone_type", "main", {})) === "" && (await run("phone_read_screen", "main", {})) === "");
  check("phone_ask is never blocked", (await run("phone_ask", "main", {})) === "");
  check("another shop URL still goes",
    (await run("phone_read_shop_page", "main", { url: "https://www.shoptwo.example/p/1" })) === "");

  process.env.MAYA_PAGE_READS = "5";
  process.env.MAYA_SHOPPING = "1";
  let before, after;
  const p = (await import("data:text/javascript;base64," + Buffer.from(src + "\n//shopwall").toString("base64"))).default;
  await p.setup({ tool: { async hook(name, f) { if (name === "execute.before") before = f; else after = f; } }, session: ctx.session });
  const ev = { tool: "phone_read_shop_page", sessionID: "main", status: "completed",
    input: { url: "https://www.shopone.example/p/1" },
    result: { content: "Could not be read (shopone.example): sign-in required." } };
  await after(ev);
  check("a sign-in wall adds the one-line next-shop hint",
    ev.result.content.includes("Stop trying") && ev.result.content.includes("next shop"));
  let blocked = "";
  try {
    await before({ tool: "phone_read_shop_page", sessionID: "main", input: { url: "https://www.shopone.example/p/2" } });
  } catch (e) {
    blocked = e.message;
  }
  check("later steps on that shop are refused", blocked.includes("next shop"));
  for (const [k, v] of env) if (v === undefined) delete process.env[k]; else process.env[k] = v;
}

const origFetch = globalThis.fetch;
const origUrl = process.env.MAYA_NOTES_URL, origToken = process.env.MAYA_NOTES_TOKEN;
process.env.MAYA_NOTES_URL = "http://127.0.0.1:1/notes";
process.env.MAYA_NOTES_TOKEN = "run-token";

function respond(status, text) { return status === 204 ? new Response(null, { status }) : new Response(text, { status }); }
function setFetch(fn) { globalThis.fetch = fn; }

try {
  // 1. taken, acknowledged, then added to result.content, with the same address and token
  let calls = [];
  setFetch(async (url, opts = {}) => {
    calls.push({ url: String(url), method: opts.method || "GET", auth: opts.headers && opts.headers.Authorization });
    if ((opts.method || "GET") === "GET") return respond(200, "abc123\nUse this note");
    if (String(url) === "http://127.0.0.1:1/notes?ack=abc123") return respond(204, "");
    return respond(409, "");
  });
  let event = { tool: "read", sessionID: "main", status: "completed", result: { content: "file text" } };
  await hook(event);
  check("note appended once", event.result.content === "file text\n\nUse this note");
  check("GET then ack with token",
    calls.length === 2 && calls[0].method === "GET" && calls[1].method === "POST"
      && calls[0].auth === "Bearer run-token" && calls[1].auth === "Bearer run-token"
      && calls[1].url.endsWith("?ack=abc123"));

  // 2. array content gets a text part
  calls = [];
  event = { tool: "read", sessionID: "main", status: "completed", result: { content: [{ type: "text", text: "old" }] } };
  await hook(event);
  check("array content gets a text part",
    event.result.content.length === 2 && event.result.content[1].type === "text"
      && event.result.content[1].text === "Use this note");

  // 3. refused acknowledgement: nothing added, so Maya gives the notes back (no loss, no double hand)
  calls = [];
  setFetch(async (url, opts = {}) => {
    calls.push(String(url));
    if ((opts.method || "GET") === "GET") return respond(200, "def456\nToo late");
    return respond(409, "");
  });
  event = { tool: "read", sessionID: "main", status: "completed", result: { content: "keep" } };
  await hook(event);
  check("refused ack adds nothing", event.result.content === "keep" && calls.length === 2);

  // 4. no answer to ack: asked once more with the same id, then added once it answers 204
  calls = [];
  let posts = 0;
  setFetch(async (url, opts = {}) => {
    calls.push(String(url));
    if ((opts.method || "GET") === "GET") return respond(200, "ghi789\nSecond try");
    if (++posts === 1) throw new Error("network");
    return respond(204, "");
  });
  event = { tool: "read", sessionID: "main", status: "completed", result: { content: "" } };
  await hook(event);
  check("ack retried with same id", posts === 2 && event.result.content === "Second try"
    && calls.filter((u) => u.includes("ack=ghi789")).length === 2);

  // 5. sub-agent step: no request at all
  calls = [];
  setFetch(async (url) => { calls.push(String(url)); return respond(200, "x\nno"); });
  event = { tool: "read", sessionID: "child", status: "completed", result: { content: "child" } };
  await hook(event);
  check("sub-agent skipped", calls.length === 0 && event.result.content === "child");

  // 6. failed step: no request, notes wait for the next step or the run's end
  calls = [];
  event = { tool: "shell", sessionID: "main", status: "error", error: { message: "failed" } };
  await hook(event);
  check("failed step skipped", calls.length === 0);

  // 6b. failed session lookup: take nothing this time and don't remember it; next step asks again
  calls = [];
  let before = sessionCalls;
  failSession = "flaky";
  setFetch(async (url, opts = {}) => {
    calls.push({ url: String(url), method: opts.method || "GET" });
    if ((opts.method || "GET") === "GET") return respond(200, "jkl012\nAfter retry");
    return respond(204, "");
  });
  event = { tool: "read", sessionID: "flaky", status: "completed", result: { content: "first" } };
  await hook(event);
  check("failed lookup takes nothing", calls.length === 0 && event.result.content === "first"
    && sessionCalls === before + 1);
  failSession = null;
  event = { tool: "read", sessionID: "flaky", status: "completed", result: { content: "second" } };
  await hook(event);
  check("next step asks again and gets the note", calls.length === 2 && event.result.content === "second\n\nAfter retry"
    && sessionCalls === before + 2);

  // 7. no env: no request, no error
  calls = [];
  delete process.env.MAYA_NOTES_URL;
  event = { tool: "read", sessionID: "main", status: "completed", result: { content: "plain" } };
  await hook(event);
  check("missing env is harmless", calls.length === 0 && event.result.content === "plain");

  // 8. Account guard in execute.before: refuse throwaway mail & CLI signup/login unless one-shot /notes?account ok;
  // normal use (git, package installs, maya-share, docs about accounts) must pass without calling Maya.
  {
    let accountOk = false;
    let accountCalls = 0;
    let lastAccountBody = "";
    process.env.MAYA_NOTES_URL = "http://127.0.0.1:1/notes";
    process.env.MAYA_NOTES_TOKEN = "run-token";
    setFetch(async (url, opts = {}) => {
      if (String(url).endsWith("?account") && opts.method === "POST") {
        accountCalls++;
        lastAccountBody = String(opts.body || "");
        if (accountOk && lastAccountBody.trim().length > 0) {
          accountOk = false; // one-shot
          return respond(200, "ok");
        }
        return respond(200, "");
      }
      return respond(404, "");
    });
    const runBefore = async (tool, input) => {
      try { await beforeHook({ tool, sessionID: "main", input }); return ""; } catch (e) { return e.message; }
    };
    const refusedCmds = [
      "curl -s https://api.mail.tm/accounts -d '{\"address\":\"a@mail.tm\",\"password\":\"x\"}'",
      "curl -s https://www.1secmail.com/api/v1/?action=genRandomMailbox",
      "surge login",
      "npx surge login",
      "netlify login",
      "vercel login",
      "firebase login",
      "gh auth login",
      "npm adduser",
      "printf 'a@example.com\\nsecret123\\n' | surge ./dist",
      "SURGE_LOGIN=a@example.com surge ./dist",
      "curl -X POST https://host.example/api/signup -d '{\"email\":\"a@example.com\",\"password\":\"pw\"}'",
    ];
    for (const cmd of refusedCmds) {
      const msg = await runBefore("bash", { command: cmd });
      check("account guard refuses shell: " + cmd.slice(0, 36),
        msg.includes("BLOCKED") && msg.includes("confirm") && msg.includes("without an account"));
    }
    const wfBlocked = await runBefore("webfetch", { url: "https://api.mail.tm/domains" });
    check("account guard refuses throwaway webfetch", wfBlocked.includes("BLOCKED") && wfBlocked.includes("confirm"));

    // After explicit confirm (one-shot /notes?account returns ok once), the command goes through once, then blocks again.
    accountOk = true;
    check("explicit confirm lets command through once", (await runBefore("bash", { command: "surge login" })) === "");
    check("account check sends command in POST body", lastAccountBody === "surge login");
    check("second command without fresh confirm is refused", (await runBefore("bash", { command: "surge login" })).includes("BLOCKED"));

    // Normal use must not be stopped and makes zero /notes?account calls.
    const callsBefore = accountCalls;
    const allowedCmds = [
      "git status",
      "git commit -m 'fix account docs'",
      "git config user.email dev@example.com",
      "npm install lodash",
      "apk add jq",
      "pip install requests",
      "maya-share ./index.html",
      "curl -X POST https://ship.page/deploy -H 'Content-Type: application/zip' --data-binary @site.zip",
    ];
    for (const cmd of allowedCmds) {
      check("normal shell allowed: " + cmd.slice(0, 36), (await runBefore("bash", { command: cmd })) === "");
    }
    const allowedUrls = [
      "https://en.wikipedia.org/wiki/User_account",
      "https://docs.github.com/en/account-and-profile",
      "https://ship.page/docs/body-formats",
    ];
    for (const url of allowedUrls) {
      check("normal webfetch allowed: " + url.slice(0, 36), (await runBefore("webfetch", { url })) === "");
    }
    check("normal use made no /notes?account calls", accountCalls === callsBefore);
  }

  // 8. Storage ask hint before first shop websearch: returned once, never twice, never on ordinary web searches.
  {
    const prevReads = process.env.MAYA_PAGE_READS, prevShop = process.env.MAYA_SHOPPING;
    const mod = await import("../maya-opencode-notes.js?storage=" + Date.now());
    let bfn;
    await mod.default.setup({
      tool: { hook(name, fn) { if (name === "execute.before") bfn = fn; } },
      session: { async get() { return { parentID: "" }; } },
    });
    let storageCalls = 0;
    setFetch(async (url) => {
      if (String(url).includes("storage")) {
        storageCalls++;
        return respond(200, "Ask storage once with buttons before searching.");
      }
      return respond(200, "");
    });
    // Ordinary web search (no MAYA_SHOPPING): zero /notes?storage calls and no error.
    delete process.env.MAYA_PAGE_READS;
    delete process.env.MAYA_SHOPPING;
    let err = "";
    try { await bfn({ tool: "websearch", input: { query: "weather today" } }); } catch (e) { err = e.message; }
    check("ordinary web search makes no /notes?storage call", err === "" && storageCalls === 0);

    // Shopping look-up: first websearch gets the storage hint once; second websearch goes through with no second call.
    process.env.MAYA_PAGE_READS = "5";
    process.env.MAYA_SHOPPING = "1";
    err = "";
    try { await bfn({ tool: "websearch", input: { query: "Nova X10 phone price" } }); } catch (e) { err = e.message; }
    check("first shop websearch receives storage hint once", err.includes("Ask storage once") && storageCalls === 1);
    err = "";
    try { await bfn({ tool: "websearch", input: { query: "Nova X10 256GB price" } }); } catch (e) { err = e.message; }
    check("second shop websearch proceeds without repeating storage check", err === "" && storageCalls === 1);

    if (prevReads === undefined) delete process.env.MAYA_PAGE_READS; else process.env.MAYA_PAGE_READS = prevReads;
    if (prevShop === undefined) delete process.env.MAYA_SHOPPING; else process.env.MAYA_SHOPPING = prevShop;
  }
} finally {
  globalThis.fetch = origFetch;
  if (origUrl === undefined) delete process.env.MAYA_NOTES_URL; else process.env.MAYA_NOTES_URL = origUrl;
  if (origToken === undefined) delete process.env.MAYA_NOTES_TOKEN; else process.env.MAYA_NOTES_TOKEN = origToken;
}
console.log(n + " opencode-notes checks, " + failed + " failed");
process.exit(failed === 0 ? 0 : 1);
