// ==UserScript==
// @name         Unstick headers
// @namespace    https://github.com/sivaramanrajamanickam/geckobrowser
// @version      1.0.0
// @description  Stops big sticky headers and footers from covering the page on small screens.
// @author       Gecko Browser
// @match        *://*/*
// @run-at       document-idle
// @grant        none
// ==/UserScript==

(function () {
  'use strict';
  const fix = () => {
    const vh = window.innerHeight;
    document.querySelectorAll('body *').forEach((el) => {
      const s = getComputedStyle(el);
      if ((s.position === 'fixed' || s.position === 'sticky') && el.offsetHeight > vh * 0.12 && el.offsetHeight < vh * 0.6) {
        el.style.setProperty('position', 'static', 'important');
      }
    });
  };
  fix();
  // Re-check once after late scripts add their bars.
  setTimeout(fix, 2500);
})();
