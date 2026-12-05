#!/bin/bash
# Runs a browser in Playwright's Linux image, for an engine that cannot start on this machine
# (Firefox on macOS 27). The scripts then connect to it: APV_BROWSER_WS=ws://127.0.0.1:53333/.
#   apv-m1b-accept-browser  127.0.0.1:53333  Playwright 1.57.0 run-server (the client's version)
# Inside the container, a forwarder makes the harness's own ports (4173, 8443, 8080, 8081) answer on
# 127.0.0.1 and passes them to this machine, so pages keep the origins the server allows, and the
# servers here see the requests come from 127.0.0.1. teardown.sh removes the container.
set -Eeuo pipefail
NAME=apv-m1b-accept-browser
if docker ps -a --format '{{.Names}}' | grep -qx "$NAME"; then echo "Refused: a container named $NAME already exists. Run teardown.sh first." >&2; exit 1; fi
FWD='const n=require("net");for(const p of [4173,8443,8080,8081])n.createServer(s=>{const t=n.connect(p,"host.docker.internal");s.pipe(t).pipe(s);t.on("error",()=>s.destroy());s.on("error",()=>t.destroy())}).listen(p,"127.0.0.1")'
docker run -d --name "$NAME" --init --user pwuser --workdir /home/pwuser -e FWD="$FWD" -p 127.0.0.1:53333:3000 \
  mcr.microsoft.com/playwright:v1.57.0-noble \
  sh -c 'node -e "$FWD" & exec npx -y playwright@1.57.0 run-server --port 3000 --host 0.0.0.0' >/dev/null
for attempt in $(seq 1 60); do
  if docker logs "$NAME" 2>&1 | grep -q "Listening on"; then echo "APV_BROWSER_WS=ws://127.0.0.1:53333/"; exit 0; fi
  sleep 2
done
echo "The browser server did not start; see: docker logs $NAME" >&2; exit 1
