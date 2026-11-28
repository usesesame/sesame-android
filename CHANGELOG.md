# Changelog

Every released version has a section here. The release workflow puts the section that matches the tag into the draft GitHub release, and it stops when the section is missing.

## 0.1.0

This is the first release of Sesame for Android. It runs on Android 11 or newer and reads and writes the same vault format as Sesame 0.6.0 on the desktop.

- Create a vault on the phone with a master password and a recovery kit, or restore one from a Sesame backup file.
- Keep logins, cards, identities, secure notes, Wi-Fi networks, SSH keys, software licences, documents with attachments and custom records, and sort them with folders, tags and favourites.
- Search the vault, generate passwords, show one-time codes and check your passwords offline for weak, reused and old ones.
- Fill logins in other apps through Android Autofill.
- Sync with Sesame 0.6.0 on the desktop through the Sesame Sync service or your own Sesame server. Sync is off until you turn it on, and the server receives the vault only in encrypted form.
- Fetch an encrypted copy of a desktop vault over the local network with PC link.
- Make encrypted backups, keep deleted items in the trash for 30 days and look at earlier versions of an item.

### Before you install

- Sesame for Android has no fingerprint or face unlock yet, so you unlock it with the master password.
- A backup made by a desktop older than 0.6.0 opens, and the phone moves it to the new format the first time it unlocks it. Desktop 0.5 cannot open the file after that.
- Android shares logins between pages of one site on different ports, because Android Autofill does not report the port.
- In a browser Sesame does not recognise, such as Firefox, Brave, Edge or Samsung Internet, Sesame cannot tell which site is open, so it lists every login and you pick the right one.
