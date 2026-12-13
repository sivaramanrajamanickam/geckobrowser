# Export formats

Everything Gecko Browser exports is plain, documented JSON or standard formats, so other tools (or AI
agents) can read it. Passwords and cookies are never exported without you choosing it explicitly.

| What | Where | Format |
|---|---|---|
| Bookmarks, history, open tabs, reading list | Menu > Import / export | Netscape bookmark HTML, CSV (`url,title`), JSON (`geckobrowser-bridge` v1), plain URL list |
| Saved copies (archive) | Saved copies > export | ZIP: `archive.json` + `files/<sha256>.<ext>` |
| Userscripts | Add-ons > Userscripts > export | JSON `geckobrowser-userscripts` v1 |
| Passwords (encrypted) | Passwords > Export encrypted backup | JSON sealed box: Argon2id + AES-256-GCM |
| Passwords (plain) | Passwords > Export passwords (CSV) | CSV `name,url,username,password,note` (Chrome-compatible). Needs typing EXPORT |

## `archive.json` (format `geckobrowser-archive`, version 1)

```json
{
  "format": "geckobrowser-archive", "version": 1, "exportedAt": 1765700000000,
  "items": [{
    "id": "uuid", "url": "https://…", "title": "…",
    "kind": "reader | html | image | pdf",
    "createdAt": 1765700000000, "tags": ["recipes"], "favourite": true,
    "language": "en", "protected": true, "text": "plain text used for search or null",
    "files": [{ "name": "files/<sha256>.json", "sha256": "<hex>", "main": true }]
  }]
}
```

* `main: true` marks the primary file (`.json` reader document, `.html`, first `.webp` part, `.pdf`).
  Other files are reader images or further picture parts, in order.
* Import checks every file's SHA-256 and skips copies already present.

### Reader document (`kind: "reader"`)

```json
{ "title": "", "url": "", "byline": "", "site": "", "lang": "", "published": "",
  "blocks": [
    { "t": "h", "l": 2, "text": "Heading" },
    { "t": "p", "text": "Paragraph", "links": [[start, end, "https://…"], [start, end, "!b"], [start, end, "!i"]] },
    { "t": "li", "n": 1, "text": "Numbered item (n = 0 for bullets)", "links": [] },
    { "t": "quote", "text": "…", "links": [] },
    { "t": "pre", "text": "code or table text" },
    { "t": "img", "src": "original URL", "alt": "", "caption": "", "asset": "<sha256>.<ext>" }
  ] }
```

## Userscripts export (format `geckobrowser-userscripts`, version 1)

```json
{ "format": "geckobrowser-userscripts", "version": 1, "exportedAt": 0,
  "scripts": [{ "name": "", "version": "", "enabled": true, "installedFrom": "https://… or null",
                "blockedDomains": ["example.com"], "source": "// ==UserScript== …" }] }
```

Importing asks before downloading any `@require`/`@resource` files.

## Sharing

Exports are written through Android's file picker, so you can save them to the phone, a USB drive or a
cloud app, or share them with the Android share sheet.
