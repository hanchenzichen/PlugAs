#!/bin/bash
# Reads the phone's NFC tag and uses it as a security key, with programs that others wrote for real readers.
# Only the radio is left out. No virtual machine needed.
# Needs: pip install fido2 ndeflib nfcpy, what tools/run-tests.sh needs, a JDK.
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}; out=$root/build/lab-nfc
java -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 1.8 \
  -cp "$cache/kotlin-stdlib-1.9.25.jar" -d "$out" "$root/core/src/main/kotlin" "$root/lab"
python3 -I "$root/lab/nfc-client.py" java -Xshare:auto -XX:TieredStopAtLevel=1 -cp "$out:$cache/kotlin-stdlib-1.9.25.jar" app.plugas.lab.NfcMainKt
