# Gecko Browser

**Browse everything. Keep only what matters. Restore whenever needed.**

An Android browser built on Mozilla GeckoView that is designed for people who keep many tabs open on a
low-memory phone. Tabs move through three states automatically:

| State | What is kept | Memory |
|---|---|---|
| **Live** | the running page | full |
| **Sleeping** | page state, scroll position, history | ~0 |
| **Archived** | link, title, compressed WebP picture, searchable page text, optional offline PDF | ~0 (a few KB on disk) |

## Features

* Tabs: live / sleeping / archived lifecycle with protection for pinned, protected, boosted, audio,
  downloading and form tabs; groups; six workspaces with optional cookie isolation; duplicate detection
  and merge; recently closed; crash recovery and restore banner.
* Searchable personal web archive (titles, links and full page text) plus **saved copies** in four
  formats: reader copy, full offline page (opened with scripts off), full-page picture and PDF; tags,
  favourites, language, ZIP export/import.
* Shield: EasyList, EasyPrivacy, Peter Lowe, URLhaus, Fanboy lists + custom rules, cosmetic filtering,
  per-site toggle, blocked log; Gecko strict tracking protection, HTTPS-only, Global Privacy Control,
  tracking-parameter stripping, Safe Browsing.
* Password vault: AES-256-GCM, Argon2id master key, fingerprint unlock via Android Keystore, autofill in
  the browser **and in other apps (Android Autofill service)**, offline recovery key, wrong-password
  lockout, strength meter, generator, reused/duplicate checks, encrypted backup, CSV import/export.
* Add-ons: Firefox extensions (signed .xpi) with a pre-install compatibility check and an emergency
  off switch; userscripts in every frame from document start with `@require`/`@resource` (after your
  consent), `GM_download`, menu commands and `@connect` checks; and a **personal market** installed from
  your own GitHub repository ([builder's guide](docs/BUILDING_ADDONS.md)).
* Desktop mode with a floating Touch Navigator (scroll, zoom, keyboard, back/forward/reload) and a
  virtual mouse pointer; configurable keyboard shortcuts.
* Dev tools: console with JavaScript evaluation, network log, element tree, storage, performance,
  page source, remote debugging.
* Task manager with measured per-process memory and CPU, estimated per-tab memory, tab priorities
  (Critical/High/Normal/Low), battery-aware sleeping, performance profiles.
* Privacy: DNS over HTTPS, fingerprinting protection, private tabs with an honest explanation.
* Storage dashboard with quotas and automatic cleanup; NUCLEAR CLEAR (standard and complete reset).
* Import/export: bookmarks HTML/JSON/CSV from every major browser, link lists, encrypted session
  packages, QR codes.
* Downloads in the background with Wi-Fi-only or Wi-Fi + mobile data, resume detection, auto-retry and
  SHA-256 file check.
* Reader view with read-aloud, find in page, site permissions, history,
  bookmarks with folders/tags/reading list/quick access.

## Build

Builds run in GitHub Actions (`.github/workflows/build.yml`) and upload two APKs:
`app-arm64-v8a-release.apk` (most phones) and `app-armeabi-v7a-release.apk` (older 32-bit phones).

Local build: JDK 17, Android SDK with platform 37, then `./gradlew :core:test :app:assembleRelease`.

## Docs

* [User guide](docs/USER_GUIDE.md)
* [Building add-ons and the market](docs/BUILDING_ADDONS.md)
* [Architecture](docs/ARCHITECTURE.md)
* [Security](docs/SECURITY.md)
* [Compatibility report (what works, what improved, what can't be done)](docs/COMPATIBILITY_REPORT.md)
* [Export formats](docs/EXPORT_SCHEMA.md)
* [Known limitations](docs/KNOWN_LIMITATIONS.md)
* [Maintenance and GeckoView updates](docs/MAINTENANCE.md)
* [Third-party licences](docs/THIRD_PARTY_LICENSES.md)
