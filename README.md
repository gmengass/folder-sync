# Folder Sync for Immich

An Android app that uploads only the folders you choose to your own [Immich](https://immich.app)
server. Works on Android 8 and later. Checked against Immich v2.7.5. Not made by the Immich team.

**It only adds.** It never deletes or changes anything on your phone or your server.

## Status
- [x] **v0.1**: connect to the server, pick folders, "Sync now", export and import the upload list
- [ ] **v0.2**: a schedule for each folder, Wi-Fi and charging rules, retries
- [ ] **v0.3**: put a folder in an Immich album, activity log, problem notifications

## Install
1. On your phone, download the `.apk` from the latest
   [release](https://github.com/gmengass/folder-sync/releases) and open it. Android asks you to
   allow installs from your browser.
2. In Immich on the web, go to **Account Settings > API Keys > New API Key**. The key only needs the
   `asset.upload` permission.
3. In the app, enter your server address and the key, then add a folder.

If you use the official Immich app too, turn off its backup so the two don't do the same work.

## Good to know
- Files already on the server are recognised by their content and not uploaded twice. That includes
  files in Immich's trash.
- A photo you delete in Immich is not uploaded again unless you change the server settings, or
  remove the folder and add it back.
- The app keeps a list of what it uploaded. **Settings > Upload list** exports it to a file and
  imports it again. Do that before you reinstall the app or change phones, so photos you deleted
  from Immich don't come back. Enter the server and key first, then import, then choose each folder
  again when the app asks. The file holds file names and folders, but no photos, address or key.
- Files and folders whose names start with a dot are skipped.
- Android doesn't let any app pick the top of the storage or the Download folder itself. Pick a
  folder inside it.
- Away from home, connect your VPN first.
- The API key is stored encrypted on the phone and is only ever sent to your server.

## Making a release
Once only, add two secrets under **Settings > Secrets and variables > Actions**: `KEYSTORE_BASE64`
and `KEYSTORE_PASSWORD`. Keep a backup of the signing key. Without it, a new version can't be
installed over the old one.

Then, for each version: **Releases > Draft a new release > Choose a tag**, type a new tag such as
`v0.1.0`, create it on `main`, and publish. The app is built and attached a few minutes later.

## Development
- `./gradlew testDebugUnitTest` runs the unit tests.
- `tools/e2e/run.sh` uses the app on an emulator against `tools/mock-immich`, a stand-in server.
- `core/` is plain Java with the sync rules. Everything Android-specific is outside it.
