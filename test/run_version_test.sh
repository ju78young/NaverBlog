#!/bin/bash
# Version(버전 비교) 검사 — 앱 업데이트 판단 로직. 안드로이드 SDK 없이 JVM 에서만 돈다.
# (기본 테스트 묶음 87건과 별도로 돌리는 추가 검사)
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAVA_HOME_DIR=/workspace/.android-tools/jdk-17.0.21.1+2
export JAVA_HOME=$JAVA_HOME_DIR
export PATH=$JAVA_HOME/bin:$PATH

BUILD="$ROOT/build/version-test"
rm -rf "$BUILD"
mkdir -p "$BUILD"

javac -encoding UTF-8 -nowarn -d "$BUILD" \
  "$ROOT/app/java/com/juyoung/naverblogposter/Version.java" \
  "$ROOT/test/VersionTest.java"

java -cp "$BUILD" VersionTest
