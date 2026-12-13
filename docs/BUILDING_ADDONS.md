# Building add-ons for Gecko Browser

This guide is for anyone (a person or an AI agent) who wants to make an add-on for Gecko Browser and
publish it in a personal **market** that the browser installs from. It is written so that an agent
can follow it end to end without asking questions.

Gecko Browser runs on Mozilla's **GeckoView** engine (Firefox for Android's engine). It supports two
kinds of add-ons:

| Kind | File | Best for | Needs signing? |
|---|---|---|---|
| **Userscript** | `name.user.js` | Changing how pages look or behave, small helpers | No |
| **Extension** (WebExtension) | `name.xpi` | Toolbar buttons, popups, background logic, blocking requests | **Yes, by Mozilla** (free) |

If a userscript can do the job, make a userscript. It installs instantly, needs no signing and is easy
to update.

---

## 1. Userscripts

### 1.1 Required header

Every userscript starts with a metadata block. The browser **refuses** a script without `@name` and at
least one `@match` (or `@include`).

```js
// ==UserScript==
// @name         Short human name            (required)
// @namespace    https://github.com/you      (recommended: makes the id unique)
// @version      1.0.0                        (required for updates: semantic version)
// @description  One sentence on what it does
// @author       Your name
// @match        https://example.com/*        (required: one or more)
// @exclude-match https://example.com/admin/*
// @run-at       document-idle                (document-start | document-end | document-idle)
// @grant        GM_addStyle                  (list every GM API you use, or "none")
// @updateURL    https://raw.githubusercontent.com/you/repo/main/market/scripts/name.user.js
// @downloadURL  https://raw.githubusercontent.com/you/repo/main/market/scripts/name.user.js
// @noframes                                   (optional: top frame only)
// ==/UserScript==
```

Header keys the browser reads: `@name`, `@namespace`, `@version`, `@description`, `@author`, `@match`,
`@include`, `@exclude`, `@exclude-match`, `@run-at`, `@grant`, `@updateURL`, `@downloadURL`, `@icon`,
`@noframes`, `@inject-into`. Unknown keys are ignored.

### 1.2 `@match` patterns

Standard WebExtension match patterns: `scheme://host/path`.

* `*://*/*` every http and https page
* `https://*.example.com/*` example.com and all its subdomains
* `https://example.com/news/*` only that section
* `<all_urls>` same as `*://*/*`

`@include` / `@exclude` accept simple globs (`*` wildcard) for older scripts. Prefer `@match`.

### 1.3 Supported APIs (`@grant`)

| API | Notes |
|---|---|
| `GM_addStyle(css)` / `GM.addStyle` | Adds a `<style>` element; returns it |
| `GM_getValue(key, default)` / `GM.getValue` | Values are stored per script, survive restarts |
| `GM_setValue(key, value)` / `GM.setValue` | JSON-serialisable values |
| `GM_deleteValue(key)` / `GM.deleteValue` | |
| `GM_listValues()` / `GM.listValues` | |
| `GM_xmlhttpRequest(details)` / `GM.xmlHttpRequest` | Cross-origin requests. `details`: `url, method, headers, data, anonymous, onload, onerror, onloadend`. Response has `status, responseText, response, finalUrl, responseHeaders` |
| `GM_openInTab(url)` / `GM.openInTab` | Opens a new tab in the browser |
| `GM_notification(text, title)` / `GM.notification` | Android notification |
| `GM_setClipboard(text)` / `GM.setClipboard` | |
| `GM_info` / `GM.info` | `{ script: { name, version, namespace, description, ... }, scriptHandler: "Gecko Browser", version, injectInto }` |
| `GM_download(url, name)` / `GM.download({url, name})` | Hands the file to the browser's download manager (same Wi-Fi/mobile-data rules, notifications, resume) |
| `GM_registerMenuCommand(caption, fn)` / `GM.registerMenuCommand` | Adds a command to **Menu > Scripts** for the current page; returns an id |
| `GM_unregisterMenuCommand(id)` | |
| `GM_getResourceText(name)` | Text of a `@resource` file (CSS, JSON, HTML, text, SVG) |
| `GM_getResourceURL(name)` / `GM.getResourceUrl` | `data:` URL of a `@resource` file (images, fonts) |
| `unsafeWindow` | The page's `window` (in the isolated world it is the page's real window via Firefox X-rays) |

Not provided, on purpose: **`GM_cookie`** (exposing the browser's cookies to scripts is too risky).

Extra header keys:

| Key | Meaning |
|---|---|
| `@require https://…/lib.js` | Library run before your code. Downloaded **once at install, only after the person agrees** (they see the list of URLs). Cached on the phone; never fetched again until the script is updated. `https://` only, 5 MB max. Add `#sha256=<64 hex>` to pin the exact file: a mismatch blocks installation. |
| `@resource name https://…/file` | File for `GM_getResourceText/URL`. Same rules as `@require`. |
| `@connect host` | Hosts `GM_xmlhttpRequest` may contact besides the page's own site. Use `self`, `localhost`, a domain (covers subdomains) or `*` (any; avoid). Requests elsewhere fail with `onerror` and the message `Blocked: this script has no // @connect host`. |
| `@inject-into content` | Run in the isolated content-script world instead of the page world (immune to page CSP; page variables via `unsafeWindow`). |
| `@noframes` | Run only in the top page, not inside iframes. |

### 1.4 How scripts run (important for correctness)

* Scripts are registered with the engine (`contentScripts.register`), so they are injected at
  **document start in every matching frame** (top page and iframes, unless `@noframes`), on every
  navigation, including pages opened in the background.
* `@run-at document-start` runs before the page's own scripts. `document-end` runs at `DOMContentLoaded`;
  `document-idle` (default) runs after `load`.
* By default scripts run **in the page's own JavaScript world**, so `window`, page variables and page
  functions are visible. If a site's Content-Security-Policy forbids that, the script automatically
  runs in the isolated world instead (a warning appears in **Dev tools > Console**); page variables are
  then reachable through `unsafeWindow`.
* `GM_getValue` is synchronous and always up to date for the current page; values written on another
  tab become visible on that tab's next page load.
* Single-page apps (YouTube, Twitter/X, Gmail...) change content without page loads. Watch for changes:

  ```js
  new MutationObserver(() => apply()).observe(document.documentElement, { childList: true, subtree: true });
  ```
* Errors are caught and printed to the page console as `[userscript <name>] ...` (visible in
  **Menu > Dev tools > Console**).
* The person can turn any script off for one site (**Menu > Scripts**), turn all scripts off
  (**Settings > Developer**), and choose whether scripts run in private tabs (off by default).
* Keep scripts small and fast: they run on every matching page load on a low-memory phone.

### 1.5 Checklist for a good userscript

1. Header complete: `@name`, `@namespace`, `@version`, `@description`, precise `@match`.
2. `@grant` lists exactly the APIs used (or `none`).
3. Narrow `@match` as much as possible. `*://*/*` only for truly global tools.
4. Prefer bundling code into the file. If you use `@require`/`@resource`, pin each with `#sha256=`.
   Never load remote code at run time (`eval` of fetched text).
5. Works when run twice (idempotent): check before adding elements (`if (document.getElementById(...)) return;`).
6. Handles SPA navigation if the site is an app.
7. Bump `@version` on every change, otherwise devices won't update.

---

## 2. Extensions (.xpi)

### 2.1 Format

A Firefox WebExtension: a ZIP with `manifest.json` at its root, renamed to `.xpi`. Use **Manifest V2 or
V3** as supported by Firefox for Android. Minimal `manifest.json`:

```json
{
  "manifest_version": 2,
  "name": "My Helper",
  "version": "1.0.0",
  "description": "What it does",
  "browser_specific_settings": {
    "gecko": { "id": "my-helper@yourname.example", "strict_min_version": "128.0" },
    "gecko_android": { "strict_min_version": "128.0" }
  },
  "permissions": ["storage", "activeTab"],
  "content_scripts": [{ "matches": ["https://example.com/*"], "js": ["content.js"] }],
  "browser_action": { "default_title": "My Helper", "default_popup": "popup.html" }
}
```

Rules:
* `browser_specific_settings.gecko.id` is **required** (an email-like id you own). Updates are matched by it.
* Include `gecko_android` so Mozilla's tools treat it as Android-compatible.
* Use only APIs available on Firefox for Android. Check MDN "Browser compatibility" tables for the
  **Firefox for Android** column.

### 2.2 What works and what doesn't

| Works | Partial | Not available on Android |
|---|---|---|
| content scripts, `storage`, `runtime` messaging, `tabs` (basic), `webRequest` + blocking, `browserAction` popup (opens as a sheet), `alarms`, `notifications`, `i18n`, `cookies`, `declarativeNetRequest` | `downloads`, `history` | `bookmarks`, `sidebarAction`, `devtools` panels, `nativeMessaging`, `windows` (multi-window), keyboard `commands` |

The browser shows an honest compatibility note on every installed extension.

### 2.3 Signing (required)

Release builds of GeckoView only install extensions **signed by Mozilla**. Signing is free and can be
done without publishing the add-on publicly ("unlisted"):

1. Create a free account at addons.mozilla.org and generate API credentials (Tools > Manage API Keys).
2. Install the tool: `npm install --global web-ext`
3. From the extension folder: `web-ext lint` then
   `web-ext sign --channel=unlisted --api-key=$AMO_JWT_ISSUER --api-secret=$AMO_JWT_SECRET`
4. The signed `.xpi` appears in `web-ext-artifacts/`. Put it in your market repository.

Never commit the API key or secret to a repository. Use GitHub Actions secrets if you automate it.

---

## 3. Your personal market

The market is just a folder in a GitHub repository (or any HTTPS host):

```
your-repo/
└── market/
    ├── catalog.json
    ├── scripts/
    │   └── my-script.user.js
    └── extensions/
        └── my-helper-1.0.0.xpi
```

In the browser: **Menu > Add-ons > My market > +**, then type `github.com/you/your-repo`.
The browser reads `https://raw.githubusercontent.com/you/your-repo/main/market/catalog.json`.
For another branch use `github.com/you/your-repo/tree/branch-name`. A direct `https://.../catalog.json`
address also works.

### 3.1 `catalog.json` format (version 1)

```json
{
  "format": "geckobrowser-market",
  "version": 1,
  "name": "My add-ons",
  "updated": "2026-12-13",
  "items": [
    {
      "id": "dark-everywhere",
      "type": "userscript",
      "name": "Dark everywhere",
      "version": "1.0.0",
      "summary": "Gentle dark look for bright websites",
      "description": "Longer text shown on the detail sheet.",
      "author": "You",
      "url": "scripts/dark-everywhere.user.js",
      "sha256": "64 lowercase hex characters of the file's SHA-256",
      "matches": ["*://*/*"],
      "permissions": [],
      "tags": ["theme"],
      "homepage": "https://github.com/you/your-repo",
      "changelog": "What changed in this version."
    }
  ]
}
```

| Field | Required | Rules |
|---|---|---|
| `format` | yes | exactly `"geckobrowser-market"` |
| `version` | yes | `1` |
| `name` | yes | shown as the source name |
| `items[].id` | yes | `^[a-z0-9][a-z0-9._-]{1,63}$`, unique, never changes between versions |
| `items[].type` | yes | `"userscript"` or `"extension"` |
| `items[].name` | yes | |
| `items[].version` | yes | must match the file's `@version` / manifest `version`; higher = update offered |
| `items[].url` | yes | `.user.js` for userscripts, `.xpi` for extensions. Relative paths resolve against `catalog.json` |
| `items[].sha256` | recommended | the browser refuses a userscript whose content doesn't match |
| `summary`, `description`, `author`, `icon`, `matches`, `permissions`, `tags`, `homepage`, `changelog`, `minBrowserVersion` | no | display only |

Compute the checksum: `sha256sum market/scripts/my-script.user.js` (Linux/macOS) or
`Get-FileHash -Algorithm SHA256` (Windows; lowercase the result).

### 3.2 Updating an add-on

1. Change the file and bump its `@version` (or manifest `version`).
2. Update `version`, `sha256` and `changelog` for that item in `catalog.json`.
3. Commit and push. The browser shows **Update** next to the item; userscripts also update in the
   background every few hours via `@updateURL`/`@downloadURL`.

---

## 4. Instructions for AI agents

Copy this section into the prompt of any coding agent that builds an add-on for you.

> You are building an add-on for **Gecko Browser**, an Android browser on GeckoView (Firefox engine).
> Follow docs/BUILDING_ADDONS.md in github.com/sivaramanrajamanickam/geckobrowser exactly.
>
> 1. Prefer a **userscript** (`market/scripts/<id>.user.js`). Only make an extension if it needs a
>    toolbar popup, background logic or request blocking that a userscript cannot do.
> 2. Userscript: full header (`@name`, `@namespace`, `@version` semver, `@description`, `@author`,
>    narrow `@match`, `@run-at`, `@grant` listing only supported APIs from section 1.3, `@connect` for every
>    host GM_xmlhttpRequest talks to). Avoid `@require`/`@resource`; if unavoidable, pin each with
>    `#sha256=`. Never use GM_cookie or load remote code at run time. Wrap in an IIFE with `'use strict'`.
>    Make it idempotent and handle single-page-app navigation with a MutationObserver when relevant.
>    Assume a small, low-memory phone screen.
> 3. Extension: `manifest.json` with `browser_specific_settings.gecko.id` and `gecko_android`, only
>    Android-supported APIs (section 2.2). Produce the source folder and the exact `web-ext sign
>    --channel=unlisted` command; never invent or commit API keys.
> 4. Add or update the item in `market/catalog.json` (section 3.1): stable `id`, `version` equal to the
>    file's version, relative `url`, correct lowercase `sha256` of the final file, short `summary`,
>    `changelog`.
> 5. Validate: the catalog is valid JSON with `"format": "geckobrowser-market"` and `"version": 1`; every
>    id matches `^[a-z0-9][a-z0-9._-]{1,63}$`; every userscript URL ends in `.user.js`, every extension URL
>    ends in `.xpi`.
> 6. Explain in one paragraph what the add-on does, which sites it runs on, and how to test it
>    (Menu > Add-ons > My market > refresh > Install, then open a matching page; errors appear in
>    Menu > Dev tools > Console).

---

## 5. Testing on the phone

1. Push your changes to GitHub.
2. Browser: **Menu > Add-ons > My market**, tap refresh, then **Install** or **Update**.
3. Open a matching page. To debug, **Menu > Dev tools > Console** shows `console.log` output and
   script errors; the **Elements** and **Storage** tabs help inspect the page.
4. Quick edits without GitHub: **Add-ons > Userscripts > Edit** opens the built-in editor; saving
   keeps the previous version so **Previous version** can roll back.

## 6. Security rules the browser enforces

* Only `https://` sources for catalogs, scripts and extensions.
* Userscripts with a `sha256` in the catalog are rejected if the file changed.
* Extensions must be Mozilla-signed; the permission list is shown before installing.
* Private tabs run extensions only if you allowed it per extension.
* Userscript storage is per script; scripts cannot read your passwords or the vault.
* `@require` / `@resource` files are listed and downloaded only after the person agrees; updates that
  add new files ask again.
* `GM_xmlhttpRequest` only reaches the page's own site and the `@connect` hosts.
* Before an extension is installed the browser downloads it, reads its manifest and shows which
  permissions work, work partly or don't work on Android. Chrome `.crx` packages are recognised and
  explained, never "converted".
* **Settings > Add-ons > Turn off all add-ons** is an emergency switch; one tap turns them back on.
