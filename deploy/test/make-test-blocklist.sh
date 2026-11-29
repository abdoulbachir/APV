#!/bin/bash
# A synthetic breached-password list for the private test site only, instead of the download of
# several tens of gigabytes (docs/backend-password-blocklist.md). It has the size the backend demands
# under production rules (100 million entries, about 2 GB) but they are the hashes of nothing, plus
# five known passwords: "password", "123456", "qwerty", "iloveyou" and "breached-example-passphrase-2026".
# So on this site only those five are refused as breached. Never use this list for a real deployment.
#
#   deploy/test/make-test-blocklist.sh <folder>
#
# Needs Java 21 (with jshell). Prints the lines to put in deploy/test/.env.
set -euo pipefail
OUT="${1:?Give the folder for the list, for example ~/apv-test-blocklist}"
REPO="$(cd "$(dirname "$0")/../.." && pwd)"
mkdir -p "$OUT"; OUT="$(cd "$OUT" && pwd)"; FILE="$OUT/test-synthetic.bin"
( cd "$REPO/backend" && ./mvnw --batch-mode --no-transfer-progress -q -DskipTests package )
JSH="$(mktemp)"; trap 'rm -f "$JSH"' EXIT
printf 'org.apvgakasinay.support.TestBlocklist.write(java.nio.file.Path.of("%s"), 100_000_000L, java.util.List.of("password","123456","qwerty","iloveyou","breached-example-passphrase-2026"), "apv-sha1-sorted-v1");\n/exit\n' "$FILE" > "$JSH"
( cd "$REPO/backend" && jshell --class-path target/test-classes "$JSH" >/dev/null && java -jar target/apv-backend-*.jar blocklist verify "$FILE" )
echo
echo "APV_BLOCKLIST_DIR=$OUT"
echo "APV_BLOCKLIST_FILE=test-synthetic.bin"
echo "APV_PASSWORD_BLOCKLIST_SHA256=$(sha256sum "$FILE" | cut -d' ' -f1)"
