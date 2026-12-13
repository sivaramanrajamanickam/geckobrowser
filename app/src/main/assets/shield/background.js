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
  }
});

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

browser.tabs.onRemoved.addListener((id) => { topHost.delete(id); netlogTabs.delete(id); });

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
        return browser.storage.local.set({ [key]: vals });
      });
    }
  }
  return undefined;
});
