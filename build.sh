#!/bin/bash
# DOCX 네이버 블로그 업로더 — aapt2/javac/d8/apksigner 직접 빌드
# 사용: bash build.sh [출력 APK 경로]
set -e

ROOT="$(cd "$(dirname "$0")" && pwd)"
SDK=/workspace/.android-tools/sdk
JAVA_HOME_DIR=/workspace/.android-tools/jdk-17.0.21.1+2
BT=$SDK/build-tools/34.0.0
AJAR=$SDK/platforms/android-34/android.jar
OUT="${1:-/workspace/downloads/NaverBlogPoster-v1.3.2.apk}"

export JAVA_HOME=$JAVA_HOME_DIR
export PATH=$JAVA_HOME/bin:$PATH

cd "$ROOT/app"
rm -rf ../build/apk
mkdir -p ../build/apk/gen ../build/apk/classes ../build/apk/dex

echo "== 1. 리소스 컴파일 (aapt2) =="
"$BT/aapt2" compile --dir res -o ../build/apk/res.zip

echo "== 2. 리소스 링크 + assets =="
"$BT/aapt2" link -o ../build/apk/base.apk \
  -I "$AJAR" \
  --manifest AndroidManifest.xml \
  --java ../build/apk/gen \
  -A assets \
  --min-sdk-version 23 --target-sdk-version 34 \
  --version-code 28 --version-name 1.3.2 \
  --auto-add-overlay \
  ../build/apk/res.zip

echo "== 3. 자바 컴파일 =="
find java ../build/apk/gen -name "*.java" > ../build/apk/sources.txt
javac -source 8 -target 8 -encoding UTF-8 -nowarn -Xlint:none \
  -bootclasspath "$AJAR" \
  -d ../build/apk/classes @../build/apk/sources.txt 2>&1 | grep -v "bootstrap class path" || true

echo "== 4. DEX 변환 (d8) =="
find ../build/apk/classes -name "*.class" > ../build/apk/classes.txt
"$BT/d8" --lib "$AJAR" --min-api 23 --release \
  --output ../build/apk/dex @../build/apk/classes.txt

echo "== 5. APK 패키징 =="
python3 - "$ROOT" <<'PY'
import sys, zipfile, os, shutil
root = sys.argv[1]
base = os.path.join(root, 'build', 'apk', 'base.apk')
dexdir = os.path.join(root, 'build', 'apk', 'dex')
out = os.path.join(root, 'build', 'apk', 'app-unsigned.apk')
with zipfile.ZipFile(base) as zin, zipfile.ZipFile(out, 'w', zipfile.ZIP_DEFLATED) as zout:
    for item in zin.infolist():
        zout.writestr(item, zin.read(item.filename))
    for name in sorted(os.listdir(dexdir)):
        if name.endswith('.dex'):
            zout.write(os.path.join(dexdir, name), name)
print('packed', out)
PY

echo "== 6. 정렬 + 서명 =="
"$BT/zipalign" -f 4 ../build/apk/app-unsigned.apk ../build/apk/app-aligned.apk

KS=$ROOT/keystore/naver-blog-poster.jks
PASSFILE=$ROOT/keystore/pass.txt
mkdir -p "$ROOT/keystore"
# 서명 비밀번호는 저장소에 올리지 않는다 — KS_PASS 환경변수나 keystore/pass.txt(git 제외)에서 읽는다.
if [ -z "$KS_PASS" ] && [ -f "$PASSFILE" ]; then
  KS_PASS=$(head -n1 "$PASSFILE")
fi
if [ -z "$KS_PASS" ] && [ -f "$KS" ]; then
  echo "오류: 기존 서명 키($KS)의 비밀번호가 없습니다. KS_PASS 환경변수로 전달하세요." >&2
  exit 1
fi
if [ -z "$KS_PASS" ]; then
  KS_PASS=$(python3 -c "import secrets;print(secrets.token_urlsafe(18))")
  printf '%s\n' "$KS_PASS" > "$PASSFILE"
  chmod 600 "$PASSFILE" 2>/dev/null || true
  echo "   새 서명 비밀번호를 keystore/pass.txt 에 저장했습니다 (저장소에 올리지 마세요)"
fi
if [ ! -f "$KS" ]; then
  keytool -genkeypair -v -keystore "$KS" -alias naverblogposter -keyalg RSA -keysize 2048 \
    -validity 10950 -storepass "$KS_PASS" -keypass "$KS_PASS" \
    -dname "CN=Naver Blog Poster, OU=Personal, O=juyoung, L=Busan, C=KR" >/dev/null 2>&1
  echo "   keystore 생성: $KS"
fi

mkdir -p "$(dirname "$OUT")"
"$BT/apksigner" sign --ks "$KS" --ks-key-alias naverblogposter \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out "$OUT" ../build/apk/app-aligned.apk

echo "== 7. 검증 =="
"$BT/apksigner" verify --print-certs "$OUT" | head -6
"$BT/aapt2" dump badging "$OUT" | head -8
echo "== 완료: $OUT =="
ls -l "$OUT"
