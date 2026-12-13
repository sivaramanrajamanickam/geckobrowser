/* Shows a saved full-page copy. The copy is put in a sandboxed frame with scripts disabled,
   so nothing from the saved site can run or phone home. */
"use strict";
(async () => {
  const id = new URLSearchParams(location.search).get("id");
  const info = document.getElementById("info"), msg = document.getElementById("msg"), live = document.getElementById("live");
  const r = await browser.runtime.sendMessage({ type: "archiveGet", id }).catch((e) => ({ error: String(e) }));
  if (!r || r.error || !r.html) { info.textContent = ""; msg.textContent = (r && r.error) || "This saved copy could not be opened."; return; }
  document.title = r.title || "Saved page";
  info.textContent = (r.title || r.url || "") + (r.savedAt ? " · saved " + new Date(r.savedAt).toLocaleString() : "");
  live.href = r.url || "#";
  const f = document.createElement("iframe");
  // No allow-scripts: saved pages are inert. Links open normally in the browser.
  f.setAttribute("sandbox", "allow-popups allow-popups-to-escape-sandbox allow-top-navigation-by-user-activation");
  f.setAttribute("referrerpolicy", "no-referrer");
  f.srcdoc = r.html;
  document.body.appendChild(f);
})();
