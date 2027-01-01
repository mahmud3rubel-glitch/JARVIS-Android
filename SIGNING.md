# JONAS fixed signing

Every GitHub Actions build used to be signed with a fresh debug key, so a
new APK could not install over the old one (uninstall + re-enter the
Gemini key every time).

Now `app/build.gradle` signs with one fixed keystore when these
environment variables are set (the workflow decodes the keystore from
repository secrets):

- `JONAS_KEYSTORE_FILE` - path to the decoded keystore
- `JONAS_KEYSTORE_PASSWORD`
- `JONAS_KEY_ALIAS`
- `JONAS_KEY_PASSWORD`

## One-time setup (repo owner)

Repo Settings -> Secrets and variables -> Actions -> New repository
secret, add these four secrets:

- `KEYSTORE_BASE64` - base64 of the keystore file
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

Then replace `.github/workflows/build-apk.yml` with the version that
decodes `KEYSTORE_BASE64` before building.

## Rules

- NEVER commit the keystore or its passwords: this repo is public and
  anyone could then sign apps as JONAS.
- Keep a private backup of the keystore + passwords. If they are lost,
  future builds get a new signature and users must uninstall once.
- The first fixed-signed APK still needs one last uninstall of the old
  debug-signed app. After that, updates install over the old version
  and app data (including the saved Gemini key) is kept.
- Builds without the secrets still work, using the default debug key.
