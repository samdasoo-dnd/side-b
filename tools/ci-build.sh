#!/usr/bin/env bash
# Side B — GitHub Actions 빌드 스크립트
#  · Android SDK 준비 → 고정 서명 키 복원 → assembleRelease → APK 검증 → Release 업로드
set -euo pipefail

# 버전은 app/build.gradle.kts 의 versionName 한 곳에서 읽습니다(워크플로 env 는 비상용 기본값).
GRADLE_VERSION="$(grep -oE 'versionName = "[^"]+"' app/build.gradle.kts | head -1 | sed -E 's/.*"([^"]+)".*/\1/')"
APP_VERSION="${GRADLE_VERSION:-${APP_VERSION:-1.0.1}}"
APK_NAME="SideB-v${APP_VERSION}.apk"

echo "== Android SDK =="
SDKMANAGER="$(command -v sdkmanager || true)"
if [ -z "$SDKMANAGER" ]; then
  for c in "$ANDROID_HOME"/cmdline-tools/*/bin/sdkmanager \
           /usr/local/lib/android/sdk/cmdline-tools/*/bin/sdkmanager; do
    [ -x "$c" ] && SDKMANAGER="$c" && break
  done
fi
echo "sdkmanager: ${SDKMANAGER:-none}"
if [ -n "$SDKMANAGER" ]; then
  yes | "$SDKMANAGER" --licenses > /dev/null 2>&1 || true
  "$SDKMANAGER" "platforms;android-34" "build-tools;34.0.0" "platform-tools" > /dev/null 2>&1 || true
fi
java -version || true

echo "== 고정 서명 키 =="
if [ -n "${ANDROID_KEYSTORE_BASE64:-}" ]; then
  printf '%s' "$ANDROID_KEYSTORE_BASE64" | base64 -d > "$RUNNER_TEMP/sideb-release.jks"
  export ANDROID_KEYSTORE_PATH="$RUNNER_TEMP/sideb-release.jks"
  echo "고정 키로 서명합니다."
else
  echo "::warning::ANDROID_KEYSTORE_BASE64 Secret 없음 — debug 서명으로 빌드합니다."
fi

echo "== assembleRelease =="
chmod +x ./gradlew
./gradlew :app:assembleRelease --no-daemon --stacktrace

APK="app/build/outputs/apk/release/app-release.apk"
ls -l "$APK"

BT="${ANDROID_HOME}/build-tools/34.0.0"
echo "== aapt2 badging =="
"$BT/aapt2" dump badging "$APK" | head -20
echo "== MediaLibraryService / automotive meta-data =="
"$BT/aapt2" dump xmltree --file AndroidManifest.xml "$APK" | grep -E "PlaybackService|MediaSessionService|automotive|car.application" || true
echo "== apksigner verify =="
"$BT/apksigner" verify --verbose --print-certs "$APK" | head -20
echo "== dex 목록 =="
unzip -l "$APK" | grep -E "classes.*dex" | head

cp "$APK" "$APK_NAME"
sha256sum "$APK_NAME" | tee checksum.txt

echo "== Release 업로드 =="
if [ -n "${GH_TOKEN:-}" ]; then
  TAG="v${APP_VERSION}"
  if gh release view "$TAG" > /dev/null 2>&1; then
    gh release upload "$TAG" "$APK_NAME" --clobber
  else
    gh release create "$TAG" "$APK_NAME" \
      --title "Side B $TAG" \
      --notes "광고 없는 유튜브 카세트 플레이어 — 안드로이드 오토 지원 빌드."
  fi
else
  echo "GH_TOKEN 없음 — release 업로드 생략"
fi

echo "BUILD_OK $APK_NAME"
