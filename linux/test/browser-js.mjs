// Runs Maya's real browser.js helper against a tiny fake DOM: a filled password beside a search-named input
// with no <form> must still be reported as a filled password, so Enter in the search box cannot submit it.
import { readFileSync } from "node:fs";
import vm from "node:vm";

const src = readFileSync(new URL("../../app/src/main/assets/browser.js", import.meta.url), "utf8");
let failed = 0, n = 0;
function check(name, ok) {
  n++;
  if (ok) console.log("ok   browser-js " + name);
  else { console.log("FAIL browser-js " + name); failed++; }
}

class FakeEl {
  constructor(tag, props = {}) {
    this.tagName = tag.toUpperCase();
    this.type = props.type || (this.tagName === "INPUT" ? "text" : undefined);
    this.name = props.name || "";
    this.id = props.id || "";
    this.value = props.value || "";
    this.attrs = { ...(props.attrs || {}) };
    this.labels = [];
    this.style = props.style || {};
    this.isContentEditable = false;
    this.shadowRoot = null;
    this.tabIndex = -1;
    this.rect = props.rect || { left: 0, top: 0, right: 120, bottom: 24, width: 120, height: 24 };
  }
  getAttribute(k) {
    if (k === "type") return this.type;
    if (k === "name") return this.name;
    if (k === "id") return this.id;
    return this.attrs[k] === undefined ? null : this.attrs[k];
  }
  setAttribute(k, v) { this.attrs[k] = String(v); }
  hasAttribute(k) { return k === "type" ? !!this.type : this.attrs[k] !== undefined; }
  removeAttribute(k) { delete this.attrs[k]; }
  matches() { return false; }
  closest() { return null; }
  querySelector() { return null; }
  querySelectorAll() { return []; }
  getBoundingClientRect() { return this.rect; }
  getClientRects() { return [this.rect]; }
  scrollIntoView() {}
  focus() {}
  select() {}
  dispatchEvent() {}
}

function load(elements, makeVisible) {
  const body = new FakeEl("body");
  body.innerText = "Shop\nSign in";
  const byRef = (sel) => {
    const m = /^\[data-maya-ref="(\d+)"\]$/.exec(sel);
    if (!m) return null;
    return elements.find((e) => e.getAttribute("data-maya-ref") === m[1]) || null;
  };
  const match = (sel) => {
    if (sel === "[data-maya-ref]") return elements.filter((e) => e.hasAttribute("data-maya-ref"));
    if (sel === "input,select,textarea") return elements.filter((e) => ["INPUT", "TEXTAREA", "SELECT"].includes(e.tagName));
    if (sel === "input[type=password]") return elements.filter((e) => e.tagName === "INPUT" && (e.type || "").toLowerCase() === "password");
    if (sel === "*") return elements.concat([body]);
    if (sel === "iframe" || sel === "[data-maya-user-typed]") return [];
    if (sel.startsWith("[data-maya-ref=")) { const el = byRef(sel); return el ? [el] : []; }
    if (sel.startsWith("#")) return elements.filter((e) => e.id === sel.slice(1));
    return [];
  };
  const document = {
    title: "Shop",
    activeElement: null,
    body,
    documentElement: body,
    querySelectorAll: match,
    querySelector(sel) { return match(sel)[0] || null; },
    getElementById(id) { return elements.find((e) => e.id === id) || null; },
  };
  const window = { innerWidth: 400, innerHeight: 800, addEventListener() {}, removeEventListener() {} };
  const sandbox = {
    window,
    document,
    location: { href: "https://shop.example/login", host: "shop.example" },
    getComputedStyle: (el) => makeVisible(el),
    getSelection: () => ({ removeAllRanges() {}, addRange() {} }),
    Event: function () {},
    console,
  };
  sandbox.window.window = window;
  vm.runInNewContext(src, sandbox);
  return window.__maya;
}

{
  const search = new FakeEl("input", { type: "text", name: "search_email", attrs: { "data-maya-ref": "1" } });
  const password = new FakeEl("input", { type: "password", name: "password", value: "secret-value" });
  const B = load([search, password], () => ({ display: "inline-block", visibility: "visible", opacity: "1", cursor: "auto" }));
  const r = B.focus(1, false);
  check("search-named field focuses", r && r.ok === true);
  check("filled password beside it with no form is seen", r && r.hasPasswordInForm === true && r.passwordFilled === true);
  check("search field still reports search", r && r.search === true);
}

{
  const search = new FakeEl("input", { type: "text", name: "q", attrs: { "data-maya-ref": "1" } });
  const hiddenPw = new FakeEl("input", { type: "password", name: "password", value: "secret-value" });
  const B = load([search, hiddenPw], (el) => el === hiddenPw
    ? { display: "none", visibility: "visible", opacity: "1", cursor: "auto" }
    : { display: "inline-block", visibility: "visible", opacity: "1", cursor: "auto" });
  const r = B.focus(1, false);
  check("hidden password with no form is still skipped", r && r.ok === true && r.passwordFilled === false);
}

console.log(failed ? "FAIL browser-js: " + failed + " failed" : "ok browser-js: " + n + " checks");
process.exit(failed ? 1 : 0);
