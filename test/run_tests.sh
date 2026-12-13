#!/bin/bash
# DocxParser / ContentBuilder JVM 단위 테스트 (Android SDK 불필요)
set -e
ROOT="$(cd "$(dirname "$0")/.." && pwd)"
JAVA_HOME_DIR=/workspace/.android-tools/jdk-17.0.21.1+2
export JAVA_HOME=$JAVA_HOME_DIR
export PATH=$JAVA_HOME/bin:$PATH

BUILD="$ROOT/build/test"
mkdir -p "$BUILD"
rm -rf "$BUILD"/*

echo "== 레이아웃·리소스 검증 =="
python3 "$ROOT/test/check_layout.py" "$ROOT/app"

echo "== 테스트 문서 생성 =="
python3 "$ROOT/tools/make_test_docx.py" "$ROOT/test/fixtures" >/dev/null

echo "== 컴파일 =="
javac -encoding UTF-8 -nowarn -d "$BUILD" \
  "$ROOT/app/java/com/juyoung/naverblogposter/DocxParser.java" \
  "$ROOT/app/java/com/juyoung/naverblogposter/ContentBuilder.java" \
  "$ROOT/test/DocxParserTest.java"

echo "== 실행 =="
java -cp "$BUILD" DocxParserTest "$ROOT/test/fixtures"
