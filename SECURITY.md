# Security policy

Sesame for Android is not released yet and has not had an independent security
audit. If you find a way to read, change or leak vault data, please tell us
before anyone else.

## Reporting a vulnerability

**Do not open a public issue, discussion or pull request for a security
problem.** A public report reaches attackers before it reaches the people whose
passwords are at risk.

Open the repository's **Security** tab and choose **Report a vulnerability**. Only
the maintainers can see what you send.

If you can't use GitHub, open a request on the
[support page](https://usesesame.app/support) and ask for a security contact.
Leave the details out of that first message, because more people read it.

### What to include

- What an attacker gains, in one sentence.
- The version or commit, the phone and its Android version.
- The steps to reproduce it, in order.
- Whether it needs an unlocked vault, access to the phone or another app on it.

Never send a real vault, an export, a password, a recovery kit, a backup code or
an account token. Use made-up data. If you can only show the problem with real
data, say so and we will find a safe way.

### What happens next

- We acknowledge within 5 working days.
- We give an assessment and a rough timeline within 10 working days.
- We tell you when a fix ships and credit you unless you prefer otherwise.

If you have not heard back in that time, send a follow-up.

## Supported versions

There is no released version yet. Check a finding against the latest commit on
main.

## Scope

In scope:

- The vault on the phone: unlock, encryption, recovery, backups, imports,
  fingerprint and face unlock, locking and the clipboard.
- Autofill, such as filling the wrong app or website or showing a login to one
  that should not see it.
- Sync and PC link in this app.
- The release workflow and its signing steps.

Report problems in the shared vault code in
[sesame-desktop](https://github.com/usesesame/sesame-desktop) and problems in the
server in [sesame-server](https://github.com/usesesame/sesame-server). If a
finding crosses both, report it once and say so.

Out of scope:

- A rooted phone, a changed operating system or malware that already controls the
  phone.
- Missing hardening with no demonstrated effect, and scanner output with no way
  to exploit it.
- Social engineering, physical attacks and denial of service through traffic
  volume.

## Safe harbour

We will not pursue or support legal action against research that:

- stays within the scope above,
- uses only your own accounts and test vaults,
- avoids accessing, changing or keeping anyone else's data,
- avoids degrading the service for others, and
- gives us reasonable time to ship a fix before you publish.

If you are unsure whether something is allowed, report it and ask.

## Known limits

- Anyone holding the phone while Sesame is unlocked can read what it shows.
  Showing and copying secrets pauses for the master password after 15 in a minute
  or 40 in 15 minutes. That slows someone down but does not stop them.
- Turning on fingerprint or face unlock stores a protected copy of the vault key
  on the phone. Anyone whose fingerprint or face the phone accepts can then open
  the vault.
- Sesame clears a copied secret after 30 seconds. A keyboard or another app that
  Android lets read the clipboard can keep it before that.
- Android does not tell Sesame which port a website uses, so logins are shared
  between ports of the same site.
- Sesame fills websites only in browsers on its list, checked by their signing
  certificate. It trusts those browsers to report the right website.
- Sync hides what is in the vault from the server. The server still sees your
  devices, the size of the vault and when it changes.
