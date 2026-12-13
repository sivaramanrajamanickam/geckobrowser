// ==UserScript==
// @name         Dark everywhere
// @namespace    https://github.com/sivaramanrajamanickam/geckobrowser
// @version      1.0.0
// @description  Gives bright websites a gentle dark look. Skips sites that are already dark.
// @author       Gecko Browser
// @match        *://*/*
// @run-at       document-end
// @grant        GM_addStyle
// @grant        GM_getValue
// @grant        GM_setValue
// ==/UserScript==

(function () {
  'use strict';
  const off = GM_getValue('off:' + location.hostname, false);
  if (off) return;
  // Measure the page background; leave already-dark sites alone.
  const bg = getComputedStyle(document.body || document.documentElement).backgroundColor;
  const rgb = (bg.match(/\d+/g) || [255, 255, 255]).map(Number);
  const luminance = (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]) / 255;
  if (bg !== 'rgba(0, 0, 0, 0)' && luminance < 0.4) return;
  GM_addStyle(`
    html { filter: invert(0.9) hue-rotate(180deg) !important; background: #fff !important; }
    img, video, picture, canvas, svg image, [style*="background-image"] { filter: invert(1) hue-rotate(180deg) !important; }
  `);
})();
