# Maya Signing Key Guide

This guide explains Maya's private signing key in plain words. Only the owner creates and keeps this key. Never put the key or its password in the code, in chat, in an email, or in a screenshot.

## What the signing key is

Every Android app is stamped with a private signing key. Android checks that stamp before installing an update:

- If a new version has the **same** stamp, Android installs it cleanly over the old app and keeps your chats and settings.
- If a new version has a **different** stamp (or a test stamp), Android refuses to install it as an update.

## Warning for phones with today's test build

Today's test builds are signed with a public debug key built into the repo. Your first real release build will use your private signing key instead.

**Phones that have today's test build must uninstall Maya once before installing the first signed release. Uninstalling erases all chats and settings on that phone.** After that first signed install, future signed updates will keep chats and settings.

## What happens if the key is lost

If you lose both backups of the signing key and cannot recover the file or password:

- Nobody can install an update over the existing Maya app.
- Every user has to uninstall Maya (losing their chats) and install a fresh app signed with a brand-new key.

Changing the signing key later is not supported yet, so the backups matter.

## 1. Make a private folder outside the Maya project, then make the key there

Do this on your own Windows PC. Do **not** create the key inside the Maya project folder. If the file lands in the project, it is easier to copy, sync, or commit by mistake.

1. In File Explorer, make a new folder that is **not** inside the Maya project. A good place is your Documents folder, for example `C:\Users\YourName\Documents\Maya-key`.
2. You need Java installed (`keytool` comes with Java). Open PowerShell, then go to that private folder:
   ```powershell
   Set-Location $env:USERPROFILE\Documents\Maya-key
   ```
3. Run this command in that folder. It asks for your password as you type, so the password is **not** saved in your command history:

```text
keytool -genkeypair -v -keystore maya-release.jks -alias maya -keyalg RSA -keysize 4096 -validity 10000
```

What to enter when it asks:

1. **Enter keystore password:** choose a long, random password and store it in your password manager first. Typing is hidden.
2. **Re-enter new password:** type the same password again.
3. **What is your first and last name / organization / etc.:** enter Maya's publisher name (or your company name). You can press Enter on fields you want to leave blank.
4. **Is this correct?** type `yes` and press Enter.
5. **Enter key password for `<maya>`:** press Enter to use the same password as the keystore.

You now have a file named `maya-release.jks` in that private folder, not in the Maya project.

## 2. Make two safe backups

Before doing anything else, save **two** separate copies of `maya-release.jks` and its password:

1. **Backup 1:** attach `maya-release.jks` to an entry in your password manager (1Password, Bitwarden, etc.) along with the alias (`maya`) and password.
2. **Backup 2:** copy `maya-release.jks` onto an encrypted USB drive kept in a separate safe place.

Do not upload `maya-release.jks` to GitHub, Google Drive without encryption, email, or any chat app.

Before you delete any working copy of the key file, open **both** backup copies and check that each one opens. Only then delete the working copy.

## 3. Add the key to GitHub secrets on the website

First, copy the base64 text of the file to your clipboard without printing it on screen or putting a password in history. Run this from the same private folder:

- **Windows PowerShell:**
  ```powershell
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("maya-release.jks")) | Set-Clipboard
  ```
- **macOS Terminal:**
  ```bash
  base64 -i maya-release.jks | pbcopy
  ```
- **Linux Terminal:**
  ```bash
  base64 -w 0 maya-release.jks | wl-copy
  ```
  (On X11 instead of Wayland, replace `wl-copy` with `xclip -selection clipboard`.)

Then on GitHub in your browser:

1. Open your Maya repository.
2. Go to **Settings** → **Secrets and variables** → **Actions**.
3. Click **New repository secret** and add these secrets:
   - `MAYA_KEYSTORE_BASE64`: paste from your clipboard.
   - `MAYA_KEYSTORE_PASSWORD`: your keystore password.
   - `MAYA_KEY_ALIAS`: `maya`
   - `MAYA_KEY_PASSWORD`: your key password (optional if you pressed Enter to reuse the keystore password).

As soon as the paste is done, **clear the clipboard** so the key text is not sitting there. On Windows, copy a single space, or in PowerShell run `Set-Clipboard " "`. Windows also keeps **clipboard history** (Windows key + V) and it can sync to other devices: open that history and clear it, or turn clipboard history off after you paste, so the key is not stored there.

If you ever run a release without these secrets, the workflow stops immediately with a plain error and never builds with a debug key.

## 4. Build a draft release

The Release workflow never runs on pull requests or ordinary pushes. It only runs when you start it by hand or push a version tag like `v2.9.2`.

To test it safely:

1. Go to **Actions** → **Release** → **Run workflow**.
2. Leave the tag blank to use the version from `BuildInfo.java` (or type a tag like `v2.9.2`).
3. When it finishes, open **Releases**. You will see a **Draft** release containing `maya.apk` and `maya.apk.sha256`.
4. Download and test `maya.apk` on a phone before clicking **Publish release**. Users only receive published non-prerelease releases.
