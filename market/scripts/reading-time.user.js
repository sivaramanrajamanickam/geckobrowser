// ==UserScript==
// @name         Reading time badge
// @namespace    https://github.com/sivaramanrajamanickam/geckobrowser
// @version      1.0.0
// @description  Shows how long an article takes to read, in a small badge you can tap away.
// @author       Gecko Browser
// @match        *://*/*
// @exclude-match *://*.google.com/*
// @run-at       document-idle
// @grant        GM_addStyle
// ==/UserScript==

(function () {
  'use strict';
  const article = document.querySelector('article') || document.querySelector('main');
  if (!article) return;
  const words = (article.innerText || '').trim().split(/\s+/).length;
  if (words < 250) return;
  const minutes = Math.max(1, Math.round(words / 220));
  GM_addStyle(`#gb-readtime{position:fixed;right:12px;bottom:88px;z-index:2147483647;padding:8px 12px;border-radius:999px;
    background:#6C5CE7;color:#fff;font:600 13px system-ui,sans-serif;box-shadow:0 4px 14px rgba(0,0,0,.25)}`);
  const b = document.createElement('div');
  b.id = 'gb-readtime';
  b.textContent = minutes + ' min read';
  b.onclick = () => b.remove();
  document.body.appendChild(b);
})();
