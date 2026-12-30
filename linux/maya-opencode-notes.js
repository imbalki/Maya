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

// Watched look-ups (MAYA_PAGE_READS): search snippets are not a shop page; the first priced shop page is said now.
const SEARCH_TEXT = "Search text is only to find the shop page. Webfetch the shop's own page before giving a price. If webfetch fails, open it on the phone.";
const FIRST_LINE = "Say this shop's result in one line before your next step. Then a second shop, or say which could not be read and why. Exchange: say only 'exchange available, up to X'. Do not work out a price with it.";
const OPEN_ONCE = "Open this shop's search page once with phone_open_url and read the price there. If that fails too, say in one line which shop could not be read.";
const PRICE = /(?:₹|\brs\.?|\binr\b|[$€£])\s?\d[\d,]*(?:\.\d+)?|\b\d{1,3}(?:,\d{3})+\b|\b\d{1,2}(?:,\d{2}){2,}\b/iu;
const SEARCH_HOST = /^(?:www\.|m\.)?(?:google\.[a-z.]+|bing\.com|duckduckgo\.com|search\.yahoo\.com|yahoo\.com|yandex\.[a-z.]+|search\.brave\.com|brave\.com|ecosia\.org|startpage\.com|baidu\.com|qwant\.com)$/i;
let saidFirst = false;
let shopPages = 0;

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

function shopFetchFailed(event) {
  const tool = event.tool;
  if (tool !== "webfetch" && tool !== "web_fetch") return false;
  if (SEARCH_HOST.test(hostOf(event.input && (event.input.url || event.input.uri)))) return false;
  if (event.status === "error") return true;
  const t = (resultText(event.result) + " " + (event.error || "")).toLowerCase();
  if (!t.trim()) return true;
  return /\b503\b/.test(t) || t.includes("blocked") || t.includes("non 2xx");
}

function hintAfter(event) {
  if (!event || !shoppingLookUp()) return;
  const tool = event.tool;
  if ((tool === "websearch" || tool === "web_search") && event.status === "completed" && event.result) {
    append(event.result, SEARCH_TEXT);
    return;
  }
  if (tool !== "webfetch" && tool !== "web_fetch") return;
  if (SEARCH_HOST.test(hostOf(event.input && (event.input.url || event.input.uri)))) return;
  if (shopFetchFailed(event)) {
    if (!event.result) event.result = { content: event.error || "" };
    append(event.result, OPEN_ONCE);
    return;
  }
  if (event.status !== "completed" || !event.result) return;
  if (PRICE.test(resultText(event.result))) {
    shopPages++;
    if (!saidFirst) {
      saidFirst = true;
      append(event.result, FIRST_LINE);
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
// next one is refused, so the agent opens a site on the phone. "Keep looking" from the user lifts it (asked of Maya).
const NO_MORE_READS = "No more page reads for this look-up. If you have what was asked, answer now. If not, open "
  + "the best site for it on the phone with open_url (with the date and places in the address when you know how), "
  + "and use its filter.";
let pageReads = 0;

function overPageReads(event) {
  if (!event || event.tool !== "webfetch") return false;
  const limit = parseInt((typeof process !== "undefined" && process.env && process.env.MAYA_PAGE_READS) || "", 10);
  return limit > 0 && ++pageReads > limit;
}

async function refuseUnlessLifted() {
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
  throw new Error(shoppingLookUp() && shopPages < 2
    ? "No more page reads for this look-up. " + OPEN_ONCE
    : NO_MORE_READS);
}

export default {
  id: "maya.notes",
  async setup(ctx) {
    const cache = new Map();
    try {
      await ctx.tool.hook("execute.before", (event) => {
        try {
          limitPageRead(event);
        } catch (e) {
          // the read goes on with its own limit
        }
        if (overPageReads(event)) return refuseUnlessLifted();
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
    });
  },
};
