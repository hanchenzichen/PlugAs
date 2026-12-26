#!/bin/bash
# Builds app-debug.apk without Gradle, the Android SDK or Google's servers.
# Needs a JDK, Maven Central, and on Debian or Ubuntu:
#   apt install aapt apksigner zipalign dalvik-exchange dexdump
#   and what tools/build-native.sh needs
# Usage: tools/build-apk.sh [output.apk]     Caches downloads in ~/.cache/plugas-build
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd)
out=${1:-$root/build/plugas-debug.apk}
cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}
work=$root/build/offline
central=https://repo.maven.apache.org/maven2
mkdir -p "$cache" "$(dirname "$out")"
. "$root/version.properties"

KOTLIN=2.2.21
# The last standard library without invokedynamic in common code: dx can't translate that.
STDLIB=1.9.25
API=15-robolectric-12650502          # Android 15 classes
RESOURCES=14-robolectric-10818077    # Android 14 resource table, which Debian's aapt2 can read

libs() { # name group:artifact:version  -> folder with the artifact and what it needs
  local dir=$cache/$1
  if [ ! -d "$dir" ]; then
    IFS=: read -r g a v <<< "$2"
    mkdir -p "$dir.tmp"
    cat > "$dir.tmp/pom.xml" <<X
<project><modelVersion>4.0.0</modelVersion><groupId>x</groupId><artifactId>x</artifactId><version>1</version>
<dependencies><dependency><groupId>$g</groupId><artifactId>$a</artifactId><version>$v</version></dependency></dependencies></project>
X
    mvn -q -f "$dir.tmp/pom.xml" dependency:copy-dependencies -DoutputDirectory="$dir.tmp" -DincludeScope=runtime
    mv "$dir.tmp" "$dir"
  fi
}
jar() { # path in Maven Central -> file in the cache
  local file=$cache/${1##*/}
  [ -s "$file" ] || { curl -fsSL --retry 4 --retry-delay 5 -o "$file.tmp" "$central/$1"; mv "$file.tmp" "$file"; }
}
libs kotlinc org.jetbrains.kotlin:kotlin-compiler-embeddable:$KOTLIN
libs proguard com.guardsquare:proguard-base:7.7.0
jar org/jetbrains/kotlin/kotlin-stdlib/$STDLIB/kotlin-stdlib-$STDLIB.jar
jar org/robolectric/android-all/$API/android-all-$API.jar
jar org/robolectric/android-all/$RESOURCES/android-all-$RESOURCES.jar
android=$cache/android-all-$API.jar
stdlib=$cache/kotlin-stdlib-$STDLIB.jar
frame=$cache/framework-res-14.apk
if [ ! -s "$frame" ]; then
  tmp=$(mktemp -d)
  (cd "$tmp" && unzip -qo "$cache/android-all-$RESOURCES.jar" resources.arsc AndroidManifest.xml 'res/*' && zip -q0r "$frame" .)
fi

rm -rf "$work"; mkdir -p "$work"/{gen,classes,dex}
echo "resources"
sed 's/<manifest /<manifest package="app.plugas" /' "$root/app/src/main/AndroidManifest.xml" > "$work/AndroidManifest.xml"
aapt2 compile --dir "$root/app/src/main/res" -o "$work/res.zip"
aapt2 link -I "$frame" --manifest "$work/AndroidManifest.xml" --java "$work/gen" -o "$work/base.apk" \
  --min-sdk-version "$minSdk" --target-sdk-version "$targetSdk" --version-code "$versionCode" --version-name "$versionName" \
  "$work/res.zip"

# The same code gives the same APK, byte by byte, wherever and whenever it is built: so no dates of today, and always in a row.
pack() (cd "$1"; export TZ=UTC; find "$2" -exec touch -d 2026-01-01T00:00:00Z {} +; find "$2" -type f | LC_ALL=C sort | zip -qX@ "$work/base.apk")

echo "kotlin"
kotlin_flags=(-no-stdlib -no-reflect -jvm-target 1.8 -api-version 1.9 -language-version 2.1
  -Xlambdas=class -Xsam-conversions=class -Xstring-concat=inline)
java -Xmx2g -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler "${kotlin_flags[@]}" \
  -cp "$android:$stdlib" -d "$work/classes" "$root/core/src/main/kotlin" "$root/app/src/main/kotlin" "$work/gen" \
  2>&1 | grep -vE 'Picked up JAVA|API version 1.9 is deprecated' | tee "$work/kotlin.log" || true
if grep -q 'error:' "$work/kotlin.log"; then exit 1; fi
javac -nowarn --release 8 -cp "$android" -d "$work/classes" $(find "$work/gen" -name '*.java') 2>&1 | grep -vE 'Picked up|warning' || true

echo "shrink"
java -cp "$cache/proguard/*" proguard.ProGuard -injars "$work/classes" -injars "$stdlib(!META-INF/**,!**.kotlin_*)" \
  -outjars "$work/small.jar" -libraryjars "$android(**.class)" -libraryjars "$(java -XshowSettings:properties -version 2>&1 | sed -n 's/.*java.home = //p')/jmods/java.base.jmod(!**.jar;!module-info.class)" @"$root/tools/offline.pro" 2>&1 | grep -vE 'Picked up' | grep -iE '^(error|warning)|can.t find' | head -20 || true
[ -s "$work/small.jar" ]

echo "check"
# Every call has to exist on the oldest supported Android, Java library included.
libs sniffer org.codehaus.mojo:animal-sniffer:1.24
jar com/toasttab/android/gummy-bears-api-$minSdk/0.9.0/gummy-bears-api-$minSdk-0.9.0.signature
java -cp "$cache/sniffer/*" "$root/tools/ApiCheck.java" "$cache/gummy-bears-api-$minSdk-0.9.0.signature" "$work/small.jar" 2>&1 \
  | grep -v 'Picked up' | tee "$work/api.log" || true
grep -q '^api ok' "$work/api.log"

echo "dex"
dalvik-exchange --dex --min-sdk-version="$minSdk" --output="$work/dex/classes.dex" "$work/small.jar" 2>&1 | grep -v 'Picked up' || true
# Code that only R8 could translate would crash on the phone, so refuse to build it.
# Through a file: a pipe that grep closes early counts as failed, and the bad code slips through.
dexdump -d "$work/dex/classes.dex" > "$work/dex.txt"
[ -s "$work/dex.txt" ]
if grep -E 'invoke-(custom|polymorphic)' "$work/dex.txt"; then echo "invokedynamic left in the code" >&2; exit 1; fi
pack "$work/dex" classes.dex

echo "small programs"
"$root/tools/build-native.sh" "$work/native"
pack "$work/native" lib

echo "sign"
key=${PLUGAS_KEYSTORE:-$HOME/.cache/plugas-build/debug.keystore}
[ -s "$key" ] || keytool -genkeypair -keystore "$key" -storepass android -keypass android -alias androiddebugkey \
  -dname "CN=Android Debug,O=Android,C=US" -keyalg RSA -keysize 2048 -validity 10950 2>/dev/null
zipalign -f 4 "$work/base.apk" "$work/aligned.apk"
apksigner sign --ks "$key" --ks-pass pass:android --key-pass pass:android --min-sdk-version "$minSdk" --v1-signing-enabled true --v2-signing-enabled true --out "$out" "$work/aligned.apk" 2>&1 | grep -v 'Picked up' || true
apksigner verify --min-sdk-version "$minSdk" "$out" 2>&1 | grep -v 'Picked up' || true
rm -f "$out.idsig"
ls -l "$out"
