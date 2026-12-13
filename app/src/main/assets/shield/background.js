/* Gecko Browser Shield - background. Blocks requests with the compiled filter rules the app sends,
   answers cosmetic-filter and GM_xmlhttpRequest requests from content scripts, and records network
   activity for the developer tools. */
"use strict";

let rules = { blockHosts: {}, thirdPartyHosts: {}, allowHosts: [], allowSites: [], patterns: [], genericCosmetic: [], siteCosmetic: {} };
let blockHosts = new Map(), thirdPartyHosts = new Map(), allowHosts = new Set(), allowSites = new Set();
let patterns = [];
let enabled = true;
let disabledSites = new Set();
let netlogTabs = new Set();
const topHost = new Map();
const pending = [];
const netPending = [];

const port = browser.runtime.connectNative("browser");

function setRules(r) {
  rules = r;
  blockHosts = new Map(Object.entries(r.blockHosts || {}));
  thirdPartyHosts = new Map(Object.entries(r.thirdPartyHosts || {}));
  allowHosts = new Set(r.allowHosts || []);
  allowSites = new Set(r.allowSites || []);
  patterns = [];
  for (const p of r.patterns || []) {
    try { patterns.push({ re: new RegExp(p.re, "i"), cat: p.cat, tp: !!p.thirdParty }); } catch (e) { /* skip bad pattern */ }
  }
}

port.onMessage.addListener((msg) => {
  switch (msg.type) {
    case "rules": setRules(JSON.parse(msg.json)); port.postMessage({ type: "rulesLoaded", count: blockHosts.size + patterns.length }); break;
    case "config":
      enabled = !!msg.enabled;
      disabledSites = new Set(msg.disabledSites || []);
      break;
    case "netlog":
      if (msg.on) netlogTabs.add(msg.tabId); else netlogTabs.delete(msg.tabId);
      break;
    case "userscripts": setUserScripts(msg.scripts || [], !!msg.enabled); break;
    case "menuInvoke": browser.tabs.sendMessage(msg.tabId, { type: "menuInvoke", cmdId: msg.cmdId }).catch(() => {}); break;
    case "archiveHtml": {
      const w = archiveWaits.get(msg.reqId);
      if (w) { archiveWaits.delete(msg.reqId); w(msg); }
      break;
    }
    case "stopScripts": unregisterAll(); break;
  }
});

// ============================ userscript engine ============================
// Each enabled script is registered with browser.contentScripts.register(), so Firefox injects it at
// document_start into every matching frame. The registered code only queues the script; content.js
// runs it at its @run-at time, in the page world when possible.
const scripts = new Map();      // id -> bundle from the app
const registered = new Map();   // id -> RegisteredContentScript
let scriptsOn = true;
const reRegisterTimers = new Map();

function unregisterAll() {
  registered.forEach((r) => { try { r.unregister(); } catch (e) {} });
  registered.clear();
}

async function setUserScripts(list, on) {
  scriptsOn = on;
  unregisterAll();
  scripts.clear();
  list.forEach((s) => scripts.set(s.id, s));
  if (!on) return;
  for (const s of list) await registerScript(s);
}

function patternOk(p) { return p === "<all_urls>" || /^(\*|https?|file|ftp):\/\/(\*|\*\.[^/*]+|[^/*]+)?\/.*$/.test(p); }

async function registerScript(s) {
  const old = registered.get(s.id);
  if (old) { try { await old.unregister(); } catch (e) {} registered.delete(s.id); }
  const m = s.meta;
  const matches = (m.matches || []).filter(patternOk);
  const useAll = matches.length === 0 || (m.includes || []).length > 0;
  const excludeMatches = (m.excludeMatches || []).filter(patternOk);
  (s.blocked || []).forEach((d) => { excludeMatches.push("*://" + d + "/*", "*://*." + d + "/*"); });
  const vals = (await browser.storage.local.get("gm:" + s.id))["gm:" + s.id] || {};
  const bundle = {
    id: s.id, meta: m, src: s.code, requires: s.requires || [], resources: s.resources || {}, values: vals,
    includes: m.includes || [], excludes: m.excludes || [], matchedByPattern: false, inPrivate: !!s.inPrivate,
  };
  // When both @match and @include exist, a URL accepted by @match must still run: register twice.
  const code = (matchedByPattern) => "(window.__gbQ=window.__gbQ||[]).push({b:" + JSON.stringify(Object.assign({}, bundle, { matchedByPattern })) +
    ",f:function(GM_info,GM,GM_getValue,GM_setValue,GM_deleteValue,GM_listValues,GM_addStyle,GM_openInTab,GM_notification,GM_setClipboard," +
    "GM_download,GM_getResourceText,GM_getResourceURL,GM_registerMenuCommand,GM_unregisterMenuCommand,GM_xmlhttpRequest,unsafeWindow){\n" +
    (s.requires || []).join("\n;\n") + "\n" + s.code + "\n}});";
  const base = { js: [{ code: code(!useAll) }], runAt: "document_start", allFrames: !m.noFrames };
  if (excludeMatches.length) base.excludeMatches = excludeMatches;
  try {
    const opts = Object.assign({}, base, { matches: useAll ? ["<all_urls>"] : matches });
    registered.set(s.id, await browser.contentScripts.register(opts));
    if (useAll && matches.length) {
      const extra = await browser.contentScripts.register(Object.assign({}, base, { js: [{ code: code(true) }], matches }));
      const first = registered.get(s.id);
      registered.set(s.id, { unregister: () => Promise.all([first.unregister(), extra.unregister()]) });
    }
  } catch (e) {
    port.postMessage({ type: "scriptError", scriptId: s.id, error: String(e) });
  }
}

function valuesChanged(id) {
  // Values are embedded at registration so GM_getValue is synchronous at document-start.
  clearTimeout(reRegisterTimers.get(id));
  reRegisterTimers.set(id, setTimeout(() => { const s = scripts.get(id); if (s && scriptsOn) registerScript(s); }, 400));
}

// Menu commands per tab, merged across frames.
const menus = new Map(); // tabId -> Map(frameId -> items)
function publishMenus(tabId) {
  const all = [];
  (menus.get(tabId) || new Map()).forEach((items) => all.push(...items));
  port.postMessage({ type: "menu", tabId, items: all.map((i) => ({ id: i.id, caption: i.caption, scriptId: i.scriptId, script: (scripts.get(i.scriptId) || { meta: {} }).meta.name || "" })) });
}
browser.webNavigation && browser.webNavigation.onCommitted && browser.webNavigation.onCommitted.addListener((d) => {
  if (d.frameId === 0 && menus.has(d.tabId)) { menus.delete(d.tabId); publishMenus(d.tabId); }
});

// Archive viewer pages ask the app for a saved page by id.
const archiveWaits = new Map();
let archiveSeq = 0;
function archiveGet(id) {
  return new Promise((resolve) => {
    const reqId = "a" + (++archiveSeq);
    archiveWaits.set(reqId, resolve);
    port.postMessage({ type: "archiveGet", reqId, id });
    setTimeout(() => { if (archiveWaits.has(reqId)) { archiveWaits.delete(reqId); resolve({ error: "The browser didn't answer." }); } }, 30000);
  });
}

function toDataUrl(blob) {
  return new Promise((res, rej) => { const r = new FileReader(); r.onload = () => res(r.result); r.onerror = rej; r.readAsDataURL(blob); });
}

function hostOf(url) {
  try { return new URL(url).hostname.toLowerCase().replace(/^www\./, ""); } catch (e) { return ""; }
}

function baseDomain(h) {
  const parts = h.split(".");
  if (parts.length <= 2 || /^[\d.]+$/.test(h)) return h;
  const sl = ["co", "com", "net", "org", "gov", "edu", "ac", "my", "or", "ne", "go"];
  if (sl.includes(parts[parts.length - 2]) && parts[parts.length - 1].length === 2) return parts.slice(-3).join(".");
  return parts.slice(-2).join(".");
}

function lookup(host, map) {
  let h = host;
  while (h) {
    if (map.has(h)) return h;
    const i = h.indexOf(".");
    if (i < 0) return null;
    h = h.substring(i + 1);
  }
  return null;
}

function siteDisabled(pageHost) {
  return lookup(pageHost, disabledSites) !== null || lookup(pageHost, allowSites) !== null;
}

function match(url, host, pageHost) {
  if (lookup(host, allowHosts) !== null) return null;
  const third = baseDomain(host) !== baseDomain(pageHost);
  let h = lookup(host, blockHosts);
  if (h !== null) return blockHosts.get(h);
  if (third) { h = lookup(host, thirdPartyHosts); if (h !== null) return thirdPartyHosts.get(h); }
  for (const p of patterns) {
    if (p.tp && !third) continue;
    if (p.re.test(url)) return p.cat;
  }
  return null;
}

browser.webRequest.onBeforeRequest.addListener((d) => {
  if (d.type === "main_frame") { topHost.set(d.tabId, hostOf(d.url)); return {}; }
  if (!enabled || !/^https?:/.test(d.url)) return {};
  const pageHost = topHost.get(d.tabId) || hostOf(d.documentUrl || d.originUrl || "");
  if (!pageHost || siteDisabled(pageHost)) return {};
  const host = hostOf(d.url);
  const cat = match(d.url, host, pageHost);
  if (cat === null || cat === undefined) return {};
  pending.push({ tabId: d.tabId, host, page: pageHost, cat, url: d.url.substring(0, 300) });
  if (netlogTabs.has(d.tabId)) netPending.push({ tabId: d.tabId, url: d.url.substring(0, 500), type: d.type, method: d.method, status: "blocked", t: Date.now() });
  return { cancel: true };
}, { urls: ["<all_urls>"] }, ["blocking"]);

function logNet(d, status) {
  if (!netlogTabs.has(d.tabId)) return;
  netPending.push({ tabId: d.tabId, url: d.url.substring(0, 500), type: d.type, method: d.method, status, ip: d.ip || "", fromCache: !!d.fromCache, t: Math.round(d.timeStamp) });
}
browser.webRequest.onCompleted.addListener((d) => logNet(d, String(d.statusCode)), { urls: ["<all_urls>"] });
browser.webRequest.onErrorOccurred.addListener((d) => logNet(d, d.error || "error"), { urls: ["<all_urls>"] });

setInterval(() => {
  if (pending.length) port.postMessage({ type: "blocked", items: pending.splice(0, pending.length) });
  if (netPending.length) port.postMessage({ type: "net", items: netPending.splice(0, 400) });
}, 1000);

browser.tabs.onRemoved.addListener((id) => { topHost.delete(id); netlogTabs.delete(id); menus.delete(id); });

browser.runtime.onMessage.addListener((msg, sender) => {
  switch (msg.type) {
    case "whoami":
      return Promise.resolve({ tabId: sender.tab ? sender.tab.id : -1 });
    case "cosmetic": {
      const host = msg.host;
      if (!enabled || siteDisabled(host)) return Promise.resolve({ selectors: [] });
      let sel = (rules.genericCosmetic || []).slice();
      let h = host;
      while (h) {
        if (rules.siteCosmetic && rules.siteCosmetic[h]) sel = sel.concat(rules.siteCosmetic[h]);
        const i = h.indexOf(".");
        if (i < 0) break;
        h = h.substring(i + 1);
      }
      return Promise.resolve({ selectors: sel });
    }
    case "xhr": {
      // GM_xmlhttpRequest: cross-origin request on behalf of a userscript that was granted it.
      const init = { method: msg.method || "GET", headers: msg.headers || {}, body: msg.data || undefined, credentials: msg.anonymous ? "omit" : "include" };
      return fetch(msg.url, init).then(async (r) => {
        const headers = [];
        r.headers.forEach((v, k) => headers.push(k + ": " + v));
        return { status: r.status, statusText: r.statusText, finalUrl: r.url, responseHeaders: headers.join("\r\n"), responseText: await r.text() };
      }).catch((e) => ({ error: String(e) }));
    }
    case "gmget":
      return browser.storage.local.get("gm:" + msg.scriptId).then((o) => o["gm:" + msg.scriptId] || {});
    case "gmset": {
      const key = "gm:" + msg.scriptId;
      return browser.storage.local.get(key).then((o) => {
        const vals = o[key] || {};
        if (msg.remove) delete vals[msg.key]; else vals[msg.key] = msg.value;
        return browser.storage.local.set({ [key]: vals }).then(() => valuesChanged(msg.scriptId));
      });
    }
    case "scriptMeta": {
      const s = scripts.get(msg.scriptId);
      return Promise.resolve(s ? s.meta : { connect: [] });
    }
    case "gmAction":
      port.postMessage({ type: "gm", tabId: sender.tab ? sender.tab.id : -1, action: msg.action, args: msg.args || [], scriptId: msg.scriptId });
      return Promise.resolve(true);
    case "consoleLine":
      port.postMessage({ type: "console", tabId: sender.tab ? sender.tab.id : -1, level: msg.level, text: msg.text });
      return Promise.resolve(true);
    case "menuCommands": {
      if (!sender.tab) return undefined;
      const t = sender.tab.id;
      if (!menus.has(t)) menus.set(t, new Map());
      menus.get(t).set(sender.frameId || 0, msg.items || []);
      publishMenus(t);
      return Promise.resolve(true);
    }
    case "fetchData":
      // Page archiving: fetch a resource (image, font, CSS asset) without CORS limits, as a data: URL.
      return fetch(msg.url, { credentials: "include" }).then(async (r) => {
        if (!r.ok) return { error: "HTTP " + r.status };
        const len = +(r.headers.get("content-length") || 0);
        if (len && len > msg.max) return { error: "too large" };
        const b = await r.blob();
        if (b.size > msg.max) return { error: "too large" };
        return { dataUrl: await toDataUrl(b) };
      }).catch((e) => ({ error: String(e) }));
    case "fetchText":
      return fetch(msg.url, { credentials: "include" }).then((r) => (r.ok ? r.text() : "")).then((text) => ({ text })).catch(() => ({ text: "" }));
    case "archiveGet":
      return archiveGet(msg.id);
  }
  return undefined;
});
