# Security

## Password vault
* A random 256-bit data key encrypts every entry with **AES-256-GCM** (new random nonce per write).
* The data key is stored only wrapped:
  * with a key derived from the master password by **Argon2id** (32 MiB, 3 iterations, random salt),
  * optionally with an **Android Keystore** AES key that requires a strong biometric for each use.
* The master password is never stored. Decrypted entries exist only in memory while unlocked; the vault
  locks automatically after the chosen idle time.
* Copied secrets are marked sensitive (hidden from clipboard previews) and cleared automatically.
* Backups are sealed with AES-256-GCM using an Argon2id key from a separate backup password.

## Sessions and exports
* Session packages never contain cookies, tokens or passwords. They can be encrypted with a password.

## Network
* HTTPS-only mode on by default; Safe Browsing and URLhaus malware blocking; Global Privacy Control.
* Catalogs, userscripts and extensions are only fetched over HTTPS. Userscripts listed with a
  `sha256` are verified before installing.

## Clearing data
* NUCLEAR CLEAR clears Gecko's storage (cookies, caches, IndexedDB, service workers, permissions),
  tabs, archive, snapshots, history and lists. It asks for typed confirmation. Downloaded files are
  never deleted.

## Signing
* APKs are signed with the project's fixed key in `app/app-keystore.jks` so updates install over each
  other. This is a personal project key; use a private key kept outside the repository for public
  distribution.

## v1.1 additions

* **Recovery key** (optional): 160 random bits shown once as `XXXX-XXXX-…`. Only the vault's data key
  encrypted with an Argon2id key derived from it is stored. It is never uploaded and never stored in plain
  text. Creating a new one replaces the old one. There is no other way in: no back door.
* **Lockout**: after 5 wrong master passwords (or recovery keys) the vault waits 30 s, doubling up to 15
  minutes. It never deletes or resets anything by itself; deleting the vault is always a separate,
  confirmed choice.
* **Autofill service** runs in its own process without the browser engine. Every fill opens a screen that
  needs a fingerprint or the master password. Other browsers get only the logins of the website they
  report; apps get nothing until you link them, the link is pinned to the app's signing certificate, and
  you can unlink or block apps in Settings > Security > Autofill in other apps.
* **CSV export** is plain text; it requires typing EXPORT after a warning.
* **Userscripts**: extra code (`@require`) is downloaded only after you see and accept the list of URLs;
  optional SHA-256 pins; cross-site requests limited to `@connect` hosts; no cookie access.
* **Saved pages** are shown with scripts disabled (sandboxed frame + `script-src 'none'`), so a saved
  page can't run code or contact the internet when you open it.
