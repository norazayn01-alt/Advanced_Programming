#!/usr/bin/env bash
# Compiles and runs every exercise harness. Exercises start red; the goal is to turn them all green.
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

cd "$(dirname "$0")" || exit 1
for d in ex*/; do
  d=${d%/}
  echo "################ $d"
  rm -rf "$d/out"
  if "$JAVAC_BIN" -d "$d/out" "$d"/src/*.java; then
    if "$JAVA_BIN" -cp "$d/out" Main; then echo "[$d] PASSED"; else echo "[$d] NOT YET"; exit 1; fi
  else
    echo "[$d] DOES NOT COMPILE"
    exit 1
  fi
  echo
done
