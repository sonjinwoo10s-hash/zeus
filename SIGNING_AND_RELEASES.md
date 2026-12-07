# ZEUS Signing Key & Automated Release Guide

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

> **CRITICAL:** Back up `release.keystore` and its passwords in at least two secure offline locations (e.g., an encrypted password manager and encrypted cloud vault). **Never commit `release.keystore` to Git.**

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

Copy the entire single-line contents of `release.keystore.b64`, then delete `release.keystore.b64` from your working directory.

---

## 3. Add the 4 Required GitHub Repository Secrets

Open your GitHub repository -> **Settings** -> **Secrets and variables** -> **Actions** -> **New repository secret**, and add these exact 4 secrets:

| Secret Name | Value |
| :--- | :--- |
| `SIGNING_KEY_BASE64` | Single-line Base64 string of `release.keystore` |
| `KEYSTORE_PASSWORD` | Password used for `release.keystore` |
| `KEY_ALIAS` | `upload` |
| `KEY_PASSWORD` | Key password for the `upload` alias |

---

## 4. How Automatic Version & Tag Incrementing Works

The workflow at `.github/workflows/release.yml` runs on pushes to `main` or manual **Run workflow** triggers:

1. Reads the current `versionCode` and `versionName` from `app/build.gradle.kts`.
2. Increments `versionCode` by `+1` and bumps `versionName` semantically (`patch`, `minor`, or `major`).
3. Decodes `SIGNING_KEY_BASE64` into a temporary `release.keystore` file for the Gradle release build (`assembleRelease` and `bundleRelease`).
4. Commits the version bump with `[skip ci]` (preventing infinite CI loops) and pushes the matching Git tag (e.g., `v1.1.1`).
5. Publishes a GitHub Release with the signed `.apk` and `.aab` artifacts attached.

---

## 5. Connecting ZEUS In-App Automatic Update Checker

In `app/src/main/java/com/example/services/UpdateService.kt`, set:

```kotlin
const val GITHUB_OWNER = "your-github-username"
const val GITHUB_REPO = "your-zeus-repo"
```

ZEUS compares `BuildConfig.VERSION_NAME` dynamically against the latest GitHub Release tag (stripping leading `v`/`V` and performing semantic version comparison) and prompts users whenever a newer release is available.
