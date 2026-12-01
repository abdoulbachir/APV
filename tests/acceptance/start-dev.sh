#!/bin/bash
# Environment A: dev profile, the disposable marked database of this harness, fictional fixtures. HTTP only.
# Email goes to this harness's mail catcher; every link starts with the preview server's origin. r1 alone
# makes 150 accounts, each by an emailed link, so the site-wide hourly sending limit is raised here only.
HERE="$(cd "$(dirname "$0")" && pwd)"; REPO="$(cd "$HERE/../.." && pwd)"; . "$HERE/env/secrets.env"
cd "$REPO/backend"
exec env -i PATH="$PATH" HOME="$HOME" APV_DATABASE_URL=jdbc:postgresql://127.0.0.1:55432/apv APV_DATABASE_USER=apv APV_DATABASE_PASSWORD="$DEV_DB_PASSWORD" \
  APV_PORT=8080 APV_FIXTURES_PATH=../contract/fixtures/dataset.json APV_FIXTURES_MEDIA_ROOT=../contract/fixtures APV_EVIDENCE_ROOT="$HERE/env/evidence-dev" APV_TEAM_PHOTO_ROOT="$HERE/env/team-photos-dev" \
  APV_MAILPIT_SMTP_PORT=51025 APV_PUBLIC_ORIGIN=http://127.0.0.1:4173 APV_EMAIL_MAX_PER_HOUR=5000 \
  java -jar target/apv-backend-0.1.0-SNAPSHOT.jar --spring.profiles.active=dev
