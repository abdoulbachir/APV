#!/bin/bash
# Removes what setup.sh created, by exact name and port, and nothing else: the four processes, the three
# containers (and the browser server of browser-server.sh), the two volumes, and the generated env/ folder. evidence/ is kept.
HERE="$(cd "$(dirname "$0")" && pwd)"
# Linux has ss and /proc; macOS has neither, so lsof and ps there.
listener() { if command -v ss >/dev/null; then ss -ltnp 2>/dev/null | grep -E ":$1\s" | sed -nE 's/.*pid=([0-9]+).*/\1/p' | head -1; else lsof -nP -t -iTCP:"$1" -sTCP:LISTEN 2>/dev/null | head -1; fi; }
command_of() { if [ -r "/proc/$1/cmdline" ]; then tr '\0' ' ' < "/proc/$1/cmdline"; else ps -o command= -p "$1"; fi; }
for port in 8080 8081 4173 8443; do
  pid="$(listener "$port")"
  # Only a process this harness starts: the backend jar, the preview server or the HTTPS front.
  if [ -n "$pid" ] && command_of "$pid" | grep -q -E 'apv-backend|vite\.js preview|tls-proxy\.mjs'; then kill "$pid" && echo "Stopped the process on port $port."; fi
done
docker rm -f apv-m1b-accept-dev apv-m1b-accept-prod apv-m1b-accept-mail apv-m1b-accept-browser 2>/dev/null
docker volume rm apv-m1b-accept-dev apv-m1b-accept-prod 2>/dev/null
rm -rf "$HERE/env"
left="$(docker ps -a --format '{{.Names}}' | grep -c '^apv-m1b-accept-') containers, $(docker volume ls -q | grep -c '^apv-m1b-accept-') volumes"
if [ "$left" = "0 containers, 0 volumes" ]; then echo "Removed. Logs and results remain in $HERE/evidence."; else echo "NOT fully removed: $left of this harness remain (is Docker running?)." >&2; exit 1; fi
