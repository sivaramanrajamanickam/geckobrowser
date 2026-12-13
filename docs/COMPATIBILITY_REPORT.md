# Compatibility report and technical audit (v1.1)

Engine decision (permanent): **GeckoView**. No Chromium or WebView migration will be attempted.
This report lists, for each area, what v1.0 did, what v1.1 does, and what still can't be done and why.
"Tested" below means covered by automated tests (core module) and a successful CI build; on-device
testing on the owner's Oppo A71k (Android 13) is still pending for everything in this release.

## 1. Audit summary: limits found in v1.0

| Area | v1.0 limit | Real cause | v1.1 approach |
|---|---|---|---|
| Offline copies | PDF + text only | GeckoView has no MHTML export | Built our own capture through the built-in extension (DOM + inlined resources), a structured reader format, and full-page pictures |
| Archive picture | Visible part only | Used `capturePixels()` | `GeckoView.captureFullPage()` for saved pictures (thumbnails stay small on purpose) |
| Passwords in other apps | None | No Autofill service | Android `AutofillService` in a separate light process |
| Forgotten master password | Vault lost | No recovery path | Optional offline recovery key (no back door) |
| Brute force | Unlimited tries | No lockout | Escalating delay after 5 wrong tries, never wipes |
| Downloads in background | Could stop | No foreground service | `dataSync` foreground service with progress notification |
| Network choice | None | — | Wi-Fi only, or Wi-Fi and mobile data (default) |
| Userscripts timing | Async, top frame only | Injected from the page port | `contentScripts.register` at `document_start`, all frames |
| `@require` etc. | Unsupported | — | Cached after consent, optional SHA-256 pin |
| Extensions | Found out after install | — | Pre-install manifest check + emergency off switch |
| Tab memory control | Timing only | Android/Gecko share processes | Priorities change timing; battery-aware; honest labels |

## 2. Compatibility matrix

| Feature | Current (v1.0) | Improved (v1.1) | Remaining limitation |
|---|---|---|---|
| Rendering engine | GeckoView 162 | Same (permanent) | Chrome-only sites may differ |
| Offline: PDF | Yes | Yes, plus language and tags | Interactive parts don't work in PDF |
| Offline: reader copy | No | Headings, paragraphs, links, bold/italic, lists, quotes, code, tables as text, images (deduplicated by SHA-256) | Heuristic article detection; comments and widgets are skipped by design |
| Offline: full page | No | Single HTML file: CSS (incl. `@import`), images, fonts, background images inlined; scripts removed; viewed in a sandbox with scripts off | Resources over 4 MB each / 30 MB total stay online-only; video/audio not embedded; content that needs JavaScript to appear after load is captured as currently shown |
| Offline: full-page picture | Visible area | Whole page (split into parts above 8000 px) | Refused on very long pages to avoid running out of memory on small phones (use full page instead) |
| Archive search | Title + text | + tags, favourites, kind filters, language | OCR not added: saved copies keep real text, which is more accurate than OCR |
| Archive export/import | No | ZIP with `archive.json` + files, SHA-256 checked | — |
| Auto-capture on sleep | Picture or PDF | + reader copy option | Capturing costs a little battery per tab |
| Tab priorities | Pin / protect / boost | Critical / High / Normal / Low change sleep timing and order | Android and Gecko cannot give a tab a fixed share of RAM or CPU; we never claim that |
| Battery awareness | No | ≤20 % or Battery Saver: tabs sleep twice as soon, one fewer live tab | — |
| Unsaved form protection | Auto-sleep skipped | + confirmation before manual sleep/archive/close | Only detects text in form fields (engine API) |
| Memory figures | Per process | Same, labelled "estimated" per tab | Gecko shares processes between tabs |
| Downloads: background | In-app only | Foreground service + notification, "Pause all" | Android 15 limits `dataSync` services to about 6 h a day |
| Downloads: network | — | Wi-Fi only or Wi-Fi + mobile data, waits and resumes on network change, "download now with mobile data" per file | — |
| Downloads: resume | Range if server allows | Detects support (`Accept-Ranges`/206), tells you when resume is impossible and restarts cleanly | Servers that don't support ranges can't resume (no client can fix that) |
| Downloads: retry/verify | Manual | Auto-retry ×5 with backoff, size check, SHA-256 recorded, "Check file" | No publisher checksum to compare against unless the site provides one |
| Userscripts: matching | match/include/exclude | + exclude-match, regex include, per-site off switch | — |
| Userscripts: timing/frames | Async, top frame | `document_start` registration, all frames, `@noframes` | — |
| Userscripts: world | Page, CSP could block | Page, automatic isolated-world fallback, `@inject-into content` | In the isolated world page objects are reached via `unsafeWindow` (X-rays) |
| `@require` / `@resource` | No | Yes, after consent, cached, 5 MB, optional `#sha256=` | — |
| `GM_download` | No | Yes, via the browser's download manager | — |
| `GM_registerMenuCommand` | No | Yes, Menu > Scripts | — |
| `GM_xmlhttpRequest` | Any host | Page host + `@connect` list only | — |
| `GM_cookie` | No | No (deliberate) | Security: scripts never see browser cookies |
| Userscript import/export | No | JSON (`geckobrowser-userscripts` v1) or `.user.js` | Stored values are not exported |
| Extensions: install | Signed .xpi | + pre-install report (works / partly / doesn't / unknown), `.crx` recognised and explained | Unsigned extensions can't be installed in release GeckoView |
| Extensions: safety | Per-extension toggles | + emergency "turn off all add-ons" | — |
| Extensions: Chrome .crx | No | No (explained honestly) | Different format and APIs |
| Password vault | AES-256-GCM, Argon2id, Keystore biometrics | + recovery key, lockout, CSV import/export (typed confirmation), duplicate detection | A forgotten password **and** lost recovery key can't be recovered (no back door, by design) |
| Autofill in other apps | No | Android Autofill service: fingerprint/master check before every fill; browsers get only the shown site's logins; apps only after you link them; app signing checked; per-app block | Some apps use custom fields Android can't describe; those can't be filled by any autofill service |
| Dev tools | Console, network, elements, storage, perf, source | Same | Desktop-grade debugger: use USB remote debugging with desktop Firefox |
| Desktop controller | Navigator + pointer | + opacity, hide/show handle, horizontal scroll (buttons and two fingers), drag/select mode, touch-friendly mode | Native drag-and-drop between apps isn't available |
| Secure DNS | No | DoH off / with fallback / strict, 4 providers | — |
| Fingerprinting | Baseline | Baseline always + full protection (all tabs or private only) | Full protection can change how some sites look |
| Private browsing | Yes | Same, with an honest explanation | Doesn't hide activity from ISP, employer/school network or sites you sign in to |
| Migration | Bookmarks/history import, exports | + password CSV, archive ZIP, userscripts JSON; schema documented | Other browsers' internal databases are never read (Android sandbox) |

## 3. Architecture changes in v1.1

* `engine/Archiver` coordinates the four save kinds; `Snapshots` stores files by SHA-256 and keeps a
  reference table (`snapshot_assets`) so shared images are stored once and deleted only when unused.
* Shield extension v1.1.0: `content.js` gained `article`, `capture` and `pageSize` handlers and the
  userscript runtime; `background.js` registers userscripts, fetches resources for capture without CORS
  limits, merges menu commands across frames and serves saved pages to `viewer.html`.
* `autofill/` package: `GbAutofillService` (process `:autofill`, no engine start), `AutofillAuthActivity`,
  `AutofillLinks` (app → site links, app signature pinning).
* `engine/DownloadService` foreground service; `Downloads` watches connectivity.
* Core: `TabPriority` in `TabPolicy`, `ExtensionCompat`, `PasswordCsv`, `RecoveryKey`, userscript
  `@require/@resource/@connect` parsing.

## 4. Database migration

Room schema 1 → 2 is **additive only** (`ALTER TABLE … ADD COLUMN … DEFAULT …`): no table is rebuilt and
no data is removed. New columns: tab `favourite`, `priority`; snapshot `tags`, `favourite`, `language`;
userscript `requiresJson`, `resourcesJson`, `blockedDomains`; vault `recoverySalt`, `recoveryWrappedKey`,
`failedAttempts`, `lockedUntil`; download `rangeSupport`, `sha256`, `retries`, `waitingFor`.

## 5. Tests

Core unit tests (39) cover tab policy incl. priorities and battery, filters, URL tools, vault crypto,
userscript parsing incl. `@require/@resource/@connect` and integrity fragments, extension compatibility
classification, password CSV round-trips (quotes, commas, new lines, Firefox format) and recovery-key
formatting. Android UI and engine integration are verified by the CI build; device testing is pending.

## 6. Roadmap (next)

1. On-device test pass on Android 13 low-RAM phone; tune capture limits from real measurements.
2. Per-site "always save a reader copy" rule.
3. Archive quotas per kind with oldest-first cleanup suggestions.
4. Userscript value sync across open tabs without reload.
5. Optional Digital Asset Links check to suggest app ↔ site links automatically (still confirmed by you).
