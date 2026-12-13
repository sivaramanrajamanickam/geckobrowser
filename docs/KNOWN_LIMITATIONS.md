# Known limitations

Honest limits of this build. Nothing in the app pretends to do what is listed here.
See docs/COMPATIBILITY_REPORT.md for the full feature-by-feature matrix.

## Engine
* The engine is **GeckoView (Firefox)** and stays that way. Sites that only test in Chrome may differ.
* Chrome Web Store extensions (.crx) cannot be installed. The browser recognises them and says so.

## Extensions
* Release GeckoView installs only Mozilla-signed `.xpi` files. Self-signing ("unlisted") is free.
* Unavailable on Android: bookmarks API, sidebars, DevTools panels, native messaging, multi-window.
  `downloads`, `history` and context menus are partial. The pre-install check lists these per extension.

## Tabs, memory and battery
* No app on Android can give a single tab a fixed amount of RAM or CPU. Priorities change **when** tabs
  sleep and **which** sleep first.
* Gecko shares content processes between tabs, so per-tab memory is an estimate; the task manager labels
  measured (per process) and estimated (per tab) numbers.
* A sleeping tab restores from saved session state. Pages that keep state only in memory reload.

## Saved copies
* Full-page copies don't include video/audio, and content that only appears after you interact with the
  page is saved as it was shown. Single resources over 4 MB (30 MB per page) stay online-only.
* Full-page pictures are refused on extremely long pages on low-memory phones; use the full-page copy.
* Pictures and PDFs are searchable through the page text saved with them; there is no OCR.

## Userscripts
* `GM_cookie` is intentionally not provided.
* Values changed on one tab reach other open tabs on their next page load.
* On pages whose security policy blocks page scripts, scripts run in the isolated world (page variables
  via `unsafeWindow`).

## Passwords and autofill
* If both the master password and the recovery key are lost, the vault cannot be opened by anyone.
* Some apps draw their own login fields that Android Autofill can't see; no autofill service can fill those.
* Apps are offered logins only after you link them yourself.

## Downloads
* Servers that don't support HTTP ranges can't resume; the browser tells you and restarts the file.
* Android 15 limits background data-sync services to about 6 hours a day.
* If Android refuses to start the background service (app already in background on Android 12+), the
  download continues while the app process lives and resumes later.

## Privacy
* Private tabs and protections don't hide your browsing from your internet provider, employer or school
  network, or sites you sign in to.
* Full fingerprinting protection can make some sites look or behave differently.

## Desktop mode
* The virtual mouse sends real mouse events; drag/select mode holds the button while you move. Dragging
  files between apps is not possible.
