# Architecture

```
app/                      Android app (Kotlin, Jetpack Compose)
  engine/                 GeckoView integration
    Engine.kt             GeckoRuntime and runtime settings (privacy, HTTPS-only, tracking protection)
    TabManager.kt         tab lifecycle: live / sleeping / archived, sessions, restore, delegates
    Shield.kt + assets/shield/   built-in WebExtension: request blocking, cosmetic filters,
                                 userscript injection, dev tools bridge (native messaging "browser")
    Filters.kt            filter list download, compile, cache
    Snapshots.kt          PDF snapshots, page text extraction, full-text index (SQLite FTS4)
    ImageStore.kt         WebP thumbnails, SHA-256 dedup, reference counting, garbage collection
    Vault.kt              encrypted password vault + Gecko autocomplete storage
    Downloads.kt          downloads to MediaStore with pause/resume (HTTP Range)
    Addons.kt             extensions, userscripts, personal market
    Bridge.kt             import/export, encrypted session packages, QR
    DataManager.kt        storage report, quotas, NUCLEAR CLEAR
    Resources.kt          /proc based memory and CPU sampling
  data/                   Room database (28 tables) and settings (DataStore JSON)
  ui/                     Compose screens
core/                     Pure Kotlin logic with unit tests (no Android):
                          URL parsing, tab policy, image plans, filter engine, vault crypto,
                          import/export parsers, userscript metadata, market catalog
```

## Tab lifecycle
`TabPolicy.decide()` (core, unit tested) receives facts about every tab (age, pinned, protected,
boosted, media, download, form data, private) and settings, and returns actions. `TabManager` runs it
every minute, on memory pressure (`onTrimMemory`) and when the live-tab limit is exceeded.

Before a tab sleeps or is archived, its metadata, session state, picture and text are **persisted
first**; only then is the GeckoSession closed.

## Shield extension
Blocking runs inside Gecko as a built-in extension using `webRequest` blocking with rules compiled from
the filter lists (`FilterEngine`, core). The app talks to it via native messaging: rules/config to the
background script, per-page configuration (userscripts, zoom, dev tools) to content scripts.

## Storage
Images are content-addressed (`sha256.webp`) and reference counted, so the same picture is stored once.
Quotas evict least-recently-used, unprotected items first.
