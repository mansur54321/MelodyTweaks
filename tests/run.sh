#!/usr/bin/env bash
set -euo pipefail
root="$(cd "$(dirname "$0")/.." && pwd)"
classes="$(mktemp -d "${TMPDIR:-/tmp}/melody-tests.XXXXXX")"
trap 'rm -rf "$classes"' EXIT
src="$root/app/src/main/java/dev/sus/melodytweaks"
javac -encoding UTF-8 -d "$classes" "$src/ToneContainer.java" "$src/ToneProtocol.java" \
  "$src/TransferProfile.java" "$src/ToneTransfer.java" "$src/HookPolicy.java" "$src/RootCommandResult.java" "$root/tests/CoreTests.java"
java -cp "$classes" dev.sus.melodytweaks.CoreTests "$root"
python3 -m unittest discover -s "$root/tests" -p 'test_*.py' -v
