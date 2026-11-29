# Team members contract review

The contract for the team of the About page: a public list of the people behind the initiative, read from the database, and the operations by which the super administrator manages it in the browser. Contract and decisions only; no runtime code.

- Baseline: `main` at `dba1b58` (milestone 2B and its corrections merged).
- Branch: `feature/team-contract`.
- Contract version: 0.5.0 (minor bump; additive, nothing accepted in milestones 0 to 2 changed).
- Status: **accepted.** On 2026-11-28 the owner approved the eight decisions below: decisions 1 to 6 and 8 as the recommended option (A), and decision 7 with a choice of their own, which none of the four options offered was. The contract documents are updated to match.

Deliverables in this pull request:

| File | What |
|---|---|
| `openapi.yaml` | 0.5.0: 11 new operations (1 public read, 10 for the super administrator), their schemas, parameters and responses; 7 new error codes; the `team.manage` permission |
| `team-members.md` | The rules, in the style of `donation-lifecycle.md`, with the threat table (section 13) |
| `tests/team-acceptance.md` | The acceptance scenarios the implementation must pass |
| `tests/negative-*.json` | 20 wrong responses, 17 wrong requests and 19 damaged contracts that the checks must reject |
| `tools/check-openapi.mjs`, `tools/generate-public-types.mjs` | The two new tags; two new rules (an operation under `/admin` declares its permission and accepts the `authenticated` state only; the photo upload takes its attestation as an optional header with the one value `true`); a separate `TeamOperations` interface |
| `src/api/generated/*.ts` | Regenerated (additive) |
| `identity-and-security.md`, `media-and-privacy.md` | Three additions, listed in 1.4 |
| `TEAM-review.md` | This file |

"TM" is `team-members.md`. "I&S" is `identity-and-security.md`. "M&P" is `media-and-privacy.md`. "DL" is `donation-lifecycle.md`.

## 1. What the contract adds

### 1.1 Operations

| Method | Path | Who | Purpose |
|---|---|---|---|
| GET | `/team` | Anyone | The published members, in display order |
| GET | `/admin/team/members` | Super admin | Every member, published or not |
| POST | `/admin/team/members` | Super admin | Create a member (unpublished, last) |
| POST | `/admin/team/members/{memberId}` | Super admin | Replace the name and the texts |
| POST | `/admin/team/order` | Super admin | Set the order of all members |
| POST | `/admin/team/members/{memberId}/publish` | Super admin | Publish, with the attestation |
| POST | `/admin/team/members/{memberId}/unpublish` | Super admin | Take off the About page |
| POST | `/admin/team/members/{memberId}/delete` | Super admin | Delete the member and its photo |
| GET | `/admin/team/members/{memberId}/photo` | Super admin | The stored photo, for the managing screen |
| POST | `/admin/team/members/{memberId}/photo` | Super admin | Upload or replace the photo |
| POST | `/admin/team/members/{memberId}/photo/delete` | Super admin | Remove the photo |

Ten of the eleven are the operations the scope names. The eleventh, the staff read of a photo, follows from requirement 3: a photo that is not public has no public address, so the managing screen needs an authenticated way to show it.

### 1.2 How it stays inside the accepted design

- **Public means public fields only** (M&P section 5): the public member has four properties, in a closed schema; no identifier, no attestation, no account data. `npm run validate` rejects 13 damaged versions of that answer.
- **A member is not an account** (TM 1.1): no field of one exists on the other and nothing links them. The public property is `title`, because `role` means an account's role here and the privacy check refuses that name in a public schema. TM section 12 lists what a later link would need.
- **The photo follows M&P**: a public kind, with a random token made per publication and retired at once on unpublish, delete or removal; re-encoded like payment evidence with the same decoder limits, never stored as sent, metadata dropped.
- **Consent first** (M&P section 7): no publication without a recorded attestation, with a separate statement for the photo, and no new photo for a published member without an attestation in the same request (decision 7).
- **The order of checks is I&S 4.3 unchanged**, applied as DL 11.2 applies it to the donation review routes (TM 7.2). Session and CSRF rules are untouched.
- **Every change is a `POST`**, like the rest of the contract.
- **`team.manage` becomes operational** the way I&S 1.2 says a permission does: added to the schema with its endpoints, returned in `GET /me` once implemented.

### 1.3 Tooling

`check-openapi.mjs`: the tag `Team` joins the public family and `Team administration` the non-public one. Two rules are new. The first applies to the donation review operations too, which already satisfy it: an operation under `/admin` must declare `x-permission` and accept the `authenticated` state only, and `x-permission` appears nowhere else. `generate-public-types.mjs`: the ten staff operations are emitted as a separate `TeamOperations` interface with `teamPaths`, so `IdentityOperations` and `DonationOperations` are unchanged; `listTeamMembers` joins `PublicReadOperations`.

The photo upload must take `X-Photo-Consent-Attested` as an optional header whose only value is `true`, and must document 409; a multipart body on an upload is refused by the rule that already existed.

`npm run validate` passes on Node 24: Redocly lint clean; 8 public and 37 non-public operations; 104 examples; 837 references; 80 closed object schemas; 113 wrong requests and responses and 60 damaged contracts rejected; the fixture, full dataset, golden and frontend-parity checks unchanged (the fixtures hold no member: the dataset is about cases); generated types match.

### 1.4 What is added to accepted documents

Nothing accepted is reworded. Three additions:

| Document | Addition |
|---|---|
| I&S 1.2 | One row in the permission matrix, `team.manage`, and a dated note at the top saying so and that `GET /team` is a public read of the kind 9.4 describes |
| M&P section 2 | "Team member photo" joins the public kinds, with its condition |
| M&P section 7 | One requirement recorded |

Two consequences for the other side, neither a change of accepted behaviour:

- **Frontend.** `ErrorCode` and `Permission` in the generated types gain values, and `PublicReadOperations` gains `listTeamMembers`. The frontend type-checks against the regenerated files here except for one error that is not from this change (a package missing from this machine's `node_modules`); CI will say for certain. The fixed list of members on branch `feature/about-contact` is what this replaces.
- **Backend.** Tests that enumerate the declared routes or a super administrator's permissions will gain the eleven operations and `team.manage` when they are implemented. Until then the backend ignores the new part of the contract, as it did between milestones 2A and 2B.

## 2. Decisions

**Accepted 2026-11-28.** The owner approved decisions 1 to 6 and 8 as the recommended option (A), and decided decision 7 differently from every option offered: the photo of a published member is replaced in one request that carries the attestation for the new photo. Each heading below is marked; the question, options and recommendation are kept for the record. The summary is in `../docs/decisions.md`.

Each names the question, the options, and the recommendation (the first option).

### Decision 1 — Who manages the team

*Accepted 2026-11-28: option A.*

- **A recommended. A new permission, `team.manage`, for the super administrator only.** It matches the decision of 2026-11-28 and the rule of milestone 2 that only the super administrator works in the back office. Publishing a person rests on an attestation of consent, which is a responsibility to give to one accountable person.
- B. `team.manage` for administrators too. More hands, but an administrator could then put a person and a photo on the public site, and attest consent, without the owner seeing it first.
- C. No new permission: reuse one that exists. There is none that fits; `donations.confirm` is about money.

### Decision 2 — Limits

*Accepted 2026-11-28: option A.*

- **A recommended.**

  | What | Limit |
  |---|---|
  | Members, published or not | 24 |
  | Name | 2 to 80 characters |
  | Title, each language | 2 to 60 characters |
  | Short text, each language | 2 to 400 characters, one paragraph |
  | Description of the photo, each language | 2 to 160 characters |
  | Photo as sent | JPEG or PNG, at most 5 MiB and 40 million pixels (the limits of payment evidence), at least 200 pixels on the shorter side |
  | Photo as stored | Scaled down to fit 800 by 800 pixels, proportions kept, never enlarged, never cropped |

  The About page shows a portrait at about 160 pixels; 800 leaves room for sharp screens and a larger layout. Not cropping keeps an editorial choice out of the server: the page frames the picture, and a square one fills the frame best.
- B. The same, with the server cropping every photo to a centred square. Uniform pictures whatever is uploaded, but a centred crop can cut a face.
- C. Other numbers. Any of them can change without changing the design; the schemas and four test rows carry them.

### Decision 3 — Are both languages required

*Accepted 2026-11-28: option A.*

- **A recommended. Yes, and from the start, not only at publication.** The title is required in English and French whenever a member is saved. The short text and the photo's description are optional, but each is given in both languages or not at all. A member can therefore never be half-translated, published or not, and the public answer never needs a fallback or a field saying which language it really holds. It is the rule case titles already follow.
- B. One language is enough; the page falls back to the other. Faster to enter, but a French visitor reads English titles, and the public schema needs nullable texts.
- C. Both languages are required only to publish. A draft may be incomplete; publication is refused until it is not. Kinder while typing, at the price of a second kind of refusal and a state to explain.

### Decision 4 — Delete

*Accepted 2026-11-28: option A.*

- **A recommended. A hard delete.** The row, its texts and the stored photo are removed for good. The audit log keeps that a member with that identifier existed, who deleted it and when, and the name it was published under if it ever was. A person who asks to be removed is removed, which is also what the site says elsewhere about privacy requests. A member who only steps back for a while is unpublished instead, which keeps everything.
- B. No delete: a member can only be unpublished. Nothing is ever lost, but the personal data of someone who left stays in the database with no purpose, and the 24 places fill up.
- C. A soft delete that hides the member and erases it after a period. The most machinery for the least need.

### Decision 5 — The public answer when there is no member

*Accepted 2026-11-28: option A.*

- **A recommended. 200 with an empty list.** The page shows no team section. It is what `GET /giving/methods` does when giving is not open, and "nobody is published" is an ordinary state, not an error. The page must not fall back to names written in the code.
- B. 404. The client must then tell "no members" from "no such route", and a cache treats the two alike.

### Decision 6 — Rate limits

*Accepted 2026-11-28: option A.*

- **A recommended. The two staff counters that exist, plus one for uploads.** Reads 300 a minute and writes 60 a minute per account, shared with the donation review operations (one budget for all staff work); photo uploads 20 an hour per account; at most two pictures decoded at once on the whole site, shared with payment evidence. `GET /team` has no limit of its own, like the other public reads today.
- B. Separate counters for the team operations. A busy day of reviewing gifts could then not slow editing the team, at the price of two more counters for one person's work.
- C. No upload counter. The decoder brake alone bounds the cost; a counter adds a clear answer (429) before any work.

### Decision 7 — Changing a member that is published

*Decided 2026-11-28: the owner's own choice, written below as E. Not option A.*

- **E, the owner's decision. The photo of a published member is replaced in one request that carries its attestation.** Texts may be corrected while published, and a photo may be removed at any time, as in A. A new photo for a published member is sent with the attestation for that photo in the same request; without it the upload is refused and nothing changes. With it, in one transaction: the new photo is stored, the old one is retired (its public address answers 404 at once and is never reused), the new attestation replaces the old one on the member, and the change is audited. There is no hidden or pending photo. An upload to a member that is not published needs no attestation.

  How it is written (TM 5.4): the body of an upload is the picture, so the attestation travels in a request header of that upload, `X-Photo-Consent-Attested: true`. Its one value states that the person is an adult (decision 8), agreed to appear with the name, title and text shown, and agreed to show the photo in this request. The server records who and when from the session and its own clock; neither can be sent. A header rather than a multipart form, because every upload of this contract is the file as the body and the checks refuse another body type; the upload limits and the order of checks are unchanged. Two refusals complete it: 409 `team_attestation_required` when the member is published and the header is absent, and 409 `team_state_conflict` when the header is sent for a member that is not published, so that an attestation is never recorded or dropped in silence.

  No accepted rule had to give way: the one-request form uses the existing order of checks (the header's value at step 7, whether it is needed at step 8 with the member's state), the existing retirement of picture addresses (M&P section 4) and the existing rule that consent is recorded before a picture is public.
- A, recommended and not chosen. Texts may be corrected while published; the photo may not be replaced: unpublish, change the photo, publish again with a new attestation.
- B. A new photo may be uploaded while published, and stays hidden until an attestation is given for it. A third state of the photo to build, show and test.
- C. Everything may be changed while published, the attestation covering whatever is shown.
- D. Nothing may be changed while published.

### Decision 8 — Minors

*Accepted 2026-11-28: option A.*

Not in the list I was given either.

- **A recommended. Members are adults.** The attestation says so, and there is no guardian's consent to record. The team is the organisers.
- B. Allow a minor with a guardian's consent recorded, as M&P section 7 plans for a beneficiary's picture. One more statement on the publication screen; no present need.

## 3. Points to know

Not decisions, but choices the owner or the reviewers may want to see.

1. **The attestation is a statement, not proof.** The system records who made it and when, refuses a publication without it, and cannot check it. This is the same honesty M&P asks about beneficiaries' pictures.
2. **"At once" has the limit M&P section 4 already states.** Unpublishing stops the server from serving the member and the photo from the next request. A browser or a proxy can show its copy of a picture for up to five minutes, and nothing removes a saved copy. The managing screen says so before a first publication.
3. **One name is written to the audit log, and only when it is public.** Requirement 6 allows what is already public; the name at publication, and at a new photo attested for a published member, is what ties an attestation to a person after a deletion. Titles, short texts and descriptions are never written there.
4. **Reads are not audited**, unlike payment evidence (TM section 9 says why).
5. **No `Idempotency-Key`.** Nothing here moves money. A create sent twice makes a second unpublished member, which is deleted.
6. **No fixture.** The shared dataset stays about cases. The development profile may seed a fictional team on a disposable database; a real database starts empty and the real members are entered in the browser. No real person's name is in this contract or its examples.
7. **The text of the About page stays in the frontend.** Only the list of people moves to the database.
8. **Member and account are not linked.** TM section 12 lists the seven things a later link would need.

## 4. Review status

| Check | Result |
|---|---|
| Redocly lint | Pass |
| References, examples, closed schemas, audiences | Pass: 837 references, 104 examples, 80 closed object schemas |
| Operations | 8 public, 37 non-public |
| Wrong responses and requests rejected | 113 (37 new) |
| Damaged contracts rejected | 60 (19 new) |
| Fixtures, full dataset, golden results | Pass, unchanged |
| Frontend mock parity (public read model of milestone 0) | Pass, unchanged: 1838 responses |
| Generated types match the contract | Pass |
| Accepted behaviour changed | None |
