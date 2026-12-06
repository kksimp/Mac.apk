#!/bin/sh
# Run against a built framework jar; requires JDK 21+ and Python 3.
set -eu
if [ "$#" -ne 1 ]; then
    echo "Usage: $0 /path/to/android-framework.jar" >&2
    exit 2
fi
framework=$1
test_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
scratch=$(mktemp -d "${TMPDIR:-/tmp}/macapk-memory-dex.XXXXXX")
trap 'rm -rf -- "$scratch"' EXIT HUP INT TERM
java_bin="${JAVA_HOME:+$JAVA_HOME/bin/}java"
javac_bin="${JAVA_HOME:+$JAVA_HOME/bin/}javac"
python3 "$test_dir/generate_memory_dex_fixtures.py" "$scratch/fixtures"
"$javac_bin" --release 21 -cp "$framework" -d "$scratch/classes" \
    "$test_dir/MutableMemoryDexTest.java" "$test_dir/SharedMemoryDexTest.java"
offset=$(python3 -c 'import json,sys; print(json.load(open(sys.argv[1]))["mutable.dex"]["instruction_offset"])' "$scratch/fixtures/fixtures.json")
"$java_bin" --add-opens=java.base/java.lang=ALL-UNNAMED \
    -cp "$scratch/classes:$framework" dalvik.system.MutableMemoryDexTest \
    "$scratch/fixtures/mutable.dex" "$offset"
"$java_bin" --add-opens=java.base/java.lang=ALL-UNNAMED \
    -cp "$scratch/classes:$framework" dalvik.system.SharedMemoryDexTest \
    "$scratch/fixtures/caller.dex" "$scratch/fixtures/provider.dex"
