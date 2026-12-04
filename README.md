# Code Droid (v0.3.0)

Package: com.code.droid.build | Java + XML | minSdk 26 | targetSdk 28 (intentional) | compileSdk 34

Builds real Android Studio **Java** project zips on the phone: Ubuntu arm64 (proot) + JDK 17 + Gradle + Android SDK.

## Build Code Droid with GitHub Actions
1. Create a GitHub repo, upload ALL files of this zip (keep `.github/`).
2. Push to `main` -> Actions -> "Build Debug APK" -> download artifact `CodeDroid-debug-apk`.

## Step 2: Build environment
Settings -> Build environment -> Install (Wi-Fi, ~1.5 GB, 8 GB free recommended). Resumable.

## Step 3: Real builds
- New Project -> pick a project `.zip` -> Build. The zip is extracted to a persistent workspace
  (`files/workspaces/<id>/`, project root = workspace root), checked (Java-only), prepared and built with
  `assembleDebug` inside proot. Live log, Cancel, foreground notification, Install / Share / Save APK.
- Settings -> Build options: memory preset (768 / 1024 / 1536 MB), workers (1/2/4), Offline mode, Wi-Fi warning.
- Settings -> Repair tools (re-patch ARM64 tools in every build-tools folder, accept licenses, Gradle check)
  and Clear Gradle cache.
- Not supported (rejected before Gradle starts): Kotlin/kapt/ksp, native code (CMake/ndk-build), protobuf plugin, AGP < 7.0.
- Logs: `files/logs/<projectId>/build-<time>.log`. APK copy: `files/projects/<ts>/output/`.
- First build is slow (Gradle + dependencies download). Later builds use the cache in the rootfs (`/root/.gradle`).

## Replace the in-app logo
Put your transparent PNG at `app/src/main/res/drawable-nodpi/logo_app.png` (same file name).

## Third-party
proot (GPL-2.0, green-green-avk fork), Ubuntu 24.04 rootfs (termux/proot-distro), OpenJDK 17, Gradle,
Android SDK, lzhiyong/android-sdk-tools (ARM64 aapt2 etc.).
