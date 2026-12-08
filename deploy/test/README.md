# Private test site under production rules

Runs the whole application in Docker on one machine, the way production would behave: HTTPS, no development profile, no fictional data, staff accounts created with the operator command. Email is off and public sign-up closed unless you set them up (see "Email"). It is for testing by hand (the manual test rounds, the latest `Manual Test Round 3 (production order)`) before any real deployment.

**It is not the production deployment.** Backups, monitoring, updates, a separate database role and hosting are not addressed here. Wipe it when testing is over.

Three containers: PostgreSQL, the backend, and a web container (Caddy) that serves the built frontend with the project's policy headers, ends TLS and forwards `/api` and `/media/public` to the backend. Only the web container is reachable from outside.

## Before the first start

1. **The breached-password list.** The backend refuses to start without it under production rules. Build it once as `docs/backend-password-blocklist.md` describes (a download of a few tens of gigabytes) and put the `.bin` file and its `.manifest` in one folder on this machine. For a short private test you can instead make a synthetic list of the required size with `deploy/test/make-test-blocklist.sh <folder>` (about 2 GB, Java 21 needed): it refuses only five known passwords, so it is for this test site only, never for a real deployment. The script prints the three `.env` lines to use. With Docker Desktop, put the list in a folder Docker shares (your home folder is, `/tmp` is not), or the backend cannot mount it.
2. **The name testers will type.** It must be the same for everyone and must reach this machine: a name in your home DNS, a public name, or the machine's address on the home network (for example `192.168.1.20`; it must not change while testing). The backend accepts sign-in only from that exact origin.
3. **Settings.** From the repository root:

   ```bash
   cp deploy/test/.env.example deploy/test/.env
   chmod 600 deploy/test/.env
   ```

   Fill in every line. `deploy/test/.env` is ignored by git; never commit it.

## Start

```bash
docker compose --env-file deploy/test/.env -f deploy/test/compose.yaml up -d --build
docker compose --env-file deploy/test/.env -f deploy/test/compose.yaml ps
```

The first build takes a few minutes. The backend checks the whole list at every start, which takes some seconds; the web container waits for it.

The commands below shorten the first part to `dc`:

```bash
alias dc='docker compose --env-file deploy/test/.env -f deploy/test/compose.yaml'
```

## Certificates

- **`APV_TLS=internal` (default).** The web container makes its own private certificate authority. Browsers warn until its root certificate is installed on each test device, and some features (saving passwords on iPhone, for one) need it installed. Copy it out once, after the first start:

  ```bash
  dc cp web:/data/caddy/pki/authorities/local/root.crt ./apv-test-root.crt
  ```

  Install it on each device as a trusted root (on iPhone also enable it under Settings, General, About, Certificate Trust Settings). Remove it from the devices when testing is over. The file is not secret, but a device that trusts it trusts anything this test server signs: keep the `apv-test-web` volume private.
- **`APV_TLS=you@example.org`.** For a public name whose ports 80 and 443 reach this machine: a public certificate is obtained automatically and nothing is installed on devices.

## The first administrator

Staff accounts are never created over the web. With the site running:

```bash
dc run --rm backend operator create-super-admin
```

It asks for the email and the display name on the terminal and prints a one-time credential, valid 60 minutes. Open `https://<your name>/auth/set-password`, enter the credential, choose a password, then set up the authenticator. Other commands (`create-admin`, `issue-password-reset`, `recover-staff-access`, `list-staff`...) work the same way; see `backend/README.md`.

The first operator command marks the database as real, for ever.

## What testers will see

- **No fictional data**, and none can be loaded into this database. The migrations create only what every database has: the general fund, the six starting categories, the three currencies and the fixed euro rate. Cases, payment methods, the US dollar rate and the team are entered by hand, as on the real site.
- **Gifts to the general fund** work as on the real site once a payment method is active: a visitor reports a gift with a screenshot, keeps the tracking code, and staff review it at `/admin/donations`. Staff can also record a gift by hand.
- **Payment methods** are set by the super administrator at `/admin/payment-methods`: created, their recipient details published, then activated with an attestation. On a test site use invented recipient details, and say "test site" in the attestation. The operator commands of `backend/README.md` (`payment-method-create`, `payment-method-publish-details`, `payment-method-activate`) still work.
- **The team on the About page** is managed by staff at `/admin/team`, photos included. Screenshots and photos are kept in the `apv-test-evidence` and `apv-test-team-photos` volumes.
- **Cases** are written by administrators and reviewed by the super administrator at `/admin/cases` (contract 0.9.0). Case pictures are kept in the `apv-test-case-pictures` volume. Emails about new cases go only to accounts that turned them on.
- **"Create an account"** is closed while email is off (the default): sign-up works only by an emailed link, so without email no donor account can be created, and visitors give without one. With email set up and `APV_REGISTRATION_OPEN=true` it opens, together with "Forgot your password?", gift emails and change of address (see "Email").
- Sessions end after 30 minutes without activity for staff.

## Email

Off by default. The backend then sends nothing, sign-up stays closed and the email operations answer `email_unavailable`.

To try email on the test site, fill in the email lines of `deploy/test/.env` and set `APV_EMAIL_ENABLED=true`, then `APV_REGISTRATION_OPEN=true` to open sign-up:

- **A mailbox for testing only.** Never the production mailbox: its SMTP token is created at the production step and never shared. Any SMTP submission service will do if it offers **STARTTLS on port 587** with a **publicly trusted certificate**; under production rules the backend refuses a plaintext server and the development profile's trusted test certificate.
- **`APV_EMAIL_OUTBOX_KEY`:** its own random key (`openssl rand -base64 32`). Queued emails are sealed with it until they are sent; changing it abandons those not yet sent.
- **Links** in the emails start with `APV_PUBLIC_ORIGIN`, so testers open them on the test site.
- **Check it** with the operator commands of `backend/README.md`: `dc run --rm backend operator email-test` sends one message to an address typed on the terminal and prints the outcome; `email-status` prints counts by kind and state. Neither prints an address or a token.

The backend refuses to start, naming the setting but never its value, when email is on and a setting is missing or wrong, or when sign-up is open with email off.

## Known limits of this setup

- **Client addresses.** Rate limits count per client address. On Docker Desktop, and with some Docker network settings, every client appears to the site under one internal address, so testers share one budget: five wrong passwords by one tester can lock out the others for up to 15 minutes. On a Linux server with the default Docker engine the real addresses are normally seen. Check with `dc exec postgres psql -U apv apv -c "select distinct client_address from audit_event"`.
- **Another HTTPS port.** If `APV_HTTPS_PORT` is not 443, put the port in `APV_PUBLIC_ORIGIN` and have testers type the full `https://name:port` address: the redirect from plain HTTP goes to port 443.
- **The database role owns its tables**, as in development. A separate role is a decision for the real deployment.
- No backup. Losing the `apv-test-postgres` volume or `APV_MFA_ENCRYPTION_KEY` loses the accounts.

## Logs

```bash
dc logs -f backend
dc logs -f web
```

## Wipe everything

```bash
dc down -v --rmi local
rm deploy/test/.env
```

This deletes the database, the screenshots and team photos, the certificates and the images. The breached-password list is yours to keep or delete. Remove the test root certificate from the devices.
