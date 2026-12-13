/* Gecko Browser Shield - content script (every frame, document_start).
   Top frame: talks to the app over a native port (userscripts, zoom, developer tools).
   All frames: cosmetic filtering. */
"use strict";
(() => {
  const isTop = window.top === window;
  const host = location.hostname.replace(/^www\./, "").toLowerCase();
  const TOKEN = "gb" + Math.random().toString(36).slice(2) + Date.now().toString(36);

  // ---------- cosmetic filtering ----------
  if (/^https?:$/.test(location.protocol)) {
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

  if (!isTop || !/^https?:$/.test(location.protocol)) return;

  let port;
  try { port = browser.runtime.connectNative("browser"); } catch (e) { return; }
  const post = (m) => { try { port.postMessage(m); } catch (e) {} };

  browser.runtime.sendMessage({ type: "whoami" }).then((r) => post({ type: "hello", tabId: r.tabId, url: location.href })).catch(() => {});

  // ---------- page-world injection ----------
  function inject(code) {
    const s = document.createElement("script");
    s.textContent = code;
    const parent = document.head || document.documentElement;
    parent.appendChild(s);
    s.remove();
    if (!document.documentElement.hasAttribute("data-gb-" + TOKEN)) {
      // The page's Content-Security-Policy blocked the inline script. Firefox lets content
      // scripts evaluate in the page through wrappedJSObject as a fallback.
      try { window.wrappedJSObject.eval(code); } catch (e) { post({ type: "injectBlocked", reason: String(e) }); }
    }
    document.documentElement.removeAttribute("data-gb-" + TOKEN);
  }
  const mark = `document.documentElement.setAttribute("data-gb-${TOKEN}","1");`;

  // Messages from page-world code (userscript GM API and devtools hooks)
  window.addEventListener("message", (ev) => {
    const d = ev.data;
    if (ev.source !== window || !d || d.__gb !== TOKEN || d.dir !== "toContent") return;
    switch (d.kind) {
      case "console": post({ type: "console", level: d.level, text: d.text, t: Date.now() }); break;
      case "evalResult": post({ type: "evalResult", id: d.id, ok: d.ok, text: d.text }); break;
      case "gmset": browser.runtime.sendMessage({ type: "gmset", scriptId: d.scriptId, key: d.key, value: d.value, remove: d.remove }); break;
      case "gmxhr":
        browser.runtime.sendMessage({ type: "xhr", url: d.url, method: d.method, headers: d.headers, data: d.data, anonymous: d.anonymous })
          .then((r) => window.postMessage({ __gb: TOKEN, dir: "toPage", kind: "gmxhrResult", reqId: d.reqId, result: r }, "*"));
        break;
      case "gmapp": post({ type: "gm", action: d.action, args: d.args, scriptId: d.scriptId }); break;
    }
  });

  function gmShim(script, values) {
    const meta = JSON.stringify(script.meta);
    return `(function(){
  const __T=${JSON.stringify(TOKEN)}, __id=${JSON.stringify(script.id)};
  const __vals=${JSON.stringify(values || {})};
  const __send=(o)=>window.postMessage(Object.assign({__gb:__T,dir:"toContent",scriptId:__id},o),"*");
  let __xhrN=0; const __xhrCb={};
  window.addEventListener("message",(e)=>{const d=e.data;if(e.source!==window||!d||d.__gb!==__T||d.dir!=="toPage"||d.kind!=="gmxhrResult")return;const cb=__xhrCb[d.reqId];if(!cb)return;delete __xhrCb[d.reqId];const r=d.result||{};if(r.error){cb.onerror&&cb.onerror(r);}else{r.readyState=4;r.response=r.responseText;cb.onload&&cb.onload(r);}cb.onloadend&&cb.onloadend(r);});
  const GM_info={script:${meta},scriptHandler:"Gecko Browser",version:"1.0"};
  const GM_getValue=(k,d)=>(k in __vals?__vals[k]:d);
  const GM_setValue=(k,v)=>{__vals[k]=v;__send({kind:"gmset",key:k,value:v});};
  const GM_deleteValue=(k)=>{delete __vals[k];__send({kind:"gmset",key:k,remove:true});};
  const GM_listValues=()=>Object.keys(__vals);
  const GM_addStyle=(css)=>{const s=document.createElement("style");s.textContent=css;(document.head||document.documentElement).appendChild(s);return s;};
  const GM_openInTab=(url)=>__send({kind:"gmapp",action:"openInTab",args:[String(url)]});
  const GM_notification=(t,title)=>{const o=typeof t==="object"?t:{text:t,title:title};__send({kind:"gmapp",action:"notification",args:[String(o.title||""),String(o.text||"")]});};
  const GM_setClipboard=(text)=>__send({kind:"gmapp",action:"clipboard",args:[String(text)]});
  const GM_xmlhttpRequest=(o)=>{const id=++__xhrN;__xhrCb[id]=o;__send({kind:"gmxhr",reqId:id,url:o.url,method:o.method,headers:o.headers,data:o.data,anonymous:o.anonymous});return{abort(){delete __xhrCb[id];}};};
  const GM={info:GM_info,getValue:async(k,d)=>GM_getValue(k,d),setValue:async(k,v)=>GM_setValue(k,v),deleteValue:async(k)=>GM_deleteValue(k),listValues:async()=>GM_listValues(),addStyle:GM_addStyle,openInTab:GM_openInTab,notification:GM_notification,setClipboard:GM_setClipboard,xmlHttpRequest:(o)=>new Promise((res,rej)=>GM_xmlhttpRequest(Object.assign({},o,{onload:(r)=>{o.onload&&o.onload(r);res(r);},onerror:(r)=>{o.onerror&&o.onerror(r);rej(r);}})))};
  const unsafeWindow=window;
  try {
${script.code}
  } catch (e) { console.error("[userscript " + GM_info.script.name + "]", e); }
})();`;
  }

  function runScript(script) {
    const go = () => browser.runtime.sendMessage({ type: "gmget", scriptId: script.id }).then((vals) => inject(mark + gmShim(script, vals)));
    if (script.runAt === "document-start") go();
    else if (script.runAt === "document-end") {
      if (document.readyState !== "loading") go(); else document.addEventListener("DOMContentLoaded", go, { once: true });
    } else {
      if (document.readyState === "complete") go(); else window.addEventListener("load", go, { once: true });
    }
  }

  // ---------- developer tools hooks ----------
  function installConsoleHook() {
    inject(mark + `(function(){const T=${JSON.stringify(TOKEN)};
      const fmt=(a)=>a.map(x=>{try{return typeof x==="string"?x:(x instanceof Error?x.stack||String(x):JSON.stringify(x));}catch(e){return String(x);}}).join(" ").slice(0,4000);
      ["log","info","warn","error","debug"].forEach(l=>{const o=console[l];console[l]=function(...a){try{window.postMessage({__gb:T,dir:"toContent",kind:"console",level:l,text:fmt(a)},"*");}catch(e){}return o.apply(this,a);};});
      window.addEventListener("error",(e)=>window.postMessage({__gb:T,dir:"toContent",kind:"console",level:"error",text:(e.message||"Error")+" @ "+(e.filename||"")+":"+(e.lineno||"")},"*"));
      window.addEventListener("unhandledrejection",(e)=>window.postMessage({__gb:T,dir:"toContent",kind:"console",level:"error",text:"Unhandled promise rejection: "+String(e.reason)},"*"));
    })();`);
  }

  function evalInPage(id, code) {
    inject(mark + `(function(){const T=${JSON.stringify(TOKEN)};
      const send=(ok,v)=>{let t;try{t=typeof v==="string"?v:JSON.stringify(v,null,1);}catch(e){t=String(v);}if(t===undefined)t="undefined";window.postMessage({__gb:T,dir:"toContent",kind:"evalResult",id:${JSON.stringify(id)},ok:ok,text:String(t).slice(0,20000)},"*");};
      try{const r=(0,eval)(${JSON.stringify(code)});if(r&&typeof r.then==="function"){r.then(v=>send(true,v),e=>send(false,String(e)));}else send(true,r);}catch(e){send(false,String(e&&e.stack||e));}
    })();`);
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
    return {
      ttfb: n ? Math.round(n.responseStart) : null,
      domContentLoaded: n ? Math.round(n.domContentLoadedEventEnd) : null,
      load: n ? Math.round(n.loadEventEnd) : null,
      transferKb: Math.round(res.reduce((a, r) => a + (r.transferSize || 0), 0) / 1024),
      resources: res.length,
      domNodes: document.getElementsByTagName("*").length,
    };
  }

  function applyZoom(z) {
    document.documentElement.style.zoom = (z && z !== 1) ? String(z) : "";
  }

  port.onMessage.addListener((m) => {
    switch (m.type) {
      case "page":
        if (m.devtools) installConsoleHook();
        (m.scripts || []).forEach(runScript);
        if (m.zoom) { if (document.documentElement) applyZoom(m.zoom); else document.addEventListener("DOMContentLoaded", () => applyZoom(m.zoom), { once: true }); }
        break;
      case "zoom": applyZoom(m.value); break;
      case "eval": evalInPage(m.id, m.code); break;
      case "consoleHook": installConsoleHook(); break;
      case "dom": post({ type: "dom", id: m.id, tree: domTree(document.documentElement, 0, { n: 3000 }) }); break;
      case "storage": post({ type: "storage", id: m.id, data: storageDump() }); break;
      case "perf": post({ type: "perf", id: m.id, data: perf() }); break;
      case "scrollTo": window.scrollTo(m.x || 0, m.y || 0); break;
      case "keyboard":
        // Desktop navigator: send a key to the focused element / page.
        document.activeElement && document.activeElement.dispatchEvent(new KeyboardEvent("keydown", { key: m.key, bubbles: true }));
        break;
    }
  });

  post({ type: "page", url: location.href });
})();
