# Super administration: payment methods and staff

Rules behind contract 0.12.0 (milestone 7): the payment-method screens, administrators managed in the browser, and the re-check that protects both. Tags: **[Approved]** is an owner decision (M6A question 3 of 2026-12-03 and the M7A answers of 2026-12-04, `docs/decisions.md`); **[M7 design]** is a design choice of `M7A-review.md` (D1 to D15), for the owner to accept. Untagged rules carry over from the contracts they cite.

Abbreviations: DL `donation-lifecycle.md`, I&S `identity-and-security.md`, EM `email.md`, CU `currencies.md`, MO `money-out.md`.

## 1. What this adds

| Area | Until now | From 0.12.0 |
|---|---|---|
| Payment methods | Operator commands on the server only (DL 2.5) | Also the screens of section 3, for the super administrator (`payment_methods.manage`) |
| Administrators | Operator commands only (I&S 8.1) | Also the screens of section 4, for the super administrator (`staff.manage`) |
| Super administrators | Operator commands only | **Unchanged.** **[Approved, M7A question 4]** Creating, promoting, demoting, disabling, resetting and recovering a super administrator stay operator commands. |

**[Approved, M7A decision 0]** Categories, reading the audit log and the contact form are milestone 8.

The operator commands stay, unchanged, as the fallback (DL 2.5, I&S 8.1). Every rule they follow is followed by the screens: a method identifier is never changed or reused, a method once shown is never deleted, recipient details are versioned and never edited (DL 2.1), activation in production needs the eligibility attestation (DL 2.5), and the super administrator invariant holds (I&S 8.6).

Both permissions are the super administrator's alone (I&S 1.2). From 0.12.0 they are returned in `Account.permissions`.

## 2. The re-check

**[Approved, M6A question 3; M7A questions 1 and 2]** Whoever can change a recipient detail can redirect every future gift, and whoever can add an administrator can hand over the site. A signed-in session alone is therefore not enough for any change of this document.

### 2.1 What is sent

Every change of sections 3 and 4 carries, in its body, `reauth`: the account's current password and a code from its authenticator application, as `POST /auth/mfa/recovery-codes` does (I&S 5.4). A recovery code is not accepted here: recovery codes work only at sign-in. Reading a list or a history needs no re-check.

### 2.2 Once per change

**[Approved, M7A question 1]** There is no window: each change needs its own re-check. An authenticator code works once (I&S 5.2), so **[M7 design, D2]** the next change needs the next code, up to 30 seconds later. The screen says so ("Wait for a new code in your app") instead of showing a bare error.

### 2.3 Where it comes in the order of checks

**[M7 design, D1]** The re-check is the **last** check before the change, inside the same transaction, after every other check of step 8 (section 6). So:

- A request refused for any other reason (400, 404, 409, 429) checks no password, uses no code and counts as no failed attempt. The person corrects the request and sends it again with the same code if it is still current.
- A wrong password answers 401 `invalid_credentials`; a wrong, used or expired code answers 401 `mfa_code_invalid`. Both describe the secret, not the session (I&S 4.7): the session stays signed in, nothing is changed, and the frontend asks again. The password is checked first; a request with a wrong password does not check its code.
- The counters are those of `POST /auth/mfa/recovery-codes` (I&S 7.1, 7.2): the account's password counter, the account's second-factor counter, and the per-address counter of protected password operations. A counter is advanced before its secret is checked (I&S 7.3); a spent counter answers 429 and checks nothing.

### 2.4 Never kept

The password and the code are never written to a log, the audit, an email or a response, and never put in a URL. The frontend keeps them in the form only until the answer arrives, and clears them on every answer.

### 2.5 After a lost answer

**[M7 design, D13]** These operations take no `Idempotency-Key`: a resent change cannot reuse its code anyway. After a lost answer the screen reloads the list and shows what is now true, as the rate screen does (CU 3.2). Every operation is written so that sending it again after it succeeded is refused, never applied twice (section 6).

## 3. Payment methods

### 3.1 Reading

`GET /admin/payment-methods` answers every method, active or not, in display order (`position`, then identifier). `GET /admin/payment-methods/{methodId}` answers one, with its history. Both need `payment_methods.manage`; neither is cached.

| Field | Content |
|---|---|
| `id`, `labels`, `position` | As DL 2.1 |
| `currency` | `XOF`, `USD` or `EUR`, always present (the public read leaves it out for FCFA, CU 4.1) |
| `currencyChangeable` | True while no gift names the method (CU 4.1) |
| `active` | Whether donors are offered it |
| `attestation` | The eligibility attestation of the last activation (`checkedBy`, `checkedOn`, `notes`), or null |
| `current` | The current details version, or null before the first: `detailsId`, `revision` (1, 2, …), `publishedAt`, `publishedBy`, `instructions`, `recipient` |
| `history` | On the single read only: every details version, newest first, each as `current` plus `supersededAt` (null for the current one) |
| `createdAt` | When the method was created |

`publishedBy` is the display name of the account that published the version, or null when the operator command did.

### 3.2 Creating

`POST /admin/payment-methods` with `id`, `labels` and `currency`. The method is created inactive, without details, **[M7 design, D3]** last in the display order.

- `id` follows `PaymentMethodId` (2 to 32 lower-case letters, digits or underscores, starting with a letter). An identifier that was ever used, even by a method that is no longer active, is 409 `payment_method_exists`.
- Each name: 1 to 40 characters, no white space at either end, no control character.

### 3.3 Names and order

- `POST /admin/payment-methods/{methodId}` with `labels` changes the names. Not versioned; audited with the previous and the new names. The review screen of a gift shows the method's current names, as before.
- `POST /admin/payment-method-order` with `methodIds`, every method exactly once, active or not, in the order wanted. Positions become 1, 2, 3… An identifier given twice is 400. **[M7 design, D3]** A list that is not exactly the current methods (one was created meanwhile) is 409 `payment_method_state_conflict` and changes nothing: read the list again. The order route is not under `/admin/payment-methods/` because `order` is a valid method identifier.

### 3.4 Currency

`POST /admin/payment-methods/{methodId}/currency` with `currency`. As the operator command (CU 4.1): only while no gift names the method, otherwise 409 `payment_method_currency_fixed`. The method's current currency is 409 `payment_method_state_conflict`.

### 3.5 Publishing recipient details

`POST /admin/payment-methods/{methodId}/details` with `instructions`, `recipient` and `replaces`.

- **Content:** as DL 2.1 and the operator's definition file. Instructions in English and French, 1 to 2,000 characters each; one to six recipient fields, each with labels in English and French (1 to 60 characters each), a value (1 to 200 characters) and a format (`text` or `link`). A `link` value is an `https` address without a user name or password. No text has white space at either end or a control character.
- **`replaces`** is the `detailsId` of the current version, or null when the method has none. **[M7 design, D4]** If it is not the current version (another super administrator published meanwhile), the answer is 409 `payment_details_stale` and nothing is published: the screen shows the version now current and lets the person start again from it. Two publications can therefore never silently replace each other.
- **Takes effect at once** **[Approved]**: the new version is current from this instant, and the previous one is superseded at the same instant, in one transaction (DL 2.1). Reports naming the superseded version keep the 24 hours of DL 2.4.
- Details may be published for an inactive method; that is how a new method gets its first version.
- **[M7 design, D5]** **The screen asks three times before sending**, as the operator command does: the new details beside the current ones, field by field; the new details as donors will see them; then the method identifier typed again, then the re-check. Typing the identifier is the screen's step; the server checks `replaces` and the re-check.

### 3.6 Activating and deactivating

- `POST /admin/payment-methods/{methodId}/activate` with `attestation`. A method without details is 409 `payment_details_missing`; an active one is 409 `payment_method_state_conflict`.
- **[M7 design, D6]** `attestation` (`checkedBy` 1 to 120 characters, `checkedOn` a date not after today in the organization's time zone, `notes` 1 to 1,000 characters) is required outside the `dev` and `test` profiles at every activation, reactivation included, as the operator command asks it every time (DL 2.5). In `dev` and `test` it may be left out. It is stored with the method and replaces the previous one.
- `POST /admin/payment-methods/{methodId}/deactivate`. An inactive method is 409 `payment_method_state_conflict`. Gifts already reported keep their reference (DL 2.5), and DL 2.4 applies to reports in progress.

### 3.7 Answers

Every change answers the method as the single read gives it (3.1), history included: 201 for a creation and a publication, 200 otherwise. The order answers the whole list.

## 4. Administrators

### 4.1 Whom the screens act on

- **Administrators only.** The list shows super administrators too, read-only. **[M7 design, D8]** Every change that names a super administrator is 409 `staff_operator_only`: it is the operator's (1).
- A donor account is never named, listed or revealed by these operations: an identifier that is not a staff account is 404 `staff_not_found`, the same answer as an unknown one.
- A super administrator never acts on their own account here, since it is a super administrator's.

### 4.2 Reading

`GET /admin/staff` answers every staff account, super administrators first, then by display name:

| Field | Content |
|---|---|
| `id`, `email`, `displayName`, `role`, `canDisburse`, `createdAt` | As I&S 2.1 |
| `state` | `active` (enabled, password set, second factor enrolled), `not_activated` (enabled, waiting for its password or its second factor), or `disabled` |
| `mfaEnrolled` | Whether a second factor is active |
| `pendingLink` | The purpose (`activation`, `password_reset`, `staff_recovery`) and expiry of an unused link, or null. Never the link itself. |

No password, hash, secret, counter, session or client address is ever in it.

### 4.3 The link shown once

**[Approved, M7A questions 3 and 5]** Adding an administrator, a password reset and a recovery each give the person a one-time credential (I&S 8.2) as a link, `{public-origin}/auth/set-password#{credential}`, the page that already takes reset links (EM 3, 5.2). The link is **shown once, to the super administrator, on the screen, and never emailed**. The super administrator passes it on in person or through a way of reaching the person they already had (I&S 8.4).

- Lifetimes as I&S 8.2: 60 minutes for activation and recovery, 30 for a reset. It works once. Issuing a new one cancels the earlier ones of the account.
- The answer that carries it is never cached and is the only one that does: `pendingLink` in the list never holds it. The frontend shows it with a copy button, keeps it only on that screen and forgets it when the person leaves it; it is never stored in the browser.
- The person then chooses a password with it (I&S 8.2). After an activation or a recovery they enroll their authenticator within 60 minutes, as today (I&S 5.3).

### 4.4 Adding an administrator

`POST /admin/staff` with `email`, `displayName` (1 to 80 characters), `canDisburse` and `locale` (`en` or `fr`, the language of their emails until they first sign in, EM 2.5).

- Creates an administrator, enabled, not activated, and answers its activation link (4.3); the screen then reads the list again for the account. The role is always `admin`.
- **[M7 design, D9]** An address that already has an account, donor or staff, is 409 `account_exists`. A donor who becomes an administrator does so with another address, or through the operator.
- The screen says, before sending: the link will be shown once; give it in person or through a way of reaching them you already have.

### 4.5 A new activation link

`POST /admin/staff/{accountId}/activation`: for an enabled administrator who has never set a password. Answers a new activation link and cancels the earlier ones. Any other state is 409 `staff_state_conflict` (a recovery is 4.7).

### 4.6 A lost password

`POST /admin/staff/{accountId}/password-reset` with `identityCheck`: for an enabled, activated administrator. As `issue-password-reset` (I&S 8.5): answers a reset link; the second factor is untouched. Any other state is 409 `staff_state_conflict`.

### 4.7 A lost authenticator

`POST /admin/staff/{accountId}/recovery` with `identityCheck`: for an enabled administrator. As `recover-staff-access` (I&S 8.5), in one transaction: removes the second factor and every recovery code, invalidates the password, ends every session, cancels every outstanding link, and answers a recovery link. A disabled administrator is 409 `staff_state_conflict`.

**`identityCheck`** (4.6, 4.7), 1 to 200 characters: how the super administrator confirmed who is asking, through a way of reaching them they already had (I&S 8.4). The screen shows the rule before the field: details the requester supplies prove nothing; if you cannot confirm, stop. It is written to the audit log and to the super administrators' email.

### 4.8 Disbursing, disabling, enabling

- `POST /admin/staff/{accountId}/can-disburse` with `canDisburse`. As `set-can-disburse`: ends the person's sessions. The current value is 409 `staff_state_conflict`.
- `POST /admin/staff/{accountId}/disable`: ends the person's sessions and stops every link of the account (EM 3). Already disabled is 409 `staff_state_conflict`.
- `POST /admin/staff/{accountId}/enable`. Already enabled is 409 `staff_state_conflict`.

Each takes the guard of I&S 8.6, as the operator commands do. Since only administrators are changed, none of them can leave the site without a usable super administrator.

### 4.9 Answers

Disbursing, disabling and enabling answer the account as the list shows it (4.2). **[M7 design, D15]** The four that issue a link (adding, a new activation link, a reset, a recovery) answer the link alone, 201 for an addition and 200 otherwise: by the contract's audience rule a one-time secret is never returned beside account data, so the screen reads the list again.

## 5. Emails

### 5.1 To every super administrator

**[Approved, M6A question 3; M7A question 3]** Every change of sections 3 and 4 is emailed to every usable super administrator (I&S 8.6), the one who made it included, in the language of each (EM 2.5). They are notices: no opt-out, sent through the outbox like the security notices (EM 2.2, 8), whether or not the address is proved.

- **[M7 design, D7]** **New recipient details are shown in full**, beside the previous ones, so a changed handle is noticed by whoever reads first. Recipient details are public by nature (DL 2.2).
- Each names who made the change (display name, or "the operator command") and when, in the organization's time zone, and ends with what to do if it was not expected: for a method, deactivate it at once and check its details; for an administrator, disable the account.
- **[M7 design, D10]** The changes made with the operator commands are emailed the same way. The emails describe a change, whoever made it.
- An identity check written for a reset or a recovery (4.6, 4.7) is quoted in the email.
- **[M7 design, D12]** When an administrator completes activation (enrolls their second factor for the first time, or again after a recovery), the super administrators are told.

### 5.2 To the administrator concerned

**[M7 design, D11]** A security notice (EM 8) goes to the administrator's own address when their disbursement permission changes, when their account is enabled again, and when a reset or recovery link is issued for them ("if you did not ask for this, tell the organisers at once"). None is sent when the account is disabled: a disabled account's emails are abandoned (EM 3).

### 5.3 Wording

Section 9 gives the English and French texts. They go to the final wording review like every other text.

## 6. Order of checks and permissions

The steps of I&S 4.3 apply unchanged. **[M7 design, D1]** This section places the new checks. "Re-check" is section 2.3: counters (429), then password (401 `invalid_credentials`), then code (401 `mfa_code_invalid`), always last.

| Operation | Permission | Step 7 (400) | Step 8, in this order |
|---|---|---|---|
| `GET /admin/payment-methods` | `payment_methods.manage` | | The account's read counter (429) |
| `GET /admin/payment-methods/{methodId}` | `payment_methods.manage` | The path's form | Read counter; the method (404 `payment_method_not_found`) |
| `POST /admin/payment-methods` | `payment_methods.manage` | `id`, `labels`, `currency`, `reauth` | The account's write counter (429); `payment_method_exists`; re-check |
| `POST /admin/payment-methods/{methodId}` | `payment_methods.manage` | The path; `labels`, `reauth` | Write counter; the method (404); re-check |
| `POST /admin/payment-method-order` | `payment_methods.manage` | `methodIds` (no repeat), `reauth` | Write counter; the list is the current methods (409); re-check |
| `POST /admin/payment-methods/{methodId}/currency` | `payment_methods.manage` | The path; `currency`, `reauth` | Write counter; the method (404); its current currency (409 `payment_method_state_conflict`); a gift names it (409 `payment_method_currency_fixed`); re-check |
| `POST /admin/payment-methods/{methodId}/details` | `payment_methods.manage` | The path; `replaces`, `instructions`, `recipient` (3.5), `reauth` | Write counter; the method (404); `replaces` is current (409 `payment_details_stale`); re-check |
| `POST /admin/payment-methods/{methodId}/activate` | `payment_methods.manage` | The path; `attestation` (required outside `dev` and `test`, its form, a date not after today), `reauth` | Write counter; the method (404); already active (409 `payment_method_state_conflict`); no details (409 `payment_details_missing`); re-check |
| `POST /admin/payment-methods/{methodId}/deactivate` | `payment_methods.manage` | The path; `reauth` | Write counter; the method (404); not active (409 `payment_method_state_conflict`); re-check |
| `GET /admin/staff` | `staff.manage` | | Read counter |
| `POST /admin/staff` | `staff.manage` | `email`, `displayName`, `canDisburse`, `locale`, `reauth` | Write counter; `account_exists`; re-check |
| `POST /admin/staff/{accountId}/…` (activation, password-reset, recovery, can-disburse, disable, enable) | `staff.manage` | The path's form; the body (`identityCheck` for a reset and a recovery), `reauth` | Write counter; the account (404 `staff_not_found` unless staff); a super administrator (409 `staff_operator_only`); its state (409 `staff_state_conflict`); re-check |

The permission is checked at step 6, before the path's identifier is looked at (I&S 1.4). The account's counters are the staff reads and staff writes of DL 12.2, shared with every staff screen.

## 7. Audit

The events of the operator commands are kept, with the account as actor instead of the operator (DL 2.5, I&S 10.1, CU 11):

| Event | Recorded |
|---|---|
| `payment_method.created` | Method, position, currency, actor |
| **[0.12.0]** `payment_method.renamed` | Method, previous and new names, actor |
| **[0.12.0]** `payment_method.order_set` | Previous and new order, actor |
| `payment_method.currency_set` | Method, previous and new currency, actor |
| `payment_method.details_published` | Method, new `detailsId`, revision, the `detailsId` it replaced, actor |
| `payment_method.activated` | Method, whether attested, the attestation, actor |
| `payment_method.deactivated` | Method, actor |
| `account.created` | Account, role, actor |
| `credential.issued` | Account, purpose, identity check (reset, recovery), actor |
| `account.staff_recovery` | Account, identity check, actor |
| `account.can_disburse_changed`, `account.enabled`, `account.disabled` | Account, previous and new value, actor |
| **[0.12.0]** `reauth.refused` | Account, the operation, which secret failed (`password` or `code`), or `throttled` |

No audit record, email or log line holds a password, code, credential or link (2.4, 4.3).

**[M7 design, D14]** A refused re-check is audited, not emailed: one wrong code is a slip; repeated ones show in the audit log, which milestone 8 makes readable.

## 8. Screens

- **Dashboard:** "Payment methods" and "Staff" cards, shown only with the permission.
- **`/admin/payment-methods`:** the list (name, identifier, currency, active, current version and when and by whom it was published); per method, its details, its history, and the actions of section 3. Creating, renaming, reordering, the currency, publishing, activating and deactivating each end with the re-check form.
- **`/admin/staff`:** the list of 4.2; "Add an administrator"; per administrator, the actions of section 4, each ending with the re-check form. Super administrators are shown without actions, with a line saying they are managed by the operator.
- **The re-check form:** password and authenticator code, explained in one sentence ("To protect donors' money, every change asks for your password and a new code"). On `mfa_code_invalid` it says to wait for a new code; it never says which secret was wrong beyond the code the server gave.
- **The link panel** (4.3): the link, a copy button, its expiry, and the rule for passing it on.

Both languages, both themes, phone and desktop widths, keyboard use and screen-reader labels, as every staff screen.

## 9. Wording of the emails

To every super administrator. `{who}` is a display name or "the operator command" / « la commande d'administration du serveur ». The site's name, the time and a link to the screen end each email, as EM 2.5 says.

| Event | English | French |
|---|---|---|
| Method created | Subject: Payment method {name} created. Body: {who} created the payment method {name} ({id}), in {currency}. It is not offered to donors until it has recipient details and is activated. | Objet : Moyen de paiement {name} créé. {who} a créé le moyen de paiement {name} ({id}), en {currency}. Il n'est proposé aux donateurs qu'une fois ses coordonnées publiées et activé. |
| Names changed | Subject: Payment method {id} renamed. Body: {who} renamed it from "{old}" to "{new}". | Objet : Moyen de paiement {id} renommé. {who} l'a renommé de « {old} » en « {new} ». |
| Order changed | Subject: Payment methods reordered. Body: {who} changed the order donors see: {list}. | Objet : Ordre des moyens de paiement modifié. {who} a changé l'ordre affiché aux donateurs : {list}. |
| Currency set | Subject: Currency of {name} changed. Body: {who} changed the currency of {name} from {old} to {new}. | Objet : Devise de {name} modifiée. {who} a changé la devise de {name} : {old} devient {new}. |
| Details published | Subject: New recipient details for {name}. Body: {who} published new recipient details for {name}. Donors see them from now on. New: {fields}. Before: {fields, or "none"}. If you did not expect this, deactivate {name} at once and check its details. | Objet : Nouvelles coordonnées pour {name}. {who} a publié de nouvelles coordonnées pour {name}. Les donateurs les voient dès maintenant. Nouvelles : {fields}. Avant : {fields, ou « aucune »}. Si vous ne vous y attendiez pas, désactivez {name} tout de suite et vérifiez ses coordonnées. |
| Activated | Subject: {name} offered to donors. Body: {who} activated {name}. Eligibility checked by {checkedBy} on {checkedOn}: {notes}. | Objet : {name} proposé aux donateurs. {who} a activé {name}. Conditions vérifiées par {checkedBy} le {checkedOn} : {notes}. |
| Deactivated | Subject: {name} no longer offered. Body: {who} deactivated {name}. Gifts already reported keep it. | Objet : {name} n'est plus proposé. {who} a désactivé {name}. Les dons déjà déclarés le gardent. |
| Administrator added | Subject: Administrator added: {person}. Body: {who} added {person} ({email}) as an administrator{, allowed to record help handed over}. An activation link was shown to {who}, valid 60 minutes. | Objet : Administrateur ajouté : {person}. {who} a ajouté {person} ({email}) comme administrateur{, autorisé à enregistrer l'aide remise}. Un lien d'activation a été montré à {who}, valable 60 minutes. |
| Administrator activated | Subject: {person} can now sign in. Body: {person} set a password and an authenticator. | Objet : {person} peut maintenant se connecter. {person} a choisi un mot de passe et configuré son application d'authentification. |
| Link issued | Subject: {Password reset / Access recovery} for {person}. Body: {who} issued a {password reset / access recovery} link for {person}. Identity confirmed by: "{identityCheck}". {Recovery: Their authenticator and password were removed.} | Objet : {Réinitialisation du mot de passe / Récupération de l'accès} pour {person}. {who} a émis un lien de {réinitialisation du mot de passe / récupération de l'accès} pour {person}. Identité confirmée par : « {identityCheck} ». {Récupération : son application d'authentification et son mot de passe ont été retirés.} |
| Disbursing changed | Subject: {person} {can now / can no longer} record help handed over. Body: {who} changed it. | Objet : {person} {peut maintenant / ne peut plus} enregistrer l'aide remise. Changement fait par {who}. |
| Disabled, enabled | Subject: {person}'s account {disabled / enabled}. Body: {who} {disabled / enabled} the account of {person}. | Objet : Compte de {person} {désactivé / réactivé}. {who} a {désactivé / réactivé} le compte de {person}. |

To the administrator concerned (5.2): "{who} {gave you / removed} the permission to record help handed over." / « {who} vous a {donné / retiré} l'autorisation d'enregistrer l'aide remise. »; "Your account was enabled again by {who}." / « Votre compte a été réactivé par {who}. »; "{who} issued a {password reset / access recovery} link for your account. If you did not ask for it, tell the organisers at once." / « {who} a émis un lien de {réinitialisation du mot de passe / récupération de l'accès} pour votre compte. Si vous ne l'avez pas demandé, prévenez les organisateurs tout de suite. »

## 10. Development data

Unchanged. The development data already has active methods in each currency (CU 12) and staff accounts; a joint run adds an administrator through the screen of 4.4 and changes methods through section 3.

## 11. Not in this milestone

- Categories, reading the audit log, the contact form (milestone 8).
- Super administrators in the browser (operator commands, section 1).
- Passkeys (ADR 0002), card or gateway payments (never), checking a provider's terms (the owner's, before production; the site records the attestation).
