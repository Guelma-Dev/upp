#!/bin/bash
# UPP — بناء أصلي بلا Gradle، كيما وجبات الجامعة:
# aapt2 -> javac -> d8 -> zipalign -> apksigner
# الاستعمال: ./build.sh [debug|release]
# debug: مفتاح تجريبي يتولد محليا. release: KEYSTORE/KEY_ALIAS/KS_PASS من البيئة.
set -euo pipefail
cd "$(dirname "$0")"
MODE="${1:-debug}"

JDK="${JDK:-$HOME/workspace/tools/jdk17}"
BT="${BT:-$HOME/workspace/tools/android-sdk/build-tools/34.0.0}"
ANDROID_JAR="${ANDROID_JAR:-$HOME/workspace/tools/android-sdk/platforms/android-34/android.jar}"
# على جهاز محمد: عيّن JDK/BT/ANDROID_JAR لمسارات أدواته إن اختلفت
[ -x "$JDK/bin/javac" ] || JDK="${JAVA_HOME:-}"
for tool in "$JDK/bin/javac" "$BT/aapt2" "$BT/d8" "$BT/zipalign" "$BT/apksigner"; do
  [ -x "$tool" ] || { echo "PREFLIGHT: missing tool $tool"; exit 1; }
done
[ -f "$ANDROID_JAR" ] || { echo "PREFLIGHT: missing $ANDROID_JAR"; exit 1; }
export JAVA_HOME="$JDK" PATH="$JDK/bin:$PATH"

rm -rf build && mkdir -p build/res build/gen build/classes build/dex
# سر GS من ملف محلي مستبعد من Git (local-secrets.properties، مفتاح gs.secret):
# يولد GsSecret.java داخل build/ فقط، ولا يُطبع أبدا. غيابه = قيمة فارغة وبناء ينجح
# (الوجبات تظهر فشلا نظيفا في التطبيق).
GS_SECRET_VALUE=""
if [ -f local-secrets.properties ]; then
  GS_SECRET_VALUE="$(sed -n 's/^gs\.secret=//p' local-secrets.properties | head -n 1 | tr -d '\r' || true)"
fi
GS_ESCAPED="$(printf '%s' "$GS_SECRET_VALUE" | sed 's/\\/\\\\/g; s/"/\\"/g')"
mkdir -p build/gen/dz/guelma/upp
printf 'package dz.guelma.upp;\n\n/** مولد من local-secrets.properties وقت البناء — لا يحرر ولا يرفع. */\nfinal class GsSecret {\n    static final String VALUE = "%s";\n}\n' \
  "$GS_ESCAPED" > build/gen/dz/guelma/upp/GsSecret.java
unset GS_SECRET_VALUE GS_ESCAPED
"$BT/aapt2" compile --dir res -o build/res.zip
"$BT/aapt2" link -o build/upp-unsigned.apk -I "$ANDROID_JAR" \
  --manifest AndroidManifest.xml -A assets --java build/gen build/res.zip
find src build/gen -name '*.java' > build/sources.txt
"$JDK/bin/javac" -encoding UTF-8 -source 17 -target 17 \
  -cp "$ANDROID_JAR" -d build/classes @build/sources.txt
"$BT/d8" --lib "$ANDROID_JAR" --output build/dex \
  $(find build/classes -name '*.class')
cp build/upp-unsigned.apk build/upp.apk
(cd build/dex && zip -q ../upp.apk classes.dex)
"$BT/zipalign" -f 4 build/upp.apk build/upp-aligned.apk

if [ "$MODE" = "release" ]; then
  : "${KEYSTORE:?set KEYSTORE}" "${KEY_ALIAS:?set KEY_ALIAS}" "${KS_PASS:?set KS_PASS}"
else
  # مفتاح debug ثابت خارج build/ حتى يبقى التوقيع نفسه والتثبيت فوق النسخة السابقة يخدم
  KEYSTORE=debug.jks; KEY_ALIAS=uppdebug; KS_PASS=uppdebug
  [ -f "$KEYSTORE" ] || "$JDK/bin/keytool" -genkeypair -keystore "$KEYSTORE" -alias "$KEY_ALIAS" \
    -keyalg RSA -keysize 2048 -validity 3650 \
    -storepass "$KS_PASS" -keypass "$KS_PASS" -dname "CN=UPP Debug" >/dev/null 2>&1
fi
"$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" \
  --ks-pass "pass:$KS_PASS" --key-pass "pass:$KS_PASS" \
  --out "build/upp-$MODE.apk" build/upp-aligned.apk
"$BT/apksigner" verify "build/upp-$MODE.apk"
ls -lh "build/upp-$MODE.apk"
echo "OK build/upp-$MODE.apk"
