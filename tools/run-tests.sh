#!/bin/bash
# Runs the unit tests without Gradle. Needs the downloads of tools/build-apk.sh.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}; out=$root/build/tests
for f in junit/junit/4.13.2/junit-4.13.2.jar org/hamcrest/hamcrest-core/1.3/hamcrest-core-1.3.jar; do
  [ -s "$cache/${f##*/}" ] || curl -fsSL --retry 4 -o "$cache/${f##*/}" "https://repo.maven.apache.org/maven2/$f"
done
libs=$cache/junit-4.13.2.jar:$cache/hamcrest-core-1.3.jar:$cache/kotlin-stdlib-1.9.25.jar
java -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 1.8 \
  -cp "$libs" -d "$out" "$root/core/src/main/kotlin" "$root/core/src/test/kotlin"
java -cp "$out:$libs" org.junit.runner.JUnitCore app.plugas.core.CoreTest app.plugas.core.WirelessTest app.plugas.core.WebcamTest app.plugas.core.SoundTest app.plugas.core.KeyTest app.plugas.core.TouchTest app.plugas.core.InputTest app.plugas.core.InfraredTest app.plugas.core.PrintTest app.plugas.core.CardTest app.plugas.core.SensesTest app.plugas.core.DisplayTest app.plugas.core.RoomTest app.plugas.core.scan.ScanTest app.plugas.core.screen.ScreenTest
