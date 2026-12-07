# ZEUS Signing Key & Automated Release Guide (`sonjinwoo10s-hash/zeus`)

Keeping the exact same release signing key across every version of **ZEUS** is mandatory on Android. If a future update is signed with a different keystore, Android will reject installing the update over an existing version.

---

## 1. Generate Your Permanent Release Keystore (One-Time Setup)

Run this command once on a secure machine to create `release.keystore` with alias `upload` (which matches `app/build.gradle.kts`):

```bash
keytool -genkeypair -v \
  -keystore release.keystore \
  -alias upload \
  -keyalg RSA \
  -keysize 2048 \
  -validity 10000
```

> **CRITICAL:** Back up `release.keystore` and its passwords in at least two secure offline locations. **Never commit `release.keystore` to Git** (`.gitignore` excludes `*.keystore`, `*.jks`, and `*.b64`).

---

## 2. Encode the Keystore to Base64

- **Linux / WSL:**
  ```bash
  base64 -w 0 release.keystore > release.keystore.b64
  ```
- **macOS:**
  ```bash
  base64 -i release.keystore | tr -d '\n' > release.keystore.b64
  ```
- **Windows (PowerShell):**
  ```powershell
  [Convert]::ToBase64String([IO.File]::ReadAllBytes("release.keystore")) | Set-Content release.keystore.b64
  ```

Copy the single-line contents of `release.keystore.b64`, then delete `release.keystore.b64`.

---

## 3. Add the 4 Required GitHub Repository Secrets

In `https://github.com/sonjinwoo10s-hash/zeus/settings/secrets/actions`, add these exact 4 repository secrets:

| Secret Name | Value |
| :--- | :--- |
| `SIGNING_KEY_BASE64` | Single-line Base64 string of `release.keystore` |
| `KEYSTORE_PASSWORD` | Password used for `release.keystore` |
| `KEY_ALIAS` | `upload` |
| `KEY_PASSWORD` | Key password for the `upload` alias |

---

## 4. Automated Builds & GitHub Releases

The workflow at `.github/workflows/android-release.yml` runs on:
- Pushes to `main` (auto-increments `versionCode` + `versionName`, commits with `[skip ci]`, pushes tag `vX.Y.Z`, and publishes the GitHub Release)
- Pushes of tags matching `v*` (builds and attaches signed APK & AAB directly to that tag's release)
- Manual `workflow_dispatch` runs (with selectable `patch` / `minor` / `major` bump)

Every run uploads signed `.apk` and `.aab` artifacts to both **Actions Artifacts** and **GitHub Releases**.
