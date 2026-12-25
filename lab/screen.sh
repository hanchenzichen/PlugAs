#!/bin/bash
# Tries the second screen from the root helper on, with a played computer in a network namespace. Nothing outside it is changed,
# apart from a network interface named p2p-t0 while this runs.
# Needs root, tools/run-tests.sh run once, what tools/build-native.sh needs, and
#   apt install iproute2 gstreamer1.0-tools gstreamer1.0-plugins-{base,good,bad,ugly}
set -euo pipefail
root=$(cd "$(dirname "$0")/.." && pwd); cache=${PLUGAS_CACHE:-$HOME/.cache/plugas-build}; out=$root/build/lab; work=$(mktemp -d)
java -cp "$cache/kotlinc/*" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -nowarn -jvm-target 1.8 \
  -cp "$cache/kotlin-stdlib-1.9.25.jar" -d "$out" "$root/core/src/main/kotlin" "$root/lab"
"$root/tools/build-native.sh" "$out" > /dev/null
tidy() { ip netns pids pc 2>/dev/null | xargs -r kill 2>/dev/null || true; ip netns del pc 2>/dev/null || true; ip link del p2p-t0 2>/dev/null || true; rm -r "$work"; }
trap tidy EXIT
ip netns del pc 2>/dev/null || true; ip link del p2p-t0 2>/dev/null || true
ip netns add pc; ip link add p2p-t0 type veth peer name eth9 netns pc
ip addr add 192.168.49.1/24 dev p2p-t0; ip link set p2p-t0 up
ip -n pc addr add 192.168.49.7/24 dev eth9; ip -n pc addr add 192.168.49.8/24 dev eth9; ip -n pc link set eth9 up; ip -n pc link set lo up
# Stands in for Android's Wi-Fi, see WfdGate.kt: says "ready", waits for the end of its input, puts back what was before.
cat > "$work/gate" <<G
#!/bin/bash
case " \$(cat $work/refuse 2>/dev/null) " in *" \$1 "*) echo "SecurityException"; exit 1;; esac
echo "\$1 \$2 \$(id -u) \$(id -G)" > $work/wifi; echo "before: type 0"; echo ready
cat > /dev/null
echo before > $work/wifi
G
chmod +x "$work/gate"; echo before > "$work/wifi"; chmod 755 "$work"; chmod 666 "$work/wifi"; mkdir -p "$work/media"
java -Dlab.work="$work" -Dlab.folder="$root/lab" -Dlab.programs="$out/lib/x86_64" -cp "$out:$cache/kotlin-stdlib-1.9.25.jar" app.plugas.lab.ScreenLab 2>&1 | grep -v 'Picked up'
