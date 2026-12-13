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
