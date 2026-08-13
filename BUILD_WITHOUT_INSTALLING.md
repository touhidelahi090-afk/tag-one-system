# Building this without installing anything

You don't need Android Studio, the Android SDK, or Gradle on your own
machine. GitHub will build the APK for you in the cloud, for free, using
the workflow already included at `.github/workflows/build.yml`. All you
need is a web browser and a (free) GitHub account.

## 1. Unzip the project

Unzip `PhoneBridgeCompanion-android.zip` somewhere on your computer. You
should see `app/`, `.github/`, `build.gradle.kts`, etc. at the top level —
not nested inside another folder.

## 2. Create a new GitHub repository

1. Go to https://github.com/new
2. Give it any name (e.g. `phonebridge-companion`)
3. Leave it Private if you don't want the code public
4. Click **Create repository** — don't add a README/gitignore, you already have files to upload

## 3. Upload the files

On the new (empty) repo's page, click **"uploading an existing file"**.

- Drag the *contents* of the unzipped folder into the browser drop zone —
  modern GitHub accepts whole folder structures dropped this way, including
  the `.github/workflows/build.yml` file.
- If drag-and-drop of nested folders doesn't work cleanly in your browser,
  the reliable fallback is installing plain `git` (much smaller than
  Android Studio, and you may already have it) and running from the
  unzipped folder:
  ```
  git init
  git add .
  git commit -m "Initial import"
  git branch -M main
  git remote add origin https://github.com/<you>/<repo-name>.git
  git push -u origin main
  ```
- Either way, commit to the `main` branch.

## 4. Watch it build

- Click the **Actions** tab on your repo.
- You should see a "Build debug APK" run start automatically (pushing to
  `main` triggers it). If it doesn't, click **Run workflow**.
- It takes a few minutes — GitHub is downloading the Android SDK
  components, Gradle, and all the app's dependencies (WebRTC, Compose, ML
  Kit, etc.) on their servers, not yours.

## 5. Download the APK

- Once the run finishes with a green check, open it and scroll to
  **Artifacts** at the bottom.
- Download `PhoneBridgeCompanion-debug-apk` — it's a zip containing the
  `.apk` file.
- Copy the `.apk` onto your phone (email it to yourself, use a cloud
  drive, or a USB cable) and open it to install. You'll need to allow
  "install unknown apps" for whichever app you used to open it, since it's
  not from the Play Store.

## If the build fails

Open the failed run and read the red step — it'll be one of:
- **A dependency version stopped resolving** (WebRTC/ML Kit/Compose
  versions age quickly). Bump the version number in `app/build.gradle.kts`
  for whichever line the error names.
- **Android SDK platform 34 missing on the runner.** Paste the error back
  and I'll adjust the workflow to install it explicitly via `sdkmanager`
  rather than relying on the preinstalled one.

Either way, paste me the error text from the failed step and I'll fix the
project directly — you don't need to debug Gradle/Android tooling
yourself.

## Once you have the APK

This only gets you a *build*, not a working pairing session — remember
this is a phone-side skeleton written from what the Windows app's source
looked like at the time, and per this project's own README, the PC side
doesn't implement the WebRTC media pipeline yet (only signaling
scaffolding does). Pairing/discovery/signaling should work end-to-end;
actual video will need that PC-side piece finished too.
