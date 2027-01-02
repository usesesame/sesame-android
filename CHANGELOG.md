# Changelog

Every released version has a section here. The release workflow puts the section that matches the tag into the draft GitHub release, and it stops when the section is missing.

## 0.3.0

Sesame on the phone can now open and sync a vault that holds passkeys made with Sesame 0.10.0 on the desktop. Older versions cannot open such a vault and stop syncing until you update.

- See the passkeys you made on the desktop. They stay on the login when you edit it on the phone.
- After this update, enter your master password once, or use your recovery kit if you forgot it. If Settings offers fingerprint or face unlock, you can turn it back on. The phone's PIN, pattern or password no longer opens the vault.

## 0.1.0

This is the first release of Sesame for Android. It runs on Android 11 or newer and reads and writes the same vault format as Sesame 0.6.0 and later on the desktop.

- Create a vault on the phone with a master password and a recovery kit, or restore one from a Sesame backup file.
- Keep logins, cards, identities, secure notes, Wi-Fi networks, SSH keys, software licences, documents with attachments and custom records, and sort them with folders, tags and favourites.
- Search the vault, generate passwords, show one-time codes and check your passwords offline for weak, reused and old ones.
- Fill logins in other apps through Android Autofill.
- Unlock with the master password, a fingerprint or your face.
- Sync with Sesame 0.7.0 or later on the desktop through the Sesame Sync service or your own Sesame server. Sync is off until you turn it on, and the server receives the vault only in encrypted form.
- Make encrypted backups, keep deleted items in the trash for 30 days and look at earlier versions of an item.

### Before you install

- Sesame for Android cannot create passkeys or sign in with them yet. Use the desktop app and the browser extension for that.
- PC link is in the app, but no desktop release supports it yet.
- A backup made by a desktop older than 0.6.0 opens, and the phone moves it to the new format the first time it unlocks it. Desktop 0.5 cannot open the file after that.
- Android shares logins between pages of one site on different ports, because Android Autofill does not report the port.
- Sesame fills websites only in browsers it recognises, such as Chrome, Firefox, Edge, Brave and Samsung Internet.
