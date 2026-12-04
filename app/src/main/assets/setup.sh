#!/bin/bash
# Code Droid build-environment installer. Runs INSIDE the Ubuntu arm64 rootfs (proot).
set -e
export DEBIAN_FRONTEND=noninteractive
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-arm64
SDK=/opt/android-sdk
P() { echo "@@P $1 $2"; }
dl() {
  local i
  for i in 1 2 3; do
    if curl -fL --retry 3 -sS -o "$2" "$1"; then return 0; fi
    echo "Download failed, retry $i/3..."; sleep 3
  done
  return 1
}
MODE="${1:-}"
mkdir -p /opt "$SDK" /tmp

# sdkmanager prints hundreds of progress-bar lines: drop them
sdkm() {
  { "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" "$@" 2>&1 | tr '\r' '\n' | grep -v -E '^\[[=# ]*\][[:space:]]*[0-9]+%' ; } || true
}

# Overwrite x86 binaries of EVERY build-tools dir with the ARM64 ones
patch_tools() {
  local d f
  [ -x /opt/aapt2/aapt2 ] || return 0
  for d in "$SDK"/build-tools/*/; do
    [ -d "$d" ] || continue
    for f in aapt2 aapt aidl zipalign; do
      if [ -f "/opt/aapt2/$f" ] && [ -f "$d$f" ] && ! cmp -s "/opt/aapt2/$f" "$d$f"; then
        cp "/opt/aapt2/$f" "$d$f" && chmod 755 "$d$f"
        echo "Patched $d$f"
      fi
    done
  done
}

if [ "$MODE" = "repair" ]; then
  P 3 "Repair mode"
  if [ -x /opt/aapt2/aapt2 ] && ! /opt/aapt2/aapt2 version >/dev/null 2>&1; then
    echo "aapt2 does not run: it will be downloaded again"
    rm -rf /opt/aapt2
  fi
fi

if [ ! -f /opt/.apt_done ]; then
  P 3 "Updating package lists"
  apt-get update -o Acquire::Retries=3
  P 10 "Installing OpenJDK 17 and tools (this takes a while)"
  apt-get install -y --no-install-recommends openjdk-17-jdk-headless unzip curl ca-certificates zip git
  touch /opt/.apt_done
fi
echo "Java: $(java -version 2>&1 | head -n 1)"

if [ ! -x /opt/gradle/bin/gradle ]; then
  P 35 "Downloading Gradle 8.5 (~130 MB)"
  dl https://services.gradle.org/distributions/gradle-8.5-bin.zip /tmp/gradle.zip
  unzip -q /tmp/gradle.zip -d /opt
  rm -rf /opt/gradle && mv /opt/gradle-8.5 /opt/gradle && rm -f /tmp/gradle.zip
fi
echo "Gradle installed: /opt/gradle"

if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  P 50 "Downloading Android command-line tools"
  dl https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip /tmp/clt.zip
  rm -rf "$SDK/tmp-clt" && mkdir -p "$SDK/tmp-clt" "$SDK/cmdline-tools"
  unzip -q /tmp/clt.zip -d "$SDK/tmp-clt"
  rm -rf "$SDK/cmdline-tools/latest" && mv "$SDK/tmp-clt/cmdline-tools" "$SDK/cmdline-tools/latest"
  rm -rf "$SDK/tmp-clt" /tmp/clt.zip
fi

P 58 "Accepting Android SDK licenses"
yes 2>/dev/null | "$SDK/cmdline-tools/latest/bin/sdkmanager" --sdk_root="$SDK" --licenses 2>&1 | tr '\r' '\n' | grep -v -E '^\[[=# ]*\][[:space:]]*[0-9]+%' > /tmp/lic.log || true
tail -n 2 /tmp/lic.log

if [ ! -d "$SDK/platforms/android-34" ] || [ ! -d "$SDK/build-tools/34.0.0" ]; then
  P 62 "Installing Android platform 34 and build-tools 34.0.0"
  sdkm "platforms;android-34" "build-tools;34.0.0"
  if [ ! -d "$SDK/platforms/android-34" ] || [ ! -d "$SDK/build-tools/34.0.0" ]; then
    echo "sdkmanager did not install platform 34 / build-tools 34.0.0"
    exit 1
  fi
fi

if [ ! -x /opt/aapt2/aapt2 ]; then
  P 85 "Installing ARM64 aapt2"
  dl https://github.com/lzhiyong/android-sdk-tools/releases/download/35.0.2/android-sdk-tools-static-aarch64.zip /tmp/at.zip
  rm -rf /tmp/at && mkdir -p /tmp/at /opt/aapt2
  unzip -q /tmp/at.zip 'build-tools/*' -d /tmp/at
  for f in aapt2 aapt aidl zipalign; do
    cp "/tmp/at/build-tools/$f" "/opt/aapt2/$f"
    chmod 755 "/opt/aapt2/$f"
    if [ -f "$SDK/build-tools/34.0.0/$f" ]; then cp "/opt/aapt2/$f" "$SDK/build-tools/34.0.0/$f"; fi
  done
  rm -rf /tmp/at /tmp/at.zip
fi
P 90 "Patching build-tools with ARM64 binaries"
patch_tools
echo "aapt2: $(/opt/aapt2/aapt2 version 2>&1 | head -n 1)"

P 98 "Verifying Gradle"
/opt/gradle/bin/gradle --version --no-daemon 2>&1 | grep -E 'Gradle|JVM' || true

touch /opt/.ready
P 100 "Environment ready"
