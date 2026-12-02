# Public pictures and privacy

Rules for every picture address and every public response in `openapi.yaml`.
Uploading and storing pictures is built in a later milestone. Nothing here is implemented yet.

## 1. Picture addresses

Every picture address in a public response is a `MediaPath`:

```
/media/public/<token>/<variant>.<format>
```

- It is a path on the site's own origin. It is never an absolute URL, so a response can never make a visitor's browser load a picture from another site.
- `<token>` is at least 22 random URL-safe characters (128 bits or more). It is not the case code, not a counter and not derived from the file, so addresses cannot be guessed or listed.
- `<variant>` is the size, for example `display` or `thumb`.
- The file served is a re-encoded copy made by the server. The original upload, its file name and its embedded data (location, camera, date) are never served.

The schema pattern enforces the shape. `npm run validate` rejects a response with an absolute URL, a private route or a short token.

## 2. What the public route serves

`GET /media/public/<token>/<variant>` answers only when all of these are true at the moment of the request:

1. The token belongs to a picture of a public kind: profile picture, case cover, case gallery, update picture, team member photo.
2. The picture is approved for publication and its consent, where one is required, is recorded and not withdrawn.
3. Its owner is public: the case is not a draft, or the person has agreed to show their profile picture and has described it (version 0.7.0, `donor-accounts.md` 6), or the team member is published with an attestation that covers the photo (`team-members.md`, sections 5 and 6).

Otherwise the answer is 404, the same as for a token that never existed. Draft pictures, withdrawn pictures, private supporting documents, payment screenshots and disbursement evidence have no public token at all; they are reachable only through authenticated routes.

## 3. Caching

| Response | Header | Reason |
|---|---|---|
| Public pictures | `Cache-Control: public, max-age=300` | Five minutes keeps pages fast and bounds how long a withdrawn picture can linger in a cache. |
| Public API responses | `Cache-Control: no-cache` with an `ETag` | Totals must be current. The browser may reuse a response only after checking with the server. |
| Private files and authenticated responses | `Cache-Control: no-store` | Never written to a shared or disk cache. |

## 4. Withdrawing consent

When consent for a picture is withdrawn, or a case returns to private handling:

1. The server stops serving the picture at once. The address answers 404 from the next request.
2. The token is retired and never reused. If the picture is published again later, it gets a new token.
3. Browser and proxy caches can keep showing their copy for up to five minutes.

What this cannot do, and must not be claimed to anyone:

- It does not remove copies that were already downloaded, saved or captured in a screenshot.
- It does not remove copies held by third parties, such as a messaging application that fetched a preview.
- Changing an address does not revoke anything by itself. Only the server refusing to serve the file does, and only for future requests.

Administrators must be told this before they publish a picture of a person, which is why consent is recorded first.

## 5. Public responses contain only public fields

- Every object schema in `openapi.yaml` is closed with `additionalProperties: false`. A server response carrying an extra property fails contract tests.
- `npm run validate` fails if a public schema gains a property whose name suggests private data (real name, contact, email, phone, notes, visibility, consent and similar), if a picture property does not use `MediaPath`, or if `draft` enters the public status list.
- The backend builds each public response by copying named fields into a dedicated public type. It never serializes a database row or an internal object. This is the server-side allowlist; the closed schemas are its test.
- Clients still ignore properties they do not know, so a later contract version can add fields.

## 6. Donors and authors

| Donation visibility | Ledger | Donor list | Name | Picture |
|---|---|---|---|---|
| Named | Counted | Listed | Shown | Shown only with the donor's separate consent to show their picture |
| Anonymous | Counted | Listed | Null | Never |
| Hidden | Counted | Not listed | Never | Never |

Agreeing to be named and agreeing to show a profile picture are two independent choices. An administrator's picture beside an update follows the same rule.

From version 0.7.0 the picture column is operational (`donor-accounts.md` 6.3): a named gift linked to an account shows that account's picture when its owner described it and chose to show it, with `avatarAlt` and `avatarAltLanguage` beside `avatarUrl`. The consent is per person, not per gift, and a gift that is not listed by name never shows one.

### 6.1 Recent donors of all cases

`GET /donors/recent` (version 0.6.0) feeds the moving row of recent supporters on the home page. **[Owner request of 2026-11-29]**

- **The case lists, joined.** It is the union of `GET /cases/{code}/donors` over every case that is not a draft and the general fund, newest first, cut to `limit` (1 to 20, default 12). A gift is in it exactly when it is in its case's list, with the same `id`, name and date: confirmed, not hidden, a net amount above zero after refunds and reversals. A later "show less" (`donation-lifecycle.md` 8.4) applies at once, as in the case list. Nothing can be listed here that a case list does not show.
- **Five fields.** `id`, `name` (null when anonymous), `caseCode`, `caseTitle` in the response's language (the fund's title for `FUND`), `date`. **No amount and no picture: the owner's default.** No payer name, contact, reference or account, as in every public response (section 5).
- **Like the other public reads.** `GET` only, no session, `Accept-Language` with `Content-Language` and `Vary`, `Cache-Control: no-cache` with an `ETag`, and no rate limit of its own in this version. `limit` outside 1 to 20 is refused with 400 `out_of_range`, a value that is not an integer with 400 `invalid_type`, as `pageSize` is. An empty list is 200 with `items: []`.

## 7. Requirements carried to later milestones

Agreed and unchanged. Their upload endpoints and storage are not part of milestone 0.

- Users and administrators can have a profile picture. Contract version 0.7.0, `donor-accounts.md` section 6: one per account, re-encoded, with a description in one language and a consent to show it that is separate from being named.
- A case has one cover picture and up to eight additional public gallery pictures.
- Every public picture has a description for screen readers, in English, French or both.
- A picture of a beneficiary is published only after consent is recorded: date, scope, the administrator who attests it, and whether a guardian consented. The record is an attestation by the administrator, not proof. **[0.9.0]** The scopes are story, name, pictures and pictures in emails, plus the guardian statement (`case-administration.md` 7.2). A case picture is in an email only with the pictures-in-emails scope at the moment of sending (owner decision of 2026-12-01).
- A member of the team shown on the About page can have one photo, with a description for screen readers in both languages. It is published only with a recorded attestation that the person agreed (who attests, when, and whether it covers the photo), and stops being served the moment the member is unpublished or deleted, or the photo is replaced by another, which needs an attestation of its own. Contract version 0.5.0, `team-members.md`.
- Private supporting evidence is a separate kind of file that is never public.
- How long payment screenshots are kept is an open owner decision. No period is assumed.

## 8. Fixtures

The full fixture file contains drafts, hidden donors and private markers on purpose, so leak tests have something to look for. The frontend must not bundle it. It bundles the public projection described in `fixtures/README.md`.
