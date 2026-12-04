#!/bin/bash
# Code Droid build script. Runs INSIDE the Ubuntu arm64 rootfs (proot). Workspace is mounted at /workspace.
# Inputs (env): MEM_MB WORKERS OFFLINE NEED_GRADLE DEFAULT_BT
set -o pipefail
SDK=/opt/android-sdk
JH=/usr/lib/jvm/java-17-openjdk-arm64
SDKM="$SDK/cmdline-tools/latest/bin/sdkmanager"
say()  { echo "[prep] $*"; }
warn() { echo "[prep] WARNING: $*"; }
fail() { echo "[prep] error: $*"; exit 2; }

cd /workspace || fail "workspace not found"
export JAVA_HOME="$JH" ANDROID_HOME="$SDK" ANDROID_SDK_ROOT="$SDK" GRADLE_USER_HOME=/root/.gradle
export PATH="$PATH:/opt/aapt2"
mkdir -p "$GRADLE_USER_HOME" /tmp

ver_gt() { [ "$1" != "$2" ] && [ "$(printf '%s\n%s\n' "$1" "$2" | sort -V | tail -n1)" = "$1" ]; }

sdkm() {
  { "$SDKM" --sdk_root="$SDK" "$@" 2>&1 | tr '\r' '\n' | grep -v -E '^\[[=# ]*\][[:space:]]*[0-9]+%' ; } || true
}

patch_tools() {
  local d f changed=0
  for d in "$SDK"/build-tools/*/; do
    [ -d "$d" ] || continue
    for f in aapt2 aapt aidl zipalign; do
      if [ -f "/opt/aapt2/$f" ] && [ -f "$d$f" ] && ! cmp -s "/opt/aapt2/$f" "$d$f"; then
        cp "/opt/aapt2/$f" "$d$f" && chmod 755 "$d$f" && changed=$((changed+1))
      fi
    done
  done
  [ "$changed" -gt 0 ] && say "Patched $changed ARM64 tool file(s) in build-tools"
  return 0
}

# --- 1. local.properties
say "Step 1/7: local.properties"
if [ -f local.properties ] && grep -qE '^[[:space:]]*sdk\.dir' local.properties; then
  say "Replacing old sdk.dir in local.properties"
fi
{ echo "sdk.dir=$SDK"; grep -v -E '^[[:space:]]*(sdk|ndk)\.dir[[:space:]]*=' local.properties 2>/dev/null; } > local.properties.new
mv -f local.properties.new local.properties
say "sdk.dir=$SDK"

# --- 2. gradle.properties
say "Step 2/7: gradle.properties"
neutralize() {
  if grep -qE "^[[:space:]]*$1" gradle.properties; then
    say "gradle.properties: disabled -> $(grep -E "^[[:space:]]*$1" gradle.properties | head -n 3 | tr '\n' ' ')"
    sed -i -E "s|^([[:space:]]*$1.*)\$|# [Code Droid disabled] \\1|" gradle.properties
  fi
}
if [ -f gradle.properties ]; then
  sed -i 's/\r$//' gradle.properties
  neutralize 'org\.gradle\.java\.home'
  neutralize 'org\.gradle\.jvmargs'
  neutralize 'systemProp\.[A-Za-z.]*[Pp]roxy'
  neutralize 'android\.aapt2FromMavenOverride'
  neutralize 'org\.gradle\.daemon[[:space:]]*=[[:space:]]*true'
fi
if ! grep -qE '^[[:space:]]*android\.useAndroidX[[:space:]]*=[[:space:]]*true' gradle.properties 2>/dev/null; then
  if grep -rqE --include='*.java' --include='*.gradle' --include='*.xml' --exclude-dir=build --exclude-dir=.gradle 'androidx\.' . 2>/dev/null; then
    [ -f gradle.properties ] && [ -n "$(tail -c1 gradle.properties)" ] && echo >> gradle.properties
    echo 'android.useAndroidX=true' >> gradle.properties
    warn "project uses androidx but android.useAndroidX was missing: added android.useAndroidX=true to gradle.properties"
  fi
fi

# --- 3. Gradle / wrapper
say "Step 3/7: Gradle"
GRADLE=/opt/gradle/bin/gradle
if [ -f gradlew ]; then
  sed -i 's/\r$//' gradlew
  chmod +x gradlew
  WP=gradle/wrapper/gradle-wrapper.properties
  if [ -f gradle/wrapper/gradle-wrapper.jar ] && [ -f "$WP" ]; then
    sed -i 's/\r$//' "$WP"
    url=$(grep -E '^distributionUrl=' "$WP" | head -n1 | cut -d= -f2- | sed 's/\\//g')
    case "$url" in
      http://*|https://*) : ;;
      *)
        ver=$(echo "$url" | sed -nE 's/.*gradle-([0-9][0-9A-Za-z.-]*)-(bin|all)\.zip.*/\1/p')
        if [ -n "$ver" ]; then
          grep -v '^distributionUrl=' "$WP" > "$WP.new"
          printf 'distributionUrl=https\\://services.gradle.org/distributions/gradle-%s-bin.zip\n' "$ver" >> "$WP.new"
          mv -f "$WP.new" "$WP"
          say "distributionUrl rewritten to https for Gradle $ver"
        else
          warn "cannot understand distributionUrl in $WP; using Gradle 8.5 from the environment"
          rm -f gradlew
        fi
        ;;
    esac
    if [ -f gradlew ]; then
      nt=$(grep -E '^networkTimeout=' "$WP" | head -n1 | cut -d= -f2 | tr -d ' \r')
      if [ -z "$nt" ]; then
        [ -n "$(tail -c1 "$WP")" ] && echo >> "$WP"
        echo 'networkTimeout=60000' >> "$WP"
      elif [ "$nt" -lt 60000 ] 2>/dev/null; then
        sed -i 's/^networkTimeout=.*/networkTimeout=60000/' "$WP"
      fi
      GRADLE=./gradlew
      say "Using Gradle wrapper ($(grep -E '^distributionUrl=' "$WP" | sed -nE 's/.*gradle-([0-9][0-9A-Za-z.-]*)-(bin|all)\.zip.*/\1/p'))"
    fi
  else
    warn "gradlew found but wrapper jar/properties are missing: using Gradle 8.5 from the environment"
  fi
fi
if [ "$GRADLE" = /opt/gradle/bin/gradle ] && [ -n "$NEED_GRADLE" ] && ver_gt "$NEED_GRADLE" 8.5; then
  if [ ! -x "/opt/gradle-$NEED_GRADLE/bin/gradle" ]; then
    say "AGP needs Gradle $NEED_GRADLE or newer. Downloading it (first time only)..."
    if curl -fL --retry 3 -sS -o /tmp/gradle-need.zip "https://services.gradle.org/distributions/gradle-$NEED_GRADLE-bin.zip" \
       && unzip -q -o /tmp/gradle-need.zip -d /opt; then
      rm -f /tmp/gradle-need.zip
    else
      rm -f /tmp/gradle-need.zip
      warn "could not download Gradle $NEED_GRADLE; trying Gradle 8.5 (may fail)"
    fi
  fi
  [ -x "/opt/gradle-$NEED_GRADLE/bin/gradle" ] && GRADLE="/opt/gradle-$NEED_GRADLE/bin/gradle" && say "Using Gradle $NEED_GRADLE"
fi
[ "$GRADLE" = /opt/gradle/bin/gradle ] && say "Using Gradle 8.5 from the build environment"

# --- 4. SDK components
say "Step 4/7: Android SDK components"
SDKS=$(find . \( -type d \( -name build -o -name .gradle -o -name .git \) -prune \) -o \( -type f \( -name build.gradle -o -name build.gradle.kts \) -print0 \) \
  | xargs -0 grep -hoE "compileSdk(Version)?[[:space:]]*[=(]?[[:space:]]*['\"]?(android-)?[0-9]+" 2>/dev/null | grep -oE '[0-9]+$' | sort -un)
BTS=$(find . \( -type d \( -name build -o -name .gradle -o -name .git \) -prune \) -o \( -type f \( -name build.gradle -o -name build.gradle.kts \) -print0 \) \
  | xargs -0 grep -hoE "buildToolsVersion[[:space:]]*[=(]?[[:space:]]*['\"][0-9][0-9.]*" 2>/dev/null | grep -oE '[0-9][0-9.]*$' | sort -u)
[ -z "$BTS" ] && [ -n "$DEFAULT_BT" ] && BTS="$DEFAULT_BT"
NEED=""
for n in $SDKS; do
  [ -d "$SDK/platforms/android-$n" ] || NEED="$NEED platforms;android-$n"
done
for b in $BTS; do
  [ -d "$SDK/build-tools/$b" ] || NEED="$NEED build-tools;$b"
done
if [ -n "$NEED" ]; then
  say "Installing:$NEED"
  yes 2>/dev/null | sdkm --licenses > /dev/null
  # shellcheck disable=SC2086
  sdkm $NEED
else
  say "SDK components present (compileSdk: ${SDKS:-default})"
fi

# --- 5. ARM64 tools in every build-tools dir
say "Step 5/7: ARM64 build tools"
patch_tools

# --- 6. cleanup
say "Step 6/7: cleaning stale build outputs"
find . -type d -path '*/build/outputs' ! -path '*/src/*' -prune -exec rm -rf {} + 2>/dev/null
mkdir -p /workspace/.codedroid

# --- 7. Gradle
say "Step 7/7: Gradle assembleDebug"
export GRADLE_OPTS="-Xmx128m -XX:+UseSerialGC"
ARGS=(assembleDebug --no-daemon --console=plain --stacktrace "--max-workers=${WORKERS:-2}"
  -Pandroid.aapt2FromMavenOverride=/opt/aapt2/aapt2
  "-Dorg.gradle.java.home=$JH" -Dorg.gradle.daemon=false -Dorg.gradle.parallel=false
  "-Dorg.gradle.jvmargs=-Xmx${MEM_MB:-1024}m -XX:MaxMetaspaceSize=384m -XX:+UseSerialGC -Dfile.encoding=UTF-8"
  -Dorg.gradle.internal.http.connectionTimeout=60000 -Dorg.gradle.internal.http.socketTimeout=60000)
[ "$OFFLINE" = 1 ] && ARGS+=(--offline)

OUT=/tmp/gradle-out.log
: > "$OUT"
"$GRADLE" "${ARGS[@]}" 2>&1 | tee "$OUT"
rc=${PIPESTATUS[0]}
if [ "$rc" -ne 0 ] && grep -qE 'Exec format error|Syntax error|cannot execute binary' "$OUT"; then
  echo "[prep] WARNING: x86 binary problem detected. Re-patching build-tools and retrying once."
  patch_tools
  "$GRADLE" "${ARGS[@]}" 2>&1 | tee "$OUT"
  rc=${PIPESTATUS[0]}
fi
echo "[build] Gradle exit code: $rc"
exit "$rc"
