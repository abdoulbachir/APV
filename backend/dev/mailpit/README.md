# Local mail catcher certificate

A self-signed certificate for `localhost` and `127.0.0.1`, valid until 2126, and its key. They let the
local mail catcher (Mailpit, `compose.yaml` and the integration tests) require STARTTLS, so the
development and test profiles run the same code path as production: STARTTLS required, the server's
certificate verified for its host (contract/email.md 2.1).

**Not a secret.** They protect nothing but a mail catcher on the developer's own machine, and they are
trusted only through `apv.email.smtp.trusted-certificate`, which the application refuses outside the
`dev` and `test` profiles. Never use them for anything else.

Regenerate with:

    openssl req -x509 -newkey rsa:2048 -nodes -days 36500 \
      -keyout local-catcher-key.pem -out local-catcher-cert.pem \
      -subj "/CN=localhost/O=APV-GAKASINAY local mail catcher (not a secret)" \
      -addext "subjectAltName=DNS:localhost,IP:127.0.0.1"
