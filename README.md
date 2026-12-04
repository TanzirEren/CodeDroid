# Code Droid (Step 1)

Package: com.code.droid.build | Java + XML | minSdk 26

## Build with GitHub Actions
1. Create a new GitHub repo, upload ALL files of this zip (keep `.github/` folder).
2. Push to `main` -> Actions tab -> "Build Debug APK".
3. Download artifact `CodeDroid-debug-apk`.

## Replace the in-app logo
Put your transparent PNG at `app/src/main/res/drawable-nodpi/logo_app.png` (same file name).

## Step 2: Build environment
Settings -> Build environment -> Install (needs Wi-Fi, ~1.5 GB, 8 GB free recommended).
Installs: proot (bundled, GPL-2.0 fork by green-green-avk), Ubuntu 24.04 arm64 rootfs (termux/proot-distro),
OpenJDK 17, Gradle 8.5, Android SDK (platform 34, build-tools 34.0.0), static ARM64 aapt2 (lzhiyong/android-sdk-tools 35.0.2).
Keep the screen on while installing. Failed/cancelled installs resume when you press Install again.
