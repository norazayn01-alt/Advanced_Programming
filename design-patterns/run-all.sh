#!/usr/bin/env bash
set -euo pipefail

if command -v javac >/dev/null 2>&1 && java -version >/dev/null 2>&1; then
    JAVAC_BIN="javac"
    JAVA_BIN="java"
elif [ -x "/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home/bin/javac" ]; then
    JAVAC_BIN="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home/bin/javac"
    JAVA_BIN="/Applications/IntelliJ IDEA.app/Contents/jbr/Contents/Home/bin/java"
else
    echo "Error: No JDK found in PATH or IntelliJ IDEA JBR." >&2
    exit 1
fi

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
EXERCISES=(
    "ex1-singleton"
    "ex2-factory-method"
    "ex3-facade"
    "ex4-adapter"
)

for ex in "${EXERCISES[@]}"; do
    echo "=== Running $ex ==="
    rm -rf "$ROOT_DIR/$ex/out"
    mkdir -p "$ROOT_DIR/$ex/out"
    (
        cd "$ROOT_DIR/$ex"
        "$JAVAC_BIN" -d out src/*.java
        "$JAVA_BIN" -cp out Main
    )
done

echo "All 4 exercises passed!"
