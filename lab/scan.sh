#!/bin/bash
# Reads the pictures from lab/scan-pictures.py and fails if one is misread or too many are missed.
# Needs: tools/run-tests.sh run once. Usage: lab/scan.sh <folder with the pictures>
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}; out=$root/build/scan
java -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 1.8 \
  -cp "$cache/kotlin-stdlib-1.9.25.jar" -d "$out" "$root/core/src/main/kotlin" "$root/lab/ScanMain.kt"
java -cp "$out:$cache/kotlin-stdlib-1.9.25.jar" app.plugas.lab.ScanMainKt "$1"
