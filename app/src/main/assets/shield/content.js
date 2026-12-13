/* Gecko Browser Shield - content script (every frame, document_start).
   All frames: cosmetic filtering and the userscript engine.
   Top frame: talks to the app over a native port (zoom, developer tools, page archiving). */
"use strict";
(() => {
  const isTop = window.top === window;
  const host = location.hostname.replace(/^www\./, "").toLowerCase();
  const TOKEN = "gb" + Math.random().toString(36).slice(2) + Date.now().toString(36);
  const isWeb = /^https?:$/.test(location.protocol);

  // ---------- cosmetic filtering ----------
  if (isWeb) {
    browser.runtime.sendMessage({ type: "cosmetic", host }).then((r) => {
      if (!r || !r.selectors || !r.selectors.length) return;
      const css = [];
      for (let i = 0; i < r.selectors.length; i += 400) {
        css.push(r.selectors.slice(i, i + 400).join(",\n") + " { display: none !important; }");
      }
      const style = document.createElement("style");
      style.setAttribute("data-geckobrowser", "cosmetic");
      style.textContent = css.join("\n");
      (document.head || document.documentElement).appendChild(style);
    }).catch(() => {});
  }

  // ---------- page-world injection ----------
  const mark = `document.documentElement.setAttribute("data-gb-${TOKEN}","1");`;
  /** Runs code in the page's own JavaScript world. Returns false if the page's CSP blocked it. */
  function inject(code, allowFallback) {
    const root = document.documentElement;
    if (!root) return false;
    const s = document.createElement("script");
    s.textContent = mark + code;
    (document.head || root).appendChild(s);
    s.remove();
    let ok = root.hasAttribute("data-gb-" + TOKEN);
    if (!ok && allowFallback !== false) {
      // Firefox lets content scripts evaluate in the page through wrappedJSObject.
      try { window.wrappedJSObject.eval(mark + code); ok = root.hasAttribute("data-gb-" + TOKEN); } catch (e) { ok = false; }
    }
    root.removeAttribute("data-gb-" + TOKEN);
    return ok;
  }

  // =====================================================================================
  // Userscript engine. Scripts are registered by the background script with
  // browser.contentScripts.register() at document_start, so they run at the right time and
  // in every matching frame. Each registered script pushes {b: bundle, f: function} into
  // window.__gbQ; this helper runs it in the page world (default) or, when the page forbids
  // injected scripts or the script asks for @inject-into content, in this isolated world.
  // =====================================================================================
  const menuCommands = new Map(); // id -> {scriptId, caption, fn}
  let menuSeq = 0;
  const gmToApp = (action, args, scriptId) => browser.runtime.sendMessage({ type: "gmAction", action, args, scriptId }).catch(() => {});

  function connectAllowed(meta, url) {
    let h;
    try { h = new URL(url, location.href).hostname.toLowerCase(); } catch (e) { return false; }
    const page = location.hostname.toLowerCase();
    if (h === page || h.endsWith("." + page) || page.endsWith("." + h)) return true;
    const list = (meta.connect || []).map((c) => c.toLowerCase());
    if (list.includes("*")) return true;
    if (list.includes("self") && h === page) return true;
    if (list.includes("localhost") && (h === "localhost" || h === "127.0.0.1")) return true;
    return list.some((c) => h === c || h.endsWith("." + c));
  }

  function doXhr(meta, o, done) {
    if (!connectAllowed(meta, o.url)) {
      const err = { error: "Blocked: this script has no // @connect " + (() => { try { return new URL(o.url, location.href).hostname; } catch (e) { return "?"; } })(), status: 0 };
      setTimeout(() => done(err), 0);
      return;
    }
    browser.runtime.sendMessage({ type: "xhr", url: new URL(o.url, location.href).href, method: o.method, headers: o.headers, data: o.data, anonymous: o.anonymous })
      .then(done, (e) => done({ error: String(e), status: 0 }));
  }

  function scheduleByRunAt(runAt, go) {
    if (runAt === "document-start") go();
    else if (runAt === "document-end") {
      if (document.readyState !== "loading") go(); else document.addEventListener("DOMContentLoaded", go, { once: true });
    } else {
      if (document.readyState === "complete") go(); else window.addEventListener("load", go, { once: true });
    }
  }

  /** GM API for scripts running in this isolated (content) world. */
  function contentGm(b) {
    const vals = Object.assign({}, b.values || {});
    const save = (k, v, remove) => browser.runtime.sendMessage({ type: "gmset", scriptId: b.id, key: k, value: v, remove: !!remove }).catch(() => {});
    const info = { script: b.meta, scriptHandler: "Gecko Browser", version: "1.1", injectInto: "content" };
    const api = {
      GM_info: info,
      GM_getValue: (k, d) => (k in vals ? vals[k] : d),
      GM_setValue: (k, v) => { vals[k] = v; save(k, v); },
      GM_deleteValue: (k) => { delete vals[k]; save(k, null, true); },
      GM_listValues: () => Object.keys(vals),
      GM_addStyle: (css) => { const s = document.createElement("style"); s.textContent = css; (document.head || document.documentElement).appendChild(s); return s; },
      GM_openInTab: (url) => gmToApp("openInTab", [String(new URL(url, location.href).href)], b.id),
      GM_notification: (t, title) => { const o = typeof t === "object" ? t : { text: t, title }; gmToApp("notification", [String(o.title || b.meta.name), String(o.text || "")], b.id); },
      GM_setClipboard: (text) => gmToApp("clipboard", [String(text)], b.id),
      GM_download: (d, name) => { const o = typeof d === "object" ? d : { url: d, name }; gmToApp("download", [String(new URL(o.url, location.href).href), String(o.name || "")], b.id); },
      GM_getResourceText: (n) => (b.resources && b.resources[n] ? b.resources[n].text || "" : null),
      GM_getResourceURL: (n) => (b.resources && b.resources[n] ? b.resources[n].dataUrl : null),
      GM_registerMenuCommand: (caption, fn) => { const id = b.id + ":" + (++menuSeq); menuCommands.set(id, { scriptId: b.id, caption: String(caption), fn }); publishMenu(); return id; },
      GM_unregisterMenuCommand: (id) => { menuCommands.delete(id); publishMenu(); },
      GM_xmlhttpRequest: (o) => { doXhr(b.meta, o, (r) => { if (r.error) { o.onerror && o.onerror(r); } else { r.readyState = 4; r.response = r.responseText; o.onload && o.onload(r); } o.onloadend && o.onloadend(r); }); return { abort() {} }; },
    };
    api.GM = {
      info, getValue: async (k, d) => api.GM_getValue(k, d), setValue: async (k, v) => api.GM_setValue(k, v), deleteValue: async (k) => api.GM_deleteValue(k),
      listValues: async () => api.GM_listValues(), addStyle: api.GM_addStyle, openInTab: api.GM_openInTab, notification: api.GM_notification,
      setClipboard: api.GM_setClipboard, download: api.GM_download, getResourceUrl: async (n) => api.GM_getResourceURL(n),
      registerMenuCommand: api.GM_registerMenuCommand, unregisterMenuCommand: api.GM_unregisterMenuCommand,
      xmlHttpRequest: (o) => new Promise((res, rej) => api.GM_xmlhttpRequest(Object.assign({}, o, { onload: (r) => { o.onload && o.onload(r); res(r); }, onerror: (r) => { o.onerror && o.onerror(r); rej(r); } }))),
    };
    api.unsafeWindow = window.wrappedJSObject || window;
    return api;
  }

  /** Page-world GM shim: same API, talking to this content script with window.postMessage. */
  function pageShim(b) {
    const meta = JSON.stringify(b.meta);
    const resources = {};
    Object.keys(b.resources || {}).forEach((n) => { resources[n] = { text: b.resources[n].text || null, dataUrl: b.resources[n].dataUrl || null }; });
    return `const __T=${JSON.stringify(TOKEN)}, __id=${JSON.stringify(b.id)};
  const __vals=${JSON.stringify(b.values || {})}, __res=${JSON.stringify(resources)};
  const __send=(o)=>window.postMessage(Object.assign({__gb:__T,dir:"toContent",scriptId:__id},o),"*");
  let __n=0; const __cb={}; const __menu={};
  window.addEventListener("message",(e)=>{const d=e.data;if(e.source!==window||!d||d.__gb!==__T||d.dir!=="toPage")return;
    if(d.kind==="gmxhrResult"&&d.scriptId===__id){const cb=__cb[d.reqId];if(!cb)return;delete __cb[d.reqId];const r=d.result||{};if(r.error){cb.onerror&&cb.onerror(r);}else{r.readyState=4;r.response=r.responseText;cb.onload&&cb.onload(r);}cb.onloadend&&cb.onloadend(r);}
    if(d.kind==="menuInvoke"&&__menu[d.cmdId]){try{__menu[d.cmdId]();}catch(err){console.error(err);}}});
  const GM_info={script:${meta},scriptHandler:"Gecko Browser",version:"1.1",injectInto:"page"};
  const GM_getValue=(k,d)=>(k in __vals?__vals[k]:d);
  const GM_setValue=(k,v)=>{__vals[k]=v;__send({kind:"gmset",key:k,value:v});};
  const GM_deleteValue=(k)=>{delete __vals[k];__send({kind:"gmset",key:k,remove:true});};
  const GM_listValues=()=>Object.keys(__vals);
  const GM_addStyle=(css)=>{const s=document.createElement("style");s.textContent=css;(document.head||document.documentElement).appendChild(s);return s;};
  const GM_openInTab=(url)=>__send({kind:"gmapp",action:"openInTab",args:[String(new URL(url,location.href).href)]});
  const GM_notification=(t,title)=>{const o=typeof t==="object"?t:{text:t,title:title};__send({kind:"gmapp",action:"notification",args:[String(o.title||GM_info.script.name),String(o.text||"")]});};
  const GM_setClipboard=(text)=>__send({kind:"gmapp",action:"clipboard",args:[String(text)]});
  const GM_download=(d,name)=>{const o=typeof d==="object"?d:{url:d,name:name};__send({kind:"gmapp",action:"download",args:[String(new URL(o.url,location.href).href),String(o.name||"")]});};
  const GM_getResourceText=(n)=>(__res[n]?__res[n].text:null);
  const GM_getResourceURL=(n)=>(__res[n]?__res[n].dataUrl:null);
  const GM_registerMenuCommand=(caption,fn)=>{const id=__id+":"+(++__n);__menu[id]=fn;__send({kind:"menu",op:"add",cmdId:id,caption:String(caption)});return id;};
  const GM_unregisterMenuCommand=(id)=>{delete __menu[id];__send({kind:"menu",op:"remove",cmdId:id});};
  const GM_xmlhttpRequest=(o)=>{const id=++__n;__cb[id]=o;__send({kind:"gmxhr",reqId:id,url:String(o.url),method:o.method,headers:o.headers,data:o.data,anonymous:o.anonymous});return{abort(){delete __cb[id];}};};
  const GM={info:GM_info,getValue:async(k,d)=>GM_getValue(k,d),setValue:async(k,v)=>GM_setValue(k,v),deleteValue:async(k)=>GM_deleteValue(k),listValues:async()=>GM_listValues(),addStyle:GM_addStyle,openInTab:GM_openInTab,notification:GM_notification,setClipboard:GM_setClipboard,download:GM_download,getResourceUrl:async(n)=>GM_getResourceURL(n),registerMenuCommand:GM_registerMenuCommand,unregisterMenuCommand:GM_unregisterMenuCommand,xmlHttpRequest:(o)=>new Promise((res,rej)=>GM_xmlhttpRequest(Object.assign({},o,{onload:(r)=>{o.onload&&o.onload(r);res(r);},onerror:(r)=>{o.onerror&&o.onerror(r);rej(r);}})))};
  const unsafeWindow=window;`;
  }

  // @include / @exclude globs (and /regex/ forms) that match patterns can't express.
  function glob(g, url) {
    if (g.length > 2 && g[0] === "/" && g[g.length - 1] === "/") { try { return new RegExp(g.slice(1, -1)).test(url); } catch (e) { return false; } }
    return new RegExp("^" + g.split("*").map((x) => x.replace(/[.+?^${}()|[\]\\]/g, "\\$&")).join(".*") + "$").test(url);
  }
  function urlAllowed(b) {
    const url = location.href;
    if ((b.excludes || []).some((g) => glob(g, url))) return false;
    if (b.includes && b.includes.length && !b.matchedByPattern) return b.includes.some((g) => glob(g, url));
    return true;
  }

  function runBundle(item) {
    const b = item.b;
    if (b.meta.noFrames && !isTop) return;
    if (browser.extension.inIncognitoContext && !b.inPrivate) return;
    if (!urlAllowed(b)) return;
    scheduleByRunAt(b.meta.runAt, () => {
      let ranInPage = false;
      if (b.meta.world !== "isolated") {
        const code = `(function(){${pageShim(b)}
  try {
${(b.requires || []).join("\n;\n")}
${b.src}
  } catch (e) { console.error("[userscript " + GM_info.script.name + "]", e); }
})();`;
        ranInPage = inject(code, false);
        if (!ranInPage) report("warn", `Userscript "${b.meta.name}" runs in the isolated world here because this site blocks page scripts. Page variables are available through unsafeWindow.`);
      }
      if (!ranInPage) {
        const g = contentGm(b);
        try { item.f(g.GM_info, g.GM, g.GM_getValue, g.GM_setValue, g.GM_deleteValue, g.GM_listValues, g.GM_addStyle, g.GM_openInTab,
          g.GM_notification, g.GM_setClipboard, g.GM_download, g.GM_getResourceText, g.GM_getResourceURL, g.GM_registerMenuCommand,
          g.GM_unregisterMenuCommand, g.GM_xmlhttpRequest, g.unsafeWindow); }
        catch (e) { report("error", `[userscript ${b.meta.name}] ${e && e.stack || e}`); }
      }
    });
  }

  function publishMenu() {
    const items = [];
    menuCommands.forEach((v, id) => items.push({ id, scriptId: v.scriptId, caption: v.caption }));
    browser.runtime.sendMessage({ type: "menuCommands", items, top: isTop }).catch(() => {});
  }

  function report(level, text) { browser.runtime.sendMessage({ type: "consoleLine", level, text }).catch(() => {}); }

  // Scripts registered before or after this helper loaded.
  const q = window.__gbQ || [];
  window.__gbQ = { push: (item) => { try { runBundle(item); } catch (e) { report("error", String(e)); } } };
  q.forEach((item) => window.__gbQ.push(item));

  // Bundles we know about by script id (needed to answer page-world messages).
  // Messages from page-world code (userscript GM API and devtools hooks)
  let port = null;
  const post = (m) => { try { port && port.postMessage(m); } catch (e) {} };
  window.addEventListener("message", (ev) => {
    const d = ev.data;
    if (ev.source !== window || !d || d.__gb !== TOKEN || d.dir !== "toContent") return;
    switch (d.kind) {
      case "console": post({ type: "console", level: d.level, text: d.text, t: Date.now() }); break;
      case "evalResult": post({ type: "evalResult", id: d.id, ok: d.ok, text: d.text }); break;
      case "gmset": browser.runtime.sendMessage({ type: "gmset", scriptId: d.scriptId, key: d.key, value: d.value, remove: d.remove }); break;
      case "gmxhr":
        browser.runtime.sendMessage({ type: "scriptMeta", scriptId: d.scriptId }).then((meta) => {
          doXhr(meta || {}, d, (r) => window.postMessage({ __gb: TOKEN, dir: "toPage", kind: "gmxhrResult", scriptId: d.scriptId, reqId: d.reqId, result: r }, "*"));
        });
        break;
      case "gmapp": gmToApp(d.action, d.args, d.scriptId); break;
      case "menu":
        if (d.op === "add") menuCommands.set(d.cmdId, { scriptId: d.scriptId, caption: d.caption, fn: null });
        else menuCommands.delete(d.cmdId);
        publishMenu();
        break;
    }
  });

  browser.runtime.onMessage.addListener((m) => {
    if (m && m.type === "menuInvoke" && menuCommands.has(m.cmdId)) {
      const c = menuCommands.get(m.cmdId);
      if (c.fn) { try { c.fn(); } catch (e) { report("error", String(e)); } }
      else window.postMessage({ __gb: TOKEN, dir: "toPage", kind: "menuInvoke", cmdId: m.cmdId }, "*");
    }
  });

  if (!isTop || !isWeb) return;

  // ======================= top frame: native port to the app =======================
  try { port = browser.runtime.connectNative("browser"); } catch (e) { return; }
  browser.runtime.sendMessage({ type: "whoami" }).then((r) => post({ type: "hello", tabId: r.tabId, url: location.href })).catch(() => {});

  // ---------- developer tools hooks ----------
  function installConsoleHook() {
    inject(`(function(){const T=${JSON.stringify(TOKEN)};
      const fmt=(a)=>a.map(x=>{try{return typeof x==="string"?x:(x instanceof Error?x.stack||String(x):JSON.stringify(x));}catch(e){return String(x);}}).join(" ").slice(0,4000);
      ["log","info","warn","error","debug"].forEach(l=>{const o=console[l];console[l]=function(...a){try{window.postMessage({__gb:T,dir:"toContent",kind:"console",level:l,text:fmt(a)},"*");}catch(e){}return o.apply(this,a);};});
      window.addEventListener("error",(e)=>window.postMessage({__gb:T,dir:"toContent",kind:"console",level:"error",text:(e.message||"Error")+" @ "+(e.filename||"")+":"+(e.lineno||"")},"*"));
      window.addEventListener("unhandledrejection",(e)=>window.postMessage({__gb:T,dir:"toContent",kind:"console",level:"error",text:"Unhandled promise rejection: "+String(e.reason)},"*"));
    })();`);
  }

  function evalInPage(id, code) {
    const ok = inject(`(function(){const T=${JSON.stringify(TOKEN)};
      const send=(ok,v)=>{let t;try{t=typeof v==="string"?v:JSON.stringify(v,null,1);}catch(e){t=String(v);}if(t===undefined)t="undefined";window.postMessage({__gb:T,dir:"toContent",kind:"evalResult",id:${JSON.stringify(id)},ok:ok,text:String(t).slice(0,20000)},"*");};
      try{const r=(0,eval)(${JSON.stringify(code)});if(r&&typeof r.then==="function"){r.then(v=>send(true,v),e=>send(false,String(e)));}else send(true,r);}catch(e){send(false,String(e&&e.stack||e));}
    })();`);
    if (!ok) post({ type: "evalResult", id, ok: false, text: "This page's security policy blocks running console code." });
  }

  function domTree(node, depth, budget) {
    if (budget.n <= 0 || !node || node.nodeType !== 1) return null;
    budget.n--;
    const out = { tag: node.tagName.toLowerCase() };
    if (node.id) out.id = node.id;
    if (node.className && typeof node.className === "string") out.cls = node.className.slice(0, 80);
    if (node.children.length === 0 && node.textContent) out.text = node.textContent.trim().slice(0, 80);
    if (depth < 12 && node.children.length) {
      out.kids = [];
      for (const c of node.children) { const k = domTree(c, depth + 1, budget); if (k) out.kids.push(k); }
    } else if (node.children.length) out.more = node.children.length;
    return out;
  }

  function storageDump() {
    const dump = (s) => { const o = {}; try { for (let i = 0; i < s.length; i++) { const k = s.key(i); o[k] = String(s.getItem(k)).slice(0, 500); } } catch (e) {} return o; };
    return { local: dump(window.localStorage), session: dump(window.sessionStorage), cookies: document.cookie };
  }

  function perf() {
    const n = performance.getEntriesByType("navigation")[0];
    const res = performance.getEntriesByType("resource");
    const paint = {};
    performance.getEntriesByType("paint").forEach((p) => { paint[p.name] = Math.round(p.startTime); });
    return {
      ttfb: n ? Math.round(n.responseStart) : null,
      domContentLoaded: n ? Math.round(n.domContentLoadedEventEnd) : null,
      load: n ? Math.round(n.loadEventEnd) : null,
      firstPaint: paint["first-paint"] || null,
      firstContentfulPaint: paint["first-contentful-paint"] || null,
      transferKb: Math.round(res.reduce((a, r) => a + (r.transferSize || 0), 0) / 1024),
      resources: res.length,
      domNodes: document.getElementsByTagName("*").length,
      jsHeap: "not exposed by Firefox",
    };
  }

  function env() {
    return {
      userAgent: navigator.userAgent, platform: navigator.platform, language: navigator.language, languages: (navigator.languages || []).join(", "),
      viewport: innerWidth + " × " + innerHeight + " CSS px", screen: screen.width + " × " + screen.height, devicePixelRatio: devicePixelRatio,
      colorScheme: matchMedia("(prefers-color-scheme: dark)").matches ? "dark" : "light", cookiesEnabled: navigator.cookieEnabled,
      online: navigator.onLine, doNotTrack: navigator.doNotTrack, globalPrivacyControl: navigator.globalPrivacyControl === true,
      documentMode: document.compatMode, charset: document.characterSet, contentType: document.contentType, referrer: document.referrer,
      lastModified: document.lastModified, serviceWorker: !!navigator.serviceWorker && !!navigator.serviceWorker.controller,
    };
  }

  // ---------- element picker / CSS inspector ----------
  let picking = null;
  function selectorOf(el) {
    const parts = [];
    for (let e = el; e && e.nodeType === 1 && parts.length < 6; e = e.parentElement) {
      let p = e.tagName.toLowerCase();
      if (e.id) { parts.unshift(p + "#" + e.id); break; }
      if (e.classList.length) p += "." + Array.from(e.classList).slice(0, 2).join(".");
      const sib = e.parentElement ? Array.from(e.parentElement.children).filter((c) => c.tagName === e.tagName) : [];
      if (sib.length > 1) p += ":nth-of-type(" + (sib.indexOf(e) + 1) + ")";
      parts.unshift(p);
    }
    return parts.join(" > ");
  }
  function describe(el) {
    const cs = getComputedStyle(el), r = el.getBoundingClientRect();
    const props = ["display", "position", "width", "height", "margin", "padding", "color", "background-color", "font-family", "font-size",
      "font-weight", "line-height", "border", "border-radius", "z-index", "opacity", "overflow", "flex-direction", "justify-content", "align-items", "gap", "transform"];
    const styles = {}; props.forEach((p) => { styles[p] = cs.getPropertyValue(p); });
    const attrs = {}; Array.from(el.attributes).slice(0, 30).forEach((a) => { attrs[a.name] = a.value.slice(0, 200); });
    return { selector: selectorOf(el), tag: el.tagName.toLowerCase(), attributes: attrs, box: { x: Math.round(r.x), y: Math.round(r.y), width: Math.round(r.width), height: Math.round(r.height) },
      text: (el.innerText || "").trim().slice(0, 300), html: el.outerHTML.slice(0, 2000), styles };
  }
  function startPicker(id) {
    if (picking) picking.stop();
    const box = document.createElement("div");
    box.style.cssText = "position:fixed;pointer-events:none;z-index:2147483647;border:2px solid #6C5CE7;background:rgba(108,92,231,.15);border-radius:3px;transition:all .05s";
    document.documentElement.appendChild(box);
    const show = (el) => { const r = el.getBoundingClientRect(); Object.assign(box.style, { left: r.x + "px", top: r.y + "px", width: r.width + "px", height: r.height + "px" }); };
    const move = (e) => { const t = e.touches ? e.touches[0] : e; const el = document.elementFromPoint(t.clientX, t.clientY); if (el && el !== box) show(el); };
    const click = (e) => { e.preventDefault(); e.stopPropagation(); const el = document.elementFromPoint(e.clientX, e.clientY); stop(); if (el) post({ type: "pick", id, data: describe(el) }); };
    const stop = () => { document.removeEventListener("click", click, true); document.removeEventListener("mousemove", move, true); document.removeEventListener("touchmove", move, true); box.remove(); picking = null; };
    document.addEventListener("click", click, true); document.addEventListener("mousemove", move, true); document.addEventListener("touchmove", move, true);
    picking = { stop };
  }

  // ---------- page archiving ----------
  const SKIP = /(^|[\s_-])(comment|share|social|promo|related|advert|ad-|ads|sponsor|sidebar|footer|nav|menu|subscribe|newsletter|cookie|consent|popup|modal|breadcrumb|toolbar|banner)([\s_-]|$)/i;
  function visible(el) { const s = getComputedStyle(el); return s.display !== "none" && s.visibility !== "hidden" && el.getAttribute("aria-hidden") !== "true"; }

  function findArticle() {
    const pref = document.querySelector("article, [itemprop=articleBody], main, [role=main]");
    let best = pref, bestScore = 0;
    document.querySelectorAll("article, main, section, div").forEach((el) => {
      const ps = el.querySelectorAll(":scope > p, :scope > div > p");
      if (ps.length < 2) return;
      let text = 0; ps.forEach((p) => { text += (p.innerText || "").length; });
      const links = Array.from(el.querySelectorAll("a")).reduce((a, x) => a + (x.innerText || "").length, 0);
      const density = links / Math.max(1, (el.innerText || "").length);
      const score = text * (1 - Math.min(0.9, density)) * (SKIP.test(el.className + " " + el.id) ? 0.2 : 1);
      if (score > bestScore) { bestScore = score; best = el; }
    });
    return best || document.body;
  }

  /** Structured reader copy: headings, paragraphs (with links), lists, quotes, code and images. */
  function article() {
    const root = findArticle();
    const blocks = [];
    const inline = (el) => {
      let text = "", links = [];
      const walk = (n) => {
        if (n.nodeType === 3) { text += n.nodeValue.replace(/\s+/g, " "); return; }
        if (n.nodeType !== 1 || !visible(n)) return;
        const tag = n.tagName.toLowerCase();
        if (tag === "br") { text += "\n"; return; }
        if (tag === "script" || tag === "style" || tag === "noscript") return;
        const start = text.length;
        n.childNodes.forEach(walk);
        if (tag === "a" && n.href && /^https?:/.test(n.href) && text.length > start) links.push([start, text.length, n.href]);
        if (tag === "strong" || tag === "b") links.push([start, text.length, "!b"]);
        if (tag === "em" || tag === "i") links.push([start, text.length, "!i"]);
      };
      el.childNodes.forEach(walk);
      const lead = text.length - text.trimStart().length;
      text = text.trim();
      links = links.map(([a, b, u]) => [Math.max(0, a - lead), Math.min(text.length, b - lead), u]).filter(([a, b]) => b > a);
      return { text, links };
    };
    const walk = (el) => {
      for (const n of el.children) {
        if (blocks.length > 2000) return;
        if (!visible(n)) continue;
        const tag = n.tagName.toLowerCase();
        if (["script", "style", "noscript", "nav", "aside", "footer", "form", "button", "iframe", "svg", "header"].includes(tag)) continue;
        if (SKIP.test((typeof n.className === "string" ? n.className : "") + " " + n.id)) continue;
        if (/^h[1-6]$/.test(tag)) { const t = n.innerText.trim(); if (t) blocks.push({ t: "h", l: +tag[1], text: t }); }
        else if (tag === "p") { const r = inline(n); if (r.text) blocks.push({ t: "p", text: r.text, links: r.links }); }
        else if (tag === "blockquote") { const r = inline(n); if (r.text) blocks.push({ t: "quote", text: r.text, links: r.links }); }
        else if (tag === "pre") { blocks.push({ t: "pre", text: n.innerText }); }
        else if (tag === "ul" || tag === "ol") { let i = 0; for (const li of n.querySelectorAll(":scope > li")) { const r = inline(li); if (r.text) blocks.push({ t: "li", n: tag === "ol" ? ++i : 0, text: r.text, links: r.links }); } }
        else if (tag === "img" || tag === "picture" || tag === "figure") {
          const img = tag === "img" ? n : n.querySelector("img");
          if (img) { const src = img.currentSrc || img.src; if (src && /^https?:/.test(src) && (img.naturalWidth || 200) >= 120) blocks.push({ t: "img", src, alt: img.alt || "", caption: (n.querySelector("figcaption") || {}).innerText || "" }); }
        }
        else if (tag === "table") { const t = n.innerText.trim(); if (t) blocks.push({ t: "pre", text: t }); }
        else walk(n);
      }
    };
    walk(root);
    const meta = (p) => { const m = document.querySelector(`meta[property="${p}"], meta[name="${p}"]`); return m ? m.content : ""; };
    return { title: meta("og:title") || document.title, url: location.href, byline: meta("author"), site: meta("og:site_name") || location.hostname,
      lang: document.documentElement.lang || "", published: meta("article:published_time"), favicon: (document.querySelector("link[rel~=icon]") || {}).href || "", blocks };
  }

  // Full offline capture: a single self-contained HTML file. Scripts are removed (the archive viewer
  // also forbids them); images, stylesheets and fonts are inlined as data: URLs.
  async function capture(limits) {
    const maxEach = limits.maxEach || 4 * 1024 * 1024, maxTotal = limits.maxTotal || 30 * 1024 * 1024;
    let total = 0, skipped = 0, inlined = 0;
    const cache = new Map();
    const fetchData = async (url) => {
      if (!url || url.startsWith("data:")) return url;
      let abs; try { abs = new URL(url, document.baseURI).href; } catch (e) { return url; }
      if (!/^https?:/.test(abs)) return url;
      if (cache.has(abs)) return cache.get(abs);
      const p = browser.runtime.sendMessage({ type: "fetchData", url: abs, max: Math.min(maxEach, maxTotal - total) }).then((r) => {
        if (r && r.dataUrl) { total += r.dataUrl.length; inlined++; return r.dataUrl; }
        skipped++; return abs;
      }).catch(() => { skipped++; return abs; });
      cache.set(abs, p);
      return p;
    };
    const fetchText = (url) => browser.runtime.sendMessage({ type: "fetchText", url: new URL(url, document.baseURI).href }).then((r) => (r && r.text) || "").catch(() => "");
    const inlineCssUrls = async (css, base) => {
      const re = /url\(\s*(['"]?)([^'")]+)\1\s*\)/g; const jobs = []; let m;
      while ((m = re.exec(css))) { const u = m[2]; if (!u.startsWith("data:") && !u.startsWith("#")) { let abs; try { abs = new URL(u, base).href; } catch (e) { continue; } jobs.push([m[0], fetchData(abs)]); } }
      for (const [orig, p] of jobs) { const d = await p; css = css.split(orig).join(`url("${d}")`); }
      return css;
    };
    const resolveImports = async (css, base, depth) => {
      if (depth > 3) return css;
      const re = /@import\s+(?:url\()?\s*['"]?([^'")\s]+)['"]?\s*\)?[^;]*;/g; let m; const out = [];
      while ((m = re.exec(css))) out.push(m);
      for (const mm of out) { const u = new URL(mm[1], base).href; const t = await fetchText(u); css = css.replace(mm[0], await resolveImports(t, u, depth + 1)); }
      return css;
    };

    // Collect live stylesheet text first (includes CSS-in-JS rules that only exist in the CSSOM).
    const sheetTexts = [];
    for (const sh of Array.from(document.styleSheets)) {
      if (sh.ownerNode && sh.ownerNode.tagName === "LINK") continue;
      try { sheetTexts.push(Array.from(sh.cssRules).map((r) => r.cssText).join("\n")); } catch (e) { /* cross-origin */ }
    }
    const doc = document.documentElement.cloneNode(true);
    doc.querySelectorAll("script, noscript, iframe, object, embed, template, link[rel=preload], link[rel=modulepreload], link[rel=prefetch], meta[http-equiv]").forEach((n) => n.remove());
    doc.querySelectorAll("[data-geckobrowser]").forEach((n) => n.remove());
    doc.querySelectorAll("*").forEach((n) => { for (const a of Array.from(n.attributes)) if (/^on/i.test(a.name) || (a.name === "href" && /^\s*javascript:/i.test(a.value))) n.removeAttribute(a.name); });
    // Inline <style> elements: replace their text with the CSSOM text captured above.
    const styles = doc.querySelectorAll("style"); let si = 0;
    for (const st of styles) { const t = sheetTexts[si++]; st.textContent = await inlineCssUrls(t !== undefined && t.length ? t : st.textContent, document.baseURI); }
    // External stylesheets -> <style>
    for (const link of Array.from(doc.querySelectorAll("link[rel~=stylesheet]"))) {
      const href = link.getAttribute("href"); if (!href) { link.remove(); continue; }
      const abs = new URL(href, document.baseURI).href;
      let css = await fetchText(abs); css = await resolveImports(css, abs, 0); css = await inlineCssUrls(css, abs);
      const st = document.createElement("style"); if (link.media) st.media = link.media; st.textContent = css; link.replaceWith(st);
    }
    // Images (use what the page actually displayed for responsive images)
    const liveImgs = Array.from(document.images);
    const cloneImgs = Array.from(doc.querySelectorAll("img"));
    for (let i = 0; i < cloneImgs.length; i++) {
      const c = cloneImgs[i], live = liveImgs[i];
      const src = (live && live.currentSrc) || c.getAttribute("src") || c.getAttribute("data-src");
      c.removeAttribute("srcset"); c.removeAttribute("loading");
      if (src) c.setAttribute("src", await fetchData(src));
    }
    doc.querySelectorAll("picture source").forEach((s) => s.remove());
    for (const el of Array.from(doc.querySelectorAll("[style*='url(']"))) el.setAttribute("style", await inlineCssUrls(el.getAttribute("style"), document.baseURI));
    for (const v of Array.from(doc.querySelectorAll("video[poster]"))) v.setAttribute("poster", await fetchData(v.getAttribute("poster")));
    doc.querySelectorAll("video source, audio source").forEach((s) => { s.setAttribute("src", new URL(s.getAttribute("src") || "", document.baseURI).href); });
    for (const icon of Array.from(doc.querySelectorAll("link[rel~=icon]"))) icon.setAttribute("href", await fetchData(icon.getAttribute("href")));
    // Links: absolute, so they still work from the archive.
    doc.querySelectorAll("a[href]").forEach((a) => { try { a.setAttribute("href", new URL(a.getAttribute("href"), document.baseURI).href); } catch (e) {} });
    doc.querySelectorAll("base").forEach((b) => b.remove());
    // Keep form values the person typed? No: archives never store form input.
    const head = doc.querySelector("head") || doc.insertBefore(document.createElement("head"), doc.firstChild);
    const metaCsp = document.createElement("meta");
    metaCsp.setAttribute("http-equiv", "Content-Security-Policy");
    metaCsp.setAttribute("content", "script-src 'none'; object-src 'none'; frame-src 'none'");
    head.insertBefore(metaCsp, head.firstChild);
    const baseEl = document.createElement("base"); baseEl.setAttribute("target", "_top"); head.insertBefore(baseEl, head.firstChild);
    const charset = document.createElement("meta"); charset.setAttribute("charset", "utf-8"); head.insertBefore(charset, head.firstChild);
    const note = document.createComment(` Saved by Gecko Browser from ${location.href} on ${new Date().toISOString()} `);
    const html = "<!DOCTYPE html>\n<!--" + note.data + "-->\n" + doc.outerHTML;
    return { html, inlined, skipped, bytes: html.length, title: document.title, lang: document.documentElement.lang || "" };
  }

  function applyZoom(z) {
    document.documentElement.style.zoom = (z && z !== 1) ? String(z) : "";
  }

  port.onMessage.addListener((m) => {
    switch (m.type) {
      case "page":
        if (m.devtools) installConsoleHook();
        if (m.zoom) { if (document.documentElement) applyZoom(m.zoom); else document.addEventListener("DOMContentLoaded", () => applyZoom(m.zoom), { once: true }); }
        break;
      case "zoom": applyZoom(m.value); break;
      case "eval": evalInPage(m.id, m.code); break;
      case "consoleHook": installConsoleHook(); break;
      case "dom": post({ type: "dom", id: m.id, tree: domTree(document.documentElement, 0, { n: 3000 }) }); break;
      case "storage": post({ type: "storage", id: m.id, data: storageDump() }); break;
      case "perf": post({ type: "perf", id: m.id, data: perf() }); break;
      case "env": post({ type: "env", id: m.id, data: env() }); break;
      case "pick": startPicker(m.id); break;
      case "inspect": { const el = document.querySelector(m.selector); post({ type: "pick", id: m.id, data: el ? describe(el) : null }); break; }
      case "article": post({ type: "article", id: m.id, data: article() }); break;
      case "capture": capture(m).then((r) => post({ type: "capture", id: m.id, data: r }), (e) => post({ type: "capture", id: m.id, data: { error: String(e) } })); break;
      case "pageSize": post({ type: "pageSize", id: m.id, data: { width: document.documentElement.scrollWidth, height: document.documentElement.scrollHeight, dpr: devicePixelRatio } }); break;
      case "scrollTo": window.scrollTo(m.x || 0, m.y || 0); break;
      case "scrollBy": window.scrollBy({ left: m.x || 0, top: m.y || 0, behavior: "smooth" }); break;
      case "keyboard":
        // Desktop navigator: send a key to the focused element / page.
        document.activeElement && document.activeElement.dispatchEvent(new KeyboardEvent("keydown", { key: m.key, bubbles: true }));
        break;
    }
  });

  post({ type: "page", url: location.href });
})();
