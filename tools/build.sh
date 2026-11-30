#!/bin/sh
# 로컬 빌드 도우미 — JDK/Android SDK 경로와 고정 서명 키를 잡고 결과를 build.log 에 남깁니다.
export JAVA_HOME=/workspace/tools/jdk/jdk-17.0.21.1+2
export ANDROID_HOME=/workspace/tools/sdk
export PATH="$JAVA_HOME/bin:$PATH"
export HOME=/workspace/work/home
export ANDROID_KEYSTORE_PATH=/workspace/work/sideb_keystore/sideb-release.jks
export ANDROID_KEYSTORE_PASSWORD="$(cat /workspace/work/sideb_keystore/.pw)"
export ANDROID_KEY_ALIAS=sideb
export ANDROID_KEY_PASSWORD="$(cat /workspace/work/sideb_keystore/.pw)"
cd /workspace/work/side-b
GRADLE=/workspace/tools/gradle/gradle-8.7/bin/gradle
TASKS="${*:-:app:assembleDebug}"
"$GRADLE" $TASKS --no-daemon --console=plain > /workspace/work/side-b/build.log 2>&1
RC=$?
tail -n "${LINES_SHOWN:-45}" /workspace/work/side-b/build.log
echo "GRADLE_RC=$RC"
exit 0
