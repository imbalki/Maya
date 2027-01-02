// Maya's OpenCode 2 plugin: after each of the main agent's tool steps, what the user added while it works is handed
// to it through Maya's /notes endpoint (the same address and token as Claude Code's hook, from the run's
// environment, never a file). OpenCode 2 registers hooks in setup (ctx.tool.hook("execute.after", ...)); the event's
// result.content is what the model sees next. Sub-agents skip it (their session has a parent). Notes are taken, then
// acknowledged before they are added: a failed or refused acknowledgement adds nothing, so Maya gives them back and
// no note is lost or handed over twice. If this plugin cannot load, Maya's phone tools and run end still pass notes.
function endpoint() {
  const url = (typeof process !== "undefined" && process.env && process.env.MAYA_NOTES_URL) || "";
  const token = (typeof process !== "undefined" && process.env && process.env.MAYA_NOTES_TOKEN) || "";
  return url && token ? { url, token } : null;
}

function timeout(ms) {
  try {
    return typeof AbortSignal !== "undefined" && AbortSignal.timeout ? AbortSignal.timeout(ms) : undefined;
  } catch (e) {
    return undefined;
  }
}

function append(result, text) {
  if (!result || typeof result !== "object") return;
  if (typeof result.content === "string") result.content = result.content ? result.content + "\n\n" + text : text;
  else if (Array.isArray(result.content)) result.content.push({ type: "text", text });
  else if (typeof result.output === "string") result.output = result.output ? result.output + "\n\n" + text : text;
  else result.content = text;
}

async function takeNotes() {
  const ep = endpoint();
  if (!ep) return "";
  let res;
  try {
    res = await fetch(ep.url, {
      headers: { Authorization: "Bearer " + ep.token },
      signal: timeout(5000),
    });
  } catch (e) {
    return "";
  }
  if (!res || !res.ok) return "";
  let body = "";
  try {
    body = await res.text();
  } catch (e) {
    return "";
  }
  const nl = body.indexOf("\n");
  if (nl <= 0) return "";
  const id = body.slice(0, nl).trim();
  if (!/^[A-Za-z0-9]+$/.test(id)) return "";
  const text = body.slice(nl + 1);
  if (!text.trim()) return "";
  // Taken first, then handed over: only Maya's 204 says these notes are this step's to add. On no answer at all it
  // asks once more with the same id (which changes nothing at Maya when the first one did arrive).
  let acked = false;
  const ack = ep.url + (ep.url.includes("?") ? "&" : "?") + "ack=" + encodeURIComponent(id);
  for (let i = 0; i < 2; i++) {
    let r;
    try {
      r = await fetch(ack, {
        method: "POST",
        body: "",
        headers: { Authorization: "Bearer " + ep.token },
        signal: timeout(4000),
      });
    } catch (e) {
      if (i === 0) continue;
      return "";
    }
    acked = !!r && r.status === 204;
    if (r && typeof r.text === "function") r.text().catch(() => {});
    break;
  }
  return acked ? text : "";
}

// true: a sub-agent; false: lookup worked and it has no parent; null: unknown this time (not cached, so asked again)
async function isSubagent(ctx, sessionID, cache) {
  if (!sessionID) return null;
  if (cache.has(sessionID)) return cache.get(sessionID);
  let child;
  try {
    const got = await ctx.session.get({ sessionID });
    const info = got && typeof got === "object" && got.data ? got.data : got;
    if (!info || typeof info !== "object") return null;
    child = !!info.parentID;
  } catch (e) {
    return null;
  }
  cache.set(sessionID, child);
  return child;
}

async function after(ctx, event, cache) {
  if (!event) return;
  hintAfter(event);
  if (event.status !== "completed" || !event.result) return;
  const sub = await isSubagent(ctx, event.sessionID, cache);
  if (sub !== false) return; // sub-agent, or the lookup failed this time: take nothing
  const text = await takeNotes();
  if (text) append(event.result, text);
}

// Watched look-ups (MAYA_PAGE_READS): search snippets are not a shop page; shopping uses phone_read_shop_page.
const SEARCH_TEXT = "Search text is only to find the shop page. Use phone_read_shop_page on the shop's own page (sorted search pages first) before giving a price. Any price only seen in search results must be called 'seen in search results, not checked', never 'cheapest'.";
const FIRST_LINE = "Read the page and take the current price of the exact asked version — not a struck-out (was) price, add-on, or similar product; if the page shows another version, say so. Say this shop's result in one line before your next step. Then a second shop, or say which could not be read and why. Exchange: say only 'exchange available, up to X'; never subtract an 'up to' amount. After a price look-up call show_prices once and write only one or two short sentences, without repeating the list. Lead with the best bank offer, exchange up to, delivery and any notable returns or warranty that the product pages showed.";
const USE_SHOP_TOOL = "Use phone_read_shop_page for shop pages.";
const PRICE = /(?:₹|\brs\.?|\binr\b|[$€£])\s?\d[\d,]*(?:\.\d+)?|\b\d{1,3}(?:,\d{3})+\b|\b\d{1,2}(?:,\d{2}){2,}\b/iu;
const SEARCH_HOST = /^(?:www\.|m\.)?(?:google\.[a-z.]+|bing\.com|duckduckgo\.com|search\.yahoo\.com|yahoo\.com|yandex\.[a-z.]+|search\.brave\.com|brave\.com|ecosia\.org|startpage\.com|baidu\.com|qwant\.com)$/i;
let saidFirst = false;
let shopPages = 0;
let storageChecked = false;

function isWebSearch(tool) {
  return tool === "websearch" || tool === "web_search";
}

function isWebFetch(tool) {
  return tool === "webfetch" || tool === "web_fetch";
}

function shouldCheckStorage(event) {
  return !storageChecked && !!event && shoppingLookUp() && (isWebSearch(event.tool) || isWebFetch(event.tool));
}

async function checkStorageBeforeSearch() {
  storageChecked = true;
  const ep = endpoint();
  if (!ep) return;
  let hint = "";
  try {
    const res = await fetch(ep.url + (ep.url.includes("?") ? "&" : "?") + "storage", {
      headers: { Authorization: "Bearer " + ep.token },
      signal: timeout(3000),
    });
    if (res && res.ok) hint = (await res.text()).trim();
  } catch (e) {
    return;
  }
  if (hint) throw new Error(hint);
}

function isShopPageTool(tool) {
  return tool === "phone_read_shop_page" || tool === "read_shop_page";
}

function watchedLookUp() {
  const limit = parseInt((typeof process !== "undefined" && process.env && process.env.MAYA_PAGE_READS) || "", 10);
  return limit > 0;
}

function shoppingLookUp() {
  const shop = typeof process !== "undefined" && process.env && process.env.MAYA_SHOPPING;
  return watchedLookUp() && !!shop;
}

function resultText(result) {
  if (!result || typeof result !== "object") return "";
  if (typeof result.content === "string") return result.content;
  if (Array.isArray(result.content)) {
    return result.content.map((p) => (p && typeof p.text === "string" ? p.text : "")).join("\n");
  }
  if (typeof result.output === "string") return result.output;
  return "";
}

function hostOf(url) {
  if (!url || typeof url !== "string") return "";
  let u = url.trim().toLowerCase();
  const scheme = u.indexOf("://");
  if (scheme >= 0) u = u.slice(scheme + 3);
  const cut = u.search(/[/?#]/);
  if (cut >= 0) u = u.slice(0, cut);
  const colon = u.indexOf(":");
  if (colon >= 0) u = u.slice(0, colon);
  return u;
}

function hintAfter(event) {
  if (!event || !shoppingLookUp()) return;
  const tool = event.tool;
  if ((tool === "websearch" || tool === "web_search") && event.status === "completed" && event.result) {
    append(event.result, SEARCH_TEXT);
    return;
  }
  if (!isShopPageTool(tool) && !isWebFetch(tool)) return;
  if (SEARCH_HOST.test(hostOf(event.input && (event.input.url || event.input.uri)))) return;
  if (event.status !== "completed" || !event.result) return;
  const text = resultText(event.result);
  if (!text.trim() || text.trim().startsWith("Could not be read")) return;
  if (PRICE.test(text)) {
    shopPages++;
    if (!saidFirst) {
      saidFirst = true;
      if (!text.includes(FIRST_LINE)) append(event.result, FIRST_LINE);
    }
  }
}

// One page read waits 8 s at most (OpenCode's webfetch waits 30 by default; its timeout argument is in seconds).
const PAGE_SECONDS = 8;

function limitPageRead(event) {
  if (!event || event.tool !== "webfetch" || !event.input || typeof event.input !== "object") return;
  const t = event.input.timeout;
  if (typeof t === "number" && t > 0 && t <= PAGE_SECONDS) return;
  event.input = { ...event.input, timeout: PAGE_SECONDS };
}

// A watched look-up (MAYA_PAGE_READS, set by maya-run) gets that many page reads in a run, its sub-agents' too; the
// next one is refused. "Keep looking" from the user lifts it (asked of Maya).
const NO_MORE_READS = "No more page reads for this look-up. If you have what was asked, answer now. If not, open "
  + "the best site for it on the phone with open_url (with the date and places in the address when you know how), "
  + "and use its filter.";
const NO_MORE_SHOP_READS = "No more page reads for this look-up. Answer now with what you have, and say which shop could not be read.";
let pageReads = 0;

function overPageReads(event) {
  if (!event || (!isWebFetch(event.tool) && !isShopPageTool(event.tool))) return false;
  const limit = parseInt((typeof process !== "undefined" && process.env && process.env.MAYA_PAGE_READS) || "", 10);
  return limit > 0 && ++pageReads > limit;
}

function redirectShopWebfetch(event) {
  if (!event || !shoppingLookUp() || !isWebFetch(event.tool)) return false;
  const url = event.input && (event.input.url || event.input.uri);
  if (SEARCH_HOST.test(hostOf(url))) return false;
  return true;
}

// Fault 5: a web question gets at most 6 look-ups, repeated near-identical searches are refused, and a shop
// stops after 15 steps, a sign-in/location wall, or the same failure twice.
const MAX_LOOKUPS = 6;
const NO_MORE_LOOKUPS = "At most 6 look-ups for a web question. Answer now with what you know and say what is not certain; do not search or open another page.";
const REPEAT_SEARCH = "You already searched for almost the same thing. Don't repeat a search that only changes a word or two; use what you already have or change the question.";
const SHOP_STEP_LIMIT = 15;
let webLookUps = 0;
let searchQueries = [];
const shopSteps = {};
const shopFails = {};
const parkedShops = {};

function searchTokens(s) {
  return String(s || "").toLowerCase().replace(/[^\p{L}\p{N}]+/gu, " ").trim().split(/\s+/).filter(Boolean);
}

function similarSearch(a, b) {
  const x = searchTokens(a), y = searchTokens(b);
  if (!x.length || !y.length) return false;
  if (x.length === y.length && x.every((t, i) => t === y[i])) return true;
  let shared = 0;
  for (const t of x) if (y.includes(t)) shared++;
  if (!shared) return false;
  const prev = Array.from({ length: y.length + 1 }, (_, j) => j);
  for (let i = 1; i <= x.length; i++) {
    let diag = prev[0];
    prev[0] = i;
    for (let j = 1; j <= y.length; j++) {
      const up = prev[j];
      const cost = x[i - 1] === y[j - 1] ? 0 : 1;
      prev[j] = Math.min(prev[j] + 1, prev[j - 1] + 1, diag + cost);
      diag = up;
    }
  }
  const dist = prev[y.length], maxLen = Math.max(x.length, y.length);
  return dist <= 2 && (shared >= 2 || (maxLen <= 2 && shared >= 1));
}

function queryOf(event) {
  if (!event) return "";
  const inp = event.input || {};
  if (isWebSearch(event.tool)) {
    return String(inp.query || inp.q || inp.search || inp.text || inp.prompt || "").trim();
  }
  if (isWebFetch(event.tool)) {
    const url = String(inp.url || inp.uri || "");
    if (!SEARCH_HOST.test(hostOf(url))) return "";
    const m = url.match(/[?&](?:q|query|search_query|p|text)=([^&#]+)/i);
    if (!m) return "";
    try { return decodeURIComponent(m[1].replace(/\+/g, " ")).trim(); } catch (e) { return m[1].trim(); }
  }
  return "";
}

function checkLookUps(event) {
  if (!event || !watchedLookUp()) return;
  if (!isWebSearch(event.tool) && !isWebFetch(event.tool)) return;
  const q = queryOf(event);
  if (q) {
    for (const old of searchQueries) if (similarSearch(old, q)) throw new Error(REPEAT_SEARCH);
    searchQueries.push(q);
  }
  webLookUps++;
  if (webLookUps > MAX_LOOKUPS) throw new Error(NO_MORE_LOOKUPS);
}

function shopHostOf(event) {
  const inp = (event && event.input) || {};
  const url = String(inp.url || inp.uri || "");
  const h = hostOf(url);
  return h && !SEARCH_HOST.test(h) ? h : "";
}

function shopStopLine(host, why) {
  return "Stop trying " + host + ": " + why + ". Tell the user in one line what happened and go to the next shop; do not spend more steps on this shop.";
}

function checkShopSteps(event) {
  if (!event || !shoppingLookUp()) return;
  const tool = String(event.tool || "").toLowerCase();
  if (tool === "phone_ask" || tool === "ask") return; // never block a question to the user
  const host = shopHostOf(event);
  if (!host) return; // only calls targeting a shop URL; URL-less calls in other apps are never blocked here
  if (parkedShops[host]) throw new Error(shopStopLine(host, parkedShops[host]));
  const n = shopSteps[host] || 0;
  if (n >= SHOP_STEP_LIMIT) {
    parkedShops[host] = "it took more than 15 steps";
    throw new Error(shopStopLine(host, parkedShops[host]));
  }
  shopSteps[host] = n + 1;
}

function wallKind(text) {
  const t = String(text || "").toLowerCase();
  if (/\b(?:sign[ -]?in|log[ -]?in|login|robot|captcha|verification)\b/.test(t)) return "sign-in or robot check";
  if (/\b(?:set|select|choose|enter|add|change)\s+(?:your\s+)?(?:delivery\s+)?(?:location|pincode|pin\s*code|postal\s+code)\b/.test(t)
      || /\b(?:delivery\s+location|location\s+wall|choose\s+location)\b/.test(t)) return "location wall";
  return "";
}

function shopStopAfter(event) {
  if (!event || !shoppingLookUp() || event.status === "completed" && !event.result) return;
  if (!isShopPageTool(event.tool) && !isWebFetch(event.tool)) return;
  const text = resultText(event.result || {});
  const failed = event.status === "error" || /^Could not be read/i.test(text.trim());
  if (!failed) return;
  const host = shopHostOf(event);
  if (!host) return;
  const wall = wallKind(text + " " + String((event.error && event.error.message) || ""));
  const why = wall || "it could not be read";
  const sig = wall || why.toLowerCase().replace(/\s+/g, " ");
  const key = host + "|" + sig;
  shopFails[key] = (shopFails[key] || 0) + 1;
  if (wall || shopFails[key] >= 2) {
    parkedShops[host] = why;
    const line = "\n\n" + shopStopLine(host, why);
    if (event.result && typeof event.result === "object") append(event.result, line.slice(2));
    else if (typeof event.result === "string") event.result += line;
  }
}

async function refuseUnlessLifted(event) {
  const ep = endpoint();
  if (ep) {
    try {
      const res = await fetch(ep.url + "?reads", {
        headers: { Authorization: "Bearer " + ep.token },
        signal: timeout(3000),
      });
      if (res.ok && (await res.text()) === "lifted") return;
    } catch (e) {
      // no answer: the limit stands
    }
  }
  if (isShopPageTool(event.tool) && /^https:\/\//i.test(event.input?.url || "")) {
    event.input.cache_only = true; // the app can still answer from a fresh product read, without another visit
    return;
  }
  throw new Error(shoppingLookUp() && shopPages < 2 ? NO_MORE_SHOP_READS : NO_MORE_READS);
}

// Account guard: refuse throwaway-mail services and sign-up/login commands with credentials unless the user
// explicitly tapped yes on a confirm card naming the site and address in this run (one-shot via /notes?account).
const ACCOUNT_REFUSAL = "BLOCKED: Maya does not open accounts, sign up, or use throwaway email services without explicit approval. "
  + "Use a way without an account (such as maya-share for web pages), or call confirm first naming the exact site and email address.";
const THROWAWAY_MAIL = /(?:^|[\s"'/@:=.,(])(?:[a-z0-9-]+\.)*(?:mail\.tm|mail\.gw|1secmail\.(?:com|org|net)|guerrillamail\.(?:com|org|net|biz|de|info)|sharklasers\.com|grr\.la|temp-?mail\.(?:org|com|plus|ninja|io)|tempmailo\.com|tempr\.email|10minutemail\.(?:com|net)|mailinator\.com|yopmail\.com|dispostable\.com|trashmail\.(?:com|net|org|de)|maildrop\.cc|getnada\.com|inboxkitten\.com|mohmal\.com|throwawaymail\.com|fakeinbox\.com|burnermail\.io|mailnesia\.com|mytemp\.email|emailondeck\.com|dropmail\.me|harakirimail\.com|mailcatch\.com|moakt\.com|emailfake\.com|generator\.email)(?=$|[\s"'/:?#),;])/i;
const CLI_AUTH = /(?:^|[\s;&|(`])(?:npx\s+(?:-y\s+)?|pnpx\s+|bunx\s+)?(?:surge|netlify|vercel|now|firebase|wrangler|fly|flyctl|heroku|railway|render|supabase|gh|glab|npm|pnpm|yarn|docker|twine|cargo|gem|aws|gcloud|az|doctl|neocities|tiiny|expo|eas|ngrok|cloudflared)(?:\s+(?:auth|account|accounts|sso|config|user))*\s+(?:login|log-in|signin|sign-in|signup|sign-up|register|adduser|create-account|sso\s+login)\b/i;
const HOSTING_CLI = /(?:^|[\s;&|(`])(?:npx\s+(?:-y\s+)?|pnpx\s+|bunx\s+)?(?:surge|netlify|vercel|neocities|firebase|heroku|flyctl|wrangler|render|railway)(?:\s|$)/i;
const HOSTING_ENV_CRED = /\b(?:SURGE_LOGIN|SURGE_PASSWORD|NETLIFY_AUTH_TOKEN|VERCEL_TOKEN|NEOCITIES_USER|NEOCITIES_PASS)\s*=/i;
const NET_CLIENT = /(?:^|[\s;&|(`])(?:curl|wget|http|https|python3?|node|ruby|php)\b/i;
const AUTH_ENDPOINT = /(?:\/(?:api\/)?(?:v\d+\/)?(?:auth\/)?(?:signup|sign-up|register|registration|create[-_]?account|accounts|users|login|sign-?in)\b|\b(?:signup|sign-up|register|create[-_]?account)\b)/i;
const EMAIL_RE = /\b[a-z0-9._%+-]{1,64}@[a-z0-9.-]{1,120}\.[a-z]{2,15}\b/i;
const PASSWORD_HINT = /(?:password|passwd|passphrase|--pass\b|"pass"|'pass'|\bpass\s*[=:])/i;
const QUERY_CREDS = /[?&](?:email|mail|user|username)=[^&\s]+.*?(?:password|passwd|pass)=[^&\s]+|[?&](?:password|passwd|pass)=[^&\s]+.*?(?:email|mail|user|username)=[^&\s]+/i;

function isShellTool(tool) {
  return tool === "bash" || tool === "shell" || tool === "terminal" || tool === "execute" || tool === "run_command";
}

function shellCommandOf(input) {
  if (!input || typeof input !== "object") return "";
  for (const k of ["command", "cmd", "script", "code"]) {
    if (typeof input[k] === "string" && input[k].trim()) return input[k];
  }
  return "";
}

function shellNeedsAccountApproval(cmd) {
  const s = (cmd || "").trim();
  if (!s) return false;
  if (THROWAWAY_MAIL.test(s)) return true;
  if (CLI_AUTH.test(s)) return true;
  if (HOSTING_ENV_CRED.test(s)) return true;
  if (HOSTING_CLI.test(s) && EMAIL_RE.test(s) && (/[|]|<<<|<<|\bexpect\b/i.test(s) || PASSWORD_HINT.test(s))) {
    return true;
  }
  if (NET_CLIENT.test(s) && AUTH_ENDPOINT.test(s) && (EMAIL_RE.test(s) || PASSWORD_HINT.test(s))) {
    return true;
  }
  return false;
}

function webFetchNeedsAccountApproval(url) {
  const u = (url || "").trim();
  if (!u) return false;
  if (THROWAWAY_MAIL.test(u)) return true;
  return AUTH_ENDPOINT.test(u) && QUERY_CREDS.test(u);
}

function needsAccountApproval(event) {
  if (!event || !event.input || typeof event.input !== "object") return false;
  if (isShellTool(event.tool)) return shellNeedsAccountApproval(shellCommandOf(event.input));
  if (isWebFetch(event.tool)) return webFetchNeedsAccountApproval(event.input.url || event.input.uri);
  return false;
}

function accountTarget(event) {
  if (!event || !event.input || typeof event.input !== "object") return "";
  if (isShellTool(event.tool)) return shellCommandOf(event.input);
  if (isWebFetch(event.tool)) return String(event.input.url || event.input.uri || "");
  return "";
}

async function refuseUnlessAccountApproved(target) {
  const ep = endpoint();
  if (ep) {
    try {
      const res = await fetch(ep.url + (ep.url.includes("?") ? "&" : "?") + "account", {
        method: "POST",
        body: target || "",
        headers: { Authorization: "Bearer " + ep.token },
        signal: timeout(3000),
      });
      if (res.ok && (await res.text()).trim() === "ok") return;
    } catch (e) {
      // no answer: the refusal stands
    }
  }
  throw new Error(ACCOUNT_REFUSAL);
}

export default {
  id: "maya.notes",
  async setup(ctx) {
    const cache = new Map();
    try {
      await ctx.tool.hook("execute.before", async (event) => {
        if (needsAccountApproval(event)) await refuseUnlessAccountApproved(accountTarget(event));
        if (shouldCheckStorage(event)) await checkStorageBeforeSearch();
        if (redirectShopWebfetch(event)) throw new Error(USE_SHOP_TOOL);
        try {
          limitPageRead(event);
        } catch (e) {
          // the read goes on with its own limit
        }
        if (overPageReads(event)) return refuseUnlessLifted(event);
        checkLookUps(event);
        checkShopSteps(event);
      });
    } catch (e) {
      // an OpenCode without this hook: the notes below still work
    }
    await ctx.tool.hook("execute.after", async (event) => {
      try {
        await after(ctx, event, cache);
      } catch (e) {
        // never break a tool step: Maya's phone tools and run end are still there as a fallback
      }
      try {
        shopStopAfter(event);
      } catch (e) {
        // the stop hint must never break a tool result
      }
    });
  },
};
