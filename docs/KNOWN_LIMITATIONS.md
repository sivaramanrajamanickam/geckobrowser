# Known limitations

These are honest limits of this build. Nothing in the app pretends to do what is listed here.

## Engine
* The engine is **GeckoView (Firefox)**, not Chromium. A full Chromium fork cannot be built on GitHub's
  free build machines (it needs ~100 GB of disk and many hours), so the original Chromium requirement
  was replaced by GeckoView with the owner's agreement. Sites that only test in Chrome may differ.
* Chrome Web Store extensions (.crx) cannot be installed. Firefox add-ons can.

## Extensions
* Release GeckoView installs only Mozilla-signed `.xpi` files. Self-signing ("unlisted") is free; see
  the builder's guide.
* Unavailable on Android: bookmarks API, sidebars, DevTools panels, native messaging, multi-window.
  `downloads` and `history` are partial.
* Extension popups open in a sheet, not a desktop-style dropdown.

## Tabs and memory
* Gecko shares content processes between tabs, so per-tab memory can't be measured exactly; the task
  manager shows memory per process.
* A sleeping tab restores from saved session state. Pages that keep state only in memory (some web apps,
  unsaved games) reload from the server.
* The archive picture is taken of the visible part of the page.

## Offline copies
* GeckoView has no MHTML export. Offline copies are **PDF + extracted text**. Videos, scripts and
  interactive parts do not work offline.

## Userscripts
* Scripts run in the page's JavaScript world. Very strict Content-Security-Policy headers can block them.
* `document-start` scripts are injected asynchronously and may run after the page's first inline script.
* `@require`, `@resource`, `GM_download`, `GM_registerMenuCommand`, `GM_cookie` are not supported.

## Privacy and data
* Private tabs do not hide you from your network provider or the sites you visit.
* Per-site text zoom uses CSS zoom; a few layouts may look slightly different at non-100% zoom.
* Page source in Dev tools is fetched again without your cookies.

## Passwords
* The vault fills logins inside Gecko Browser only. It is not an Android-wide autofill service.
* A forgotten master password cannot be recovered; the vault can only be deleted and recreated.

## Downloads
* Very long downloads may stop if Android closes the app in the background; they can be resumed when
  the server supports ranges.

## Desktop mode
* The virtual mouse sends real mouse events to Gecko. Hover menus work on most sites; drag-and-drop
  inside pages is limited.
