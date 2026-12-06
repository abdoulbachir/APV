// Generated from contract/openapi.yaml (v0.13.0). Do not edit.
// Run: cd contract && npm run generate:types
// Private to the signed-in account. Never use these types in a public page's data.

import type { CasePictureAlt, CasePictureAltBoth, CaseStories, CaseSummaries, CaseTitles, CaseUpdateText, CaseUpdateTexts, CategoryId, CategoryNames, Currency, CurrencyCode, CurrencyList, DonationAmount, DonationReference, DonationState, ExchangeRate, ForeignCurrency, FundTextStory, FundTextSummary, FundTextTitle, GiftTotal, Locale, LocalizedText, MediaPath, MovementXof, PageNumber, PageSizeValue, PaidDate, PaymentDetailsId, PaymentInstructions, PaymentMethodId, PaymentMethodList, PaymentMethodNames, PictureDescription, RecipientField, RecipientLabel, SignedXof, StaffLinkPurpose, TeamMemberBio, TeamMemberName, TeamMemberTitle, TeamPhotoAlt, Timestamp, TotalItems, TotalPages, TransferReasons, Xof } from './public-api';

export type DonationId = string;
export type PayerName = string;
export type PublicDonorName = string;
export type DonationDisplay = { "mode": "named" | "anonymous" | "hidden"; "publicName"?: PublicDonorName; };
export type DonationReportRequest = { "caseCode": string; "amount": DonationAmount; "paymentDetailsId": PaymentDetailsId; "paidOn": PaidDate; "payerName": PayerName; "paymentReference"?: string; "contact"?: string; "updatesEmail"?: EmailAddress; "display": DonationDisplay; };
export type EvidenceUpload = { "token": string; "expiresAt": Timestamp; "maxBytes": 5242880; "formats": Array<"image/jpeg" | "image/png">; };
export type DonationReceipt = { "currency"?: ForeignCurrency; "reference": DonationReference; "trackingCode": string; "state": DonationState; "caseCode": string; "amount": DonationAmount; "reportedAt": Timestamp; "evidenceUpload": EvidenceUpload | null; };
export type DonationStatusRequest = { "trackingCode": string; };
export type DonationStatus = { "currency"?: ForeignCurrency; "counted"?: Xof | null; "rate"?: ExchangeRate | null; "netCounted"?: Xof | null; "reference": DonationReference; "state": DonationState; "caseCode": string; "reportedAmount": DonationAmount; "reportedAt": Timestamp; "decidedAt": Timestamp | null; "confirmedAmount": DonationAmount | null; "confirmedCaseCode": string | null; "netAmount": GiftTotal | null; "rejectionReason": "not_received" | "duplicate" | "other" | null; "evidenceAttached": boolean; };
export type DonationConfirmRequest = { "expectedRate"?: ExchangeRate; "caseCode": string; "confirmedAmount": DonationAmount; "receivedOn": PaidDate; "providerReference"?: string; "listing": "as_requested" | "anonymous" | "hidden"; "note"?: string; };
export type DonationRejectRequest = { "reason": "not_received" | "duplicate" | "other"; "note"?: string; "notifyDonor"?: boolean; };
export type DonationEntryRequest = { "currency"?: ForeignCurrency; "expectedRate"?: ExchangeRate; "caseCode": string; "amount": DonationAmount; "receivedOn": PaidDate; "providerReference"?: string; "method": { "id"?: PaymentMethodId; "description"?: string; }; "payerName": PayerName; "display": DonationDisplay; "note": string; "reentryOf"?: DonationId; };
export type DonationReversalRequest = { "amount": DonationAmount; "reason": "duplicate_confirmation" | "wrong_amount" | "wrong_case" | "not_received" | "other"; "note": string; };
export type DonationRefundRequest = { "amount": DonationAmount; "refundedOn": PaidDate; "providerReference"?: string; "note": string; };
export type DonationListingRequest = { "listing": "anonymous" | "hidden"; };
export type StaffActor = { "id": AccountId; "displayName": DisplayName; };
export type ShownDetails = { "detailsId": PaymentDetailsId; "revision": number; "current": boolean; "supersededAt": Timestamp | null; "recipient": Array<RecipientField>; };
export type DonationMethodRef = { "id": PaymentMethodId | null; "description": string | null; };
export type DonationReported = { "caseCode": string; "amount": DonationAmount; "paidOn": PaidDate; "at": Timestamp; };
export type DonationDecision = { "state": "confirmed" | "rejected"; "at": Timestamp; "by": StaffActor; "caseCode": string | null; "amount": DonationAmount | null; "receivedOn": PaidDate | null; "providerReference": string | null; "listing": "named" | "anonymous" | "hidden" | null; "rejectionReason": "not_received" | "duplicate" | "other" | null; "note": string | null; };
export type DonationCorrection = { "counted"?: Xof; "ledgerEntryId": string; "kind": "donation_reversal" | "refund"; "amount": DonationAmount; "at": Timestamp; "reason": string | null; "providerReference": string | null; };
export type DonationHistoryEntry = { "at": Timestamp; "action": "reported" | "evidence_attached" | "evidence_deleted" | "confirmed" | "rejected" | "reopened" | "entered" | "reversed" | "refunded" | "listing_restricted"; "by": StaffActor | null; };
export type DonationDuplicateHint = { "currency"?: ForeignCurrency; "id": DonationId; "reference": DonationReference; "state": DonationState; "amount": DonationAmount; "reportedAt": Timestamp; };
export type DonationListItem = { "currency"?: ForeignCurrency; "counted"?: Xof | null; "rate"?: ExchangeRate | null; "netCounted"?: Xof | null; "id": DonationId; "reference": DonationReference; "origin": "reported" | "staff_entry"; "state": DonationState; "caseCode": string; "reportedAmount": DonationAmount | null; "confirmedAmount": DonationAmount | null; "netAmount": GiftTotal | null; "methodId": PaymentMethodId | null; "payerName": string | null; "reportedAt": Timestamp; "decidedAt": Timestamp | null; "evidence": "none" | "attached" | "deleted"; "flags": Array<"superseded_details" | "possible_duplicate" | "shortfall" | "reentered" | "different_case">; };
export type DonationPage = { "items": Array<DonationListItem>; "page": PageNumber; "pageSize": PageSizeValue; "totalItems": TotalItems; "totalPages": TotalPages; "pendingCount": number; };
export type DonationDetail = { "currency"?: ForeignCurrency; "counted"?: Xof | null; "rate"?: ExchangeRate | null; "netCounted"?: Xof | null; "id": DonationId; "reference": DonationReference; "origin": "reported" | "staff_entry"; "state": DonationState; "reported": DonationReported | null; "method": DonationMethodRef; "shownDetails": ShownDetails | null; "payerName": string | null; "paymentReference": string | null; "contact": string | null; "updatesEmail"?: EmailAddress; "display": DonationDisplayState; "linkedAccount": boolean; "evidence": "none" | "attached" | "deleted"; "flags": Array<"superseded_details" | "possible_duplicate" | "shortfall" | "reentered" | "different_case">; "decision": DonationDecision | null; "ledgerEntryId": string | null; "netAmount": GiftTotal | null; "corrections": Array<DonationCorrection>; "reentryOf": DonationId | null; "reenteredAs": DonationId | null; "possibleDuplicates": Array<DonationDuplicateHint>; "history": Array<DonationHistoryEntry>; "privateDetailsErasedAt": Timestamp | null; };
export type DonationDisplayState = { "mode": "named" | "anonymous" | "hidden"; "publicName": string | null; };
export type MyDonation = { "currency"?: ForeignCurrency; "counted"?: Xof | null; "rate"?: ExchangeRate | null; "netCounted"?: Xof | null; "reference": DonationReference; "state": DonationState; "linkedBy": "report" | "claim"; "caseCode": string; "caseTitle": string; "reportedAmount": DonationAmount | null; "recordedAt": Timestamp; "decidedAt": Timestamp | null; "confirmedAmount": DonationAmount | null; "confirmedCaseCode": string | null; "confirmedCaseTitle": string | null; "netAmount": GiftTotal | null; "corrections": Array<MyDonationCorrection>; "rejectionReason": "not_received" | "duplicate" | "other" | null; "listing": "named" | "anonymous" | "hidden" | null; "reentryOf": DonationReference | null; "evidenceAttached": boolean; };
export type MyDonationCorrection = { "counted"?: Xof; "kind": "donation_reversal" | "refund"; "amount": DonationAmount; "at": Timestamp; };
export type MyDonationPage = { "items": Array<MyDonation>; "page": PageNumber; "pageSize": PageSizeValue; "totalItems": TotalItems; "totalPages": TotalPages; };
export type DonationClaimRequest = { "trackingCode": string; };
export type DeleteAccountRequest = { "currentPassword": ExistingPassword; "hideNameOnGifts": boolean; };
export type ProfilePicture = { "format": "jpeg" | "png"; "width": number; "height": number; "bytes": number; "uploadedAt": Timestamp; "description": PictureDescription | null; "shown": boolean; "url": MediaPath | null; };
export type PictureSettingsRequest = { "shown": boolean; "description": PictureDescription | null; };
export type PictureRemovalRequest = { "reason": "offensive" | "impersonation" | "other"; };
export type TeamMemberId = string;
export type TeamMemberWriteRequest = { "name": TeamMemberName; "title": TeamMemberTitle; "bio": TeamMemberBio | null; "photoAlt": TeamPhotoAlt | null; };
export type TeamOrderRequest = { "memberIds": Array<TeamMemberId>; };
export type TeamPublishRequest = { "consentAttested": true; "photoConsentAttested": boolean; };
export type TeamConsent = { "attestedAt": Timestamp; "attestedBy": StaffActor; "photo": boolean; };
export type TeamPhotoInfo = { "format": "jpeg" | "png"; "width": number; "height": number; "bytes": number; "uploadedAt": Timestamp; "public": boolean; "url": MediaPath | null; };
export type TeamMemberDetail = { "id": TeamMemberId; "name": TeamMemberName; "title": TeamMemberTitle; "bio": TeamMemberBio | null; "photoAlt": TeamPhotoAlt | null; "photo": TeamPhotoInfo | null; "position": number; "published": boolean; "publishedAt": Timestamp | null; "consent": TeamConsent | null; "createdAt": Timestamp; "updatedAt": Timestamp; };
export type TeamRoster = { "members": Array<TeamMemberDetail>; };
export type ExchangeRateRequest = { "xofPerUnit": ExchangeRate; };
export type AccountId = string;
export type EmailAddress = string;
export type DisplayName = string;
export type Role = "donor" | "admin" | "super_admin";
export type Permission = "account.read_own" | "account.change_password" | "account.change_email" | "account.delete_own" | "account.picture" | "donations.read_own" | "donations.confirm" | "team.manage" | "cases.manage" | "case_updates.post" | "cases.review" | "fund.manage" | "disbursements.record" | "funds.transfer" | "exchange_rates.manage" | "disbursements.correct" | "payment_methods.manage" | "staff.manage" | "categories.manage" | "audit.read" | "contact_messages.read";
export type NewPassword = string;
export type ExistingPassword = string;
export type TotpCode = string;
export type OneTimeCredential = string;
export type RecoveryCode = string;
export type RegisterRequest = { "email": EmailAddress; "locale": Locale; };
export type LoginRequest = { "email": EmailAddress; "password": ExistingPassword; "staySignedIn"?: boolean; };
export type ChangePasswordRequest = { "currentPassword": ExistingPassword; "newPassword": NewPassword; };
export type SetPasswordRequest = { "credential": OneTimeCredential; "newPassword": NewPassword; };
export type EmailLinkToken = string;
export type ConfirmSignUpRequest = { "token": EmailLinkToken; "displayName": DisplayName; "password": NewPassword; "staySignedIn"?: boolean; "newCaseEmails"?: boolean; };
export type EmailLinkRequest = { "token": EmailLinkToken; };
export type EmailOnlyRequest = { "email": EmailAddress; };
export type EmailChangeRequest = { "currentPassword": ExistingPassword; "newEmail": EmailAddress; };
export type SignUpLinkCheck = { "email": EmailAddress; };
export type EmailRequestAccepted = { "status": "accepted"; };
export type EmailPreferences = { "giftEmails": boolean; "newCaseEmails"?: boolean; };
export type MfaVerifyRequest = TotpVerification | RecoveryCodeVerification;
export type TotpVerification = { "method": "totp"; "code": TotpCode; };
export type RecoveryCodeVerification = { "method": "recovery_code"; "code": RecoveryCode; };
export type MfaConfirmRequest = { "code": TotpCode; };
export type RecoveryCodesRequest = { "currentPassword": ExistingPassword; "code": TotpCode; };
export type RegistrationAccepted = { "status": "accepted"; };
export type Account = { "id": AccountId; "email": EmailAddress; "emailVerified": boolean; "displayName": DisplayName; "role": Role; "permissions": Array<Permission>; "mfa": { "required": boolean; "enrolled": boolean; "recoveryCodesRemaining": number | null; }; "locale": Locale; "createdAt": Timestamp; "session": { "idleExpiresAt": Timestamp; "absoluteExpiresAt": Timestamp; }; };
export type LoginResult = SignedIn | SecondFactorPending;
export type SignedIn = { "status": "authenticated"; "account": Account; };
export type SecondFactorPending = { "status": "mfa_required" | "mfa_enrollment_required"; "pendingExpiresAt": Timestamp; };
export type AuthOptions = { "registrationOpen": boolean; "emailAvailable"?: boolean; };
export type CsrfToken = { "headerName": "X-CSRF-TOKEN"; "token": string; };
export type MfaEnrollment = { "secret": string; "otpauthUri": string; "expiresAt": Timestamp; };
export type MfaRecoveryCodes = { "codes": Array<string>; "generatedAt": Timestamp; };
export type StaffCaseState = "draft" | "in_review" | "active" | "funded" | "delivered" | "closed";
export type StaffCaseCode = string;
export type StaffCategoryId = string;
export type CaseReviewComment = string;
export type CasePublicName = string;
export type CasePictureId = string;
export type CaseUpdateId = string;
export type StaffCasePicture = { "id": CasePictureId; "kind": "cover" | "gallery" | "update" | "handover"; "position": number | null; "alt": CasePictureAlt; "format": "jpeg" | "png"; "width": number; "height": number; "bytes": number; "uploadedAt": Timestamp; "public": boolean; "url": MediaPath | null; "thumbnailUrl": MediaPath | null; };
export type StaffCaseConsent = { "story": boolean; "name": boolean; "pictures": boolean; "picturesInEmails": boolean; "guardian": boolean; "consentGivenOn": string; "attestedAt": Timestamp; "attestedBy": StaffActor | null; };
export type StaffCaseConsentHistory = { "attestations": Array<StaffCaseConsent>; };
export type StaffReviewComment = { "comment": CaseReviewComment; "by": StaffActor; "at": Timestamp; };
export type StaffCaseDetail = { "code": StaffCaseCode; "state": StaffCaseState; "author": StaffActor | null; "category": StaffCategoryId; "title": CaseTitles; "summary": CaseSummaries; "story": CaseStories; "publicName": CasePublicName; "goal": MovementXof | null; "deadline": string | null; "deadlineTimezone": string | null; "paused": boolean; "acceptingDonations": boolean; "collectionEndedAt": Timestamp | null; "collectionGoalReached": boolean | null; "withdrawnAt": Timestamp | null; "reviewFlag": boolean; "featuredRank": number | null; "publishedAt": Timestamp | null; "cover": StaffCasePicture | null; "gallery": Array<StaffCasePicture>; "consent": StaffCaseConsent | null; "reviewComments": Array<StaffReviewComment>; "received": SignedXof; "delivered": Xof; "createdAt": Timestamp; "updatedAt": Timestamp; };
export type StaffCaseSummary = { "code": StaffCaseCode; "state": StaffCaseState; "author": StaffActor | null; "title": CaseTitles; "category": StaffCategoryId; "acceptingDonations": boolean; "paused": boolean; "received": SignedXof; "goal": MovementXof | null; "reviewFlag": boolean; "featuredRank": number | null; "withdrawn": boolean; "updatedAt": Timestamp; };
export type StaffCaseList = { "items": Array<StaffCaseSummary>; "page": number; "pageSize": number; "totalItems": number; };
export type CaseWriteRequest = { "category": StaffCategoryId; "title": CaseTitles; "summary": CaseSummaries; "story": CaseStories; "publicName": CasePublicName; "goal": number | null; "deadline": string | null; };
export type CaseConsentRequest = { "story": boolean; "name": boolean; "pictures": boolean; "picturesInEmails": boolean; "guardian": boolean; "consentGivenOn": string; };
export type CasePrivateRecord = { "fullName": string; "contact": string; "notes": string; };
export type CaseSendBackRequest = { "comment": CaseReviewComment; };
export type CaseReopenRequest = { "reopenCollection": boolean; };
export type CaseWithdrawRequest = { "confirm": true; };
export type CaseDeliverRequest = { "handoverText": CaseUpdateTexts | null; "useHandoverPhoto": boolean; "handoverPhotoAlt": CasePictureAltBoth | null; };
export type CasePhotoOrderRequest = { "pictureIds": Array<CasePictureId>; };
export type CasePictureAltRequest = { "pictures": Array<{ "id": CasePictureId; "alt": CasePictureAlt; }>; };
export type CaseUpdateWriteRequest = { "text": CaseUpdateTexts; "photoAlt": CasePictureAlt | null; };
export type CaseTranslationRequest = { "locale": Locale; "text": CaseUpdateText; };
export type StaffCaseUpdate = { "id": CaseUpdateId; "caseCode": StaffCaseCode; "text": CaseUpdateTexts; "writtenIn": Locale; "postedAt": Timestamp; "editedAt": Timestamp | null; "removedAt": Timestamp | null; "author": StaffActor | null; "photo": StaffCasePicture | null; "photoAlt": CasePictureAlt | null; };
export type StaffCaseUpdateList = { "updates": Array<StaffCaseUpdate>; };
export type FeaturedCasesRequest = { "codes": Array<StaffCaseCode>; };
export type FeaturedCases = { "codes": Array<StaffCaseCode>; };
export type FundText = { "title": FundTextTitle; "summary": FundTextSummary; "story": FundTextStory; };
export type FundTextRequest = { "title": FundTextTitle; "summary": FundTextSummary; "story": FundTextStory; };
export type MoneyCaseCode = string;
export type LedgerEntryId = string;
export type DisbursementMethod = "cash" | "mobile_money" | "bank_transfer" | "in_kind" | "other";
export type MoneyNote = string;
export type DisbursementCorrectionReason = "recorded_in_error" | "wrong_amount" | "wrong_case" | "money_returned" | "other";
export type DisbursementRequest = { "amount": MovementXof; "deliveredOn": string; "method": DisbursementMethod; "note": MoneyNote | null; };
export type DisbursementCorrectionRequest = { "amount": MovementXof; "reason": DisbursementCorrectionReason; "note": MoneyNote; };
export type TransferRequest = { "fromCode": MoneyCaseCode; "toCode": MoneyCaseCode; "amount": MovementXof; "transferredOn": string; "reason": TransferReasons; };
export type TransferUndoRequest = { "amount": MovementXof; "reason": TransferReasons; };
export type DisbursementProofInfo = { "format": "jpeg" | "png"; "width": number; "height": number; "bytes": number; "uploadedAt": Timestamp; };
export type MoneyCorrection = { "id": LedgerEntryId; "amount": MovementXof; "reason": DisbursementCorrectionReason | null; "note": MoneyNote | null; "at": Timestamp; "by": StaffActor | null; };
export type StaffDisbursement = { "id": LedgerEntryId; "caseCode": MoneyCaseCode; "amount": MovementXof; "deliveredOn": string; "method": DisbursementMethod | null; "note": MoneyNote | null; "recordedAt": Timestamp; "recordedBy": StaffActor | null; "proof": DisbursementProofInfo | null; "corrections": Array<MoneyCorrection>; "standing": Xof; };
export type TransferReversal = { "id": LedgerEntryId; "amount": MovementXof; "reason": TransferReasons | null; "at": Timestamp; "by": StaffActor | null; };
export type StaffTransfer = { "id": LedgerEntryId; "fromCode": MoneyCaseCode; "toCode": MoneyCaseCode; "amount": MovementXof; "transferredOn": string; "reason": TransferReasons | null; "recordedAt": Timestamp; "recordedBy": StaffActor | null; "reversals": Array<TransferReversal>; "standing": Xof; };
export type CaseMoney = { "code": MoneyCaseCode; "goal": MovementXof | null; "received": SignedXof; "delivered": Xof; "available": SignedXof; "hasShortfall": boolean; "surplus": Xof; "disbursements": Array<StaffDisbursement>; "transfers": Array<StaffTransfer>; };
export type ReauthRequest = { "currentPassword": ExistingPassword; "code": TotpCode; };
export type ReauthOnlyRequest = { "reauth": ReauthRequest; };
export type EligibilityAttestation = { "checkedBy": string; "checkedOn": string; "notes": string; };
export type EligibilityAttestationRequest = { "checkedBy": string; "checkedOn": string; "notes": string; };
export type PaymentDetailsVersion = { "detailsId": PaymentDetailsId; "revision": number; "publishedAt": Timestamp; "publishedBy": string | null; "supersededAt": Timestamp | null; "instructions": LocalizedText; "recipient": Array<RecipientField>; };
export type AdminPaymentMethod = { "id": PaymentMethodId; "labels": LocalizedText; "position": number; "currency": CurrencyCode; "currencyChangeable": boolean; "active": boolean; "attestation": EligibilityAttestation | null; "current": PaymentDetailsVersion | null; "history"?: Array<PaymentDetailsVersion>; "createdAt": Timestamp; };
export type AdminPaymentMethodList = { "methods": Array<AdminPaymentMethod>; };
export type PaymentMethodCreateRequest = { "id": PaymentMethodId; "labels": PaymentMethodNames; "currency": CurrencyCode; "reauth": ReauthRequest; };
export type PaymentMethodNamesRequest = { "labels": PaymentMethodNames; "reauth": ReauthRequest; };
export type PaymentMethodOrderRequest = { "methodIds": Array<PaymentMethodId>; "reauth": ReauthRequest; };
export type PaymentMethodCurrencyRequest = { "currency": CurrencyCode; "reauth": ReauthRequest; };
export type RecipientFieldRequest = { "labels": RecipientLabel; "value": string; "format": "text" | "link"; };
export type PaymentDetailsRequest = { "replaces": PaymentDetailsId | null; "instructions": PaymentInstructions; "recipient": Array<RecipientFieldRequest>; "reauth": ReauthRequest; };
export type PaymentMethodActivateRequest = { "attestation"?: EligibilityAttestationRequest; "reauth": ReauthRequest; };
export type StaffState = "active" | "not_activated" | "disabled";
export type StaffAccount = { "id": AccountId; "email": EmailAddress; "displayName": DisplayName; "role": "admin" | "super_admin"; "canDisburse": boolean; "state": StaffState; "mfaEnrolled": boolean; "pendingLink": { "purpose": StaffLinkPurpose; "expiresAt": Timestamp; } | null; "createdAt": Timestamp; };
export type StaffList = { "accounts": Array<StaffAccount>; };
export type StaffCreateRequest = { "email": EmailAddress; "displayName": DisplayName; "canDisburse": boolean; "locale": Locale; "reauth": ReauthRequest; };
export type StaffIdentityCheckRequest = { "identityCheck": string; "reauth": ReauthRequest; };
export type StaffCanDisburseRequest = { "canDisburse": boolean; "reauth": ReauthRequest; };
export type StaffLink = { "purpose": StaffLinkPurpose; "link": string; "expiresAt": Timestamp; };
export type AdminCategory = { "id": CategoryId; "labels": CategoryNames; "position": number; "active": boolean; "cases": number; };
export type AdminCategoryList = { "categories": Array<AdminCategory>; };
export type CategoryCreateRequest = { "id": CategoryId; "labels": CategoryNames; };
export type CategoryNamesRequest = { "labels": CategoryNames; };
export type CategoryOrderRequest = { "categoryIds": Array<CategoryId>; };
export type AuditEventId = number;
export type AuditKind = "access" | "email" | "staff" | "cases" | "money" | "payment_methods" | "team" | "categories" | "contact" | "audit" | "other";
export type AuditOutcome = "success" | "failure" | "refused";
export type AuditDay = string;
export type AuditSearchRequest = { "from"?: AuditDay; "to"?: AuditDay; "kind"?: AuditKind; "person"?: EmailAddress; "outcome"?: AuditOutcome; "before"?: AuditCursor; };
export type StaffViewOfAccount = { "kind": "account"; "accountId": AccountId; "displayName": DisplayName; "email": EmailAddress; } | { "kind": "deleted"; };
export type AuditActor = StaffViewOfAccount | { "kind": "operator"; "operator": string; } | { "kind": "system"; };
export type AuditDetail = { "name": string; "value": string; };
export type AuditEvent = { "id": AuditEventId; "occurredAt": Timestamp; "type": string; "kind": AuditKind; "outcome": AuditOutcome; "actor": AuditActor; "target": StaffViewOfAccount | null; "details": Array<AuditDetail>; };
export type AuditEventDetail = { "id": AuditEventId; "occurredAt": Timestamp; "type": string; "kind": AuditKind; "outcome": AuditOutcome; "actor": AuditActor; "target": StaffViewOfAccount | null; "details": Array<AuditDetail>; "clientAddress": string | null; "requestId": string | null; };
export type AuditEventPage = { "events": Array<AuditEvent>; "next": AuditCursor | null; };
export type AuditCursor = string;
export type ContactMessageId = string;
export type ContactMessageCursor = string;
export type ContactTopic = "gift" | "case" | "giving" | "other";
export type ContactMessageRequest = { "name": string; "email": EmailAddress; "topic": ContactTopic; "giftReference"?: DonationReference; "message": string; "website"?: string; };
export type ContactMessage = { "id": ContactMessageId; "receivedAt": Timestamp; "name": string; "email": EmailAddress; "topic": ContactTopic; "giftReference": DonationReference | null; "message": string; "locale": Locale; "account": StaffViewOfAccount | null; "answeredAt": Timestamp | null; "answeredBy": DisplayName | null; "expiresAt": Timestamp; };
export type ContactMessagePage = { "messages": Array<ContactMessage>; "next": ContactMessageCursor | null; "counts": { "open": number; "answered": number; }; };
export type ContactMessageAnsweredRequest = { "answered": boolean; };

/** Send this header, with the token from getCsrfToken, on methods other than GET, HEAD and OPTIONS. */
export const csrfHeaderName = "X-CSRF-TOKEN" as const;

/** The state of this browser's session. Each operation lists the states in which it may be called. */
export type SessionState = "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated";

export interface IdentityOperations {
  getCsrfToken: { method: "GET"; request: null; response: CsrfToken; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  getAuthOptions: { method: "GET"; request: null; response: AuthOptions; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  register: { method: "POST"; request: RegisterRequest; response: RegistrationAccepted; status: 202; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required"; };
  login: { method: "POST"; request: LoginRequest; response: LoginResult; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required"; };
  logout: { method: "POST"; request: null; response: null; status: 204; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  changePassword: { method: "POST"; request: ChangePasswordRequest; response: null; status: 204; query: {  }; path: {  }; allowedStates: "authenticated"; };
  setPasswordWithCredential: { method: "POST"; request: SetPasswordRequest; response: null; status: 204; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required"; };
  verifyMfa: { method: "POST"; request: MfaVerifyRequest; response: SignedIn; status: 200; query: {  }; path: {  }; allowedStates: "mfa_required"; };
  beginMfaEnrollment: { method: "POST"; request: null; response: MfaEnrollment; status: 200; query: {  }; path: {  }; allowedStates: "mfa_enrollment_required"; };
  confirmMfaEnrollment: { method: "POST"; request: MfaConfirmRequest; response: MfaRecoveryCodes; status: 200; query: {  }; path: {  }; allowedStates: "mfa_enrollment_required"; };
  regenerateRecoveryCodes: { method: "POST"; request: RecoveryCodesRequest; response: MfaRecoveryCodes; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getMyAccount: { method: "GET"; request: null; response: Account; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
}

export const identityPaths = {
  getCsrfToken: "/auth/csrf",
  getAuthOptions: "/auth/options",
  register: "/auth/register",
  login: "/auth/login",
  logout: "/auth/logout",
  changePassword: "/auth/change-password",
  setPasswordWithCredential: "/auth/set-password",
  verifyMfa: "/auth/mfa/verify",
  beginMfaEnrollment: "/auth/mfa/enroll",
  confirmMfaEnrollment: "/auth/mfa/confirm",
  regenerateRecoveryCodes: "/auth/mfa/recovery-codes",
  getMyAccount: "/me",
} as const;

/** Donation lifecycle operations (contract/donation-lifecycle.md). Reporting needs no account; review needs donations.confirm. */
export interface DonationOperations {
  listPaymentMethods: { method: "GET"; request: null; response: PaymentMethodList; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  reportDonation: { method: "POST"; request: DonationReportRequest; response: DonationReceipt; status: 201; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  attachDonationEvidence: { method: "POST"; request: null; response: null; status: 204; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  getDonationStatus: { method: "POST"; request: DonationStatusRequest; response: DonationStatus; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  listDonations: { method: "GET"; request: null; response: DonationPage; status: 200; query: { "status"?: "reported" | "confirmed" | "rejected" | "all"; "caseCode"?: string; "reference"?: string; "page"?: number; "pageSize"?: number; }; path: {  }; allowedStates: "authenticated"; };
  enterDonation: { method: "POST"; request: DonationEntryRequest; response: DonationDetail; status: 201; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getDonation: { method: "GET"; request: null; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  getDonationEvidence: { method: "GET"; request: null; response: null; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  deleteDonationEvidence: { method: "POST"; request: null; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  confirmDonation: { method: "POST"; request: DonationConfirmRequest; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  rejectDonation: { method: "POST"; request: DonationRejectRequest; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  reopenDonation: { method: "POST"; request: null; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  reverseDonation: { method: "POST"; request: DonationReversalRequest; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  refundDonation: { method: "POST"; request: DonationRefundRequest; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  restrictDonationListing: { method: "POST"; request: DonationListingRequest; response: DonationDetail; status: 200; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
  removeDonorPicture: { method: "POST"; request: PictureRemovalRequest; response: null; status: 204; query: {  }; path: { "donationId": DonationId; }; allowedStates: "authenticated"; };
}

export const donationPaths = {
  listPaymentMethods: "/giving/methods",
  reportDonation: "/donations",
  attachDonationEvidence: "/donations/evidence",
  getDonationStatus: "/donations/status",
  listDonations: "/admin/donations",
  enterDonation: "/admin/donations",
  getDonation: "/admin/donations/{donationId}",
  getDonationEvidence: "/admin/donations/{donationId}/evidence",
  deleteDonationEvidence: "/admin/donations/{donationId}/evidence/delete",
  confirmDonation: "/admin/donations/{donationId}/confirm",
  rejectDonation: "/admin/donations/{donationId}/reject",
  reopenDonation: "/admin/donations/{donationId}/reopen",
  reverseDonation: "/admin/donations/{donationId}/reversals",
  refundDonation: "/admin/donations/{donationId}/refunds",
  restrictDonationListing: "/admin/donations/{donationId}/listing",
  removeDonorPicture: "/admin/donations/{donationId}/picture/delete",
} as const;

/** Managing the team of the About page (contract/team-members.md). Every operation needs team.manage. The public read is listTeamMembers, in public-api. */
export interface TeamOperations {
  listTeamRoster: { method: "GET"; request: null; response: TeamRoster; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  createTeamMember: { method: "POST"; request: TeamMemberWriteRequest; response: TeamMemberDetail; status: 201; query: {  }; path: {  }; allowedStates: "authenticated"; };
  setTeamOrder: { method: "POST"; request: TeamOrderRequest; response: TeamRoster; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  updateTeamMember: { method: "POST"; request: TeamMemberWriteRequest; response: TeamMemberDetail; status: 200; query: {  }; path: { "memberId": TeamMemberId; }; allowedStates: "authenticated"; };
  publishTeamMember: { method: "POST"; request: TeamPublishRequest; response: TeamMemberDetail; status: 200; query: {  }; path: { "memberId": TeamMemberId; }; allowedStates: "authenticated"; };
  unpublishTeamMember: { method: "POST"; request: null; response: TeamMemberDetail; status: 200; query: {  }; path: { "memberId": TeamMemberId; }; allowedStates: "authenticated"; };
  deleteTeamMember: { method: "POST"; request: null; response: null; status: 204; query: {  }; path: { "memberId": TeamMemberId; }; allowedStates: "authenticated"; };
  getTeamMemberPhoto: { method: "GET"; request: null; response: null; status: 200; query: {  }; path: { "memberId": TeamMemberId; }; allowedStates: "authenticated"; };
  uploadTeamMemberPhoto: { method: "POST"; request: null; response: TeamMemberDetail; status: 200; query: {  }; path: { "memberId": TeamMemberId; }; allowedStates: "authenticated"; };
  deleteTeamMemberPhoto: { method: "POST"; request: null; response: TeamMemberDetail; status: 200; query: {  }; path: { "memberId": TeamMemberId; }; allowedStates: "authenticated"; };
}

export const teamPaths = {
  listTeamRoster: "/admin/team/members",
  createTeamMember: "/admin/team/members",
  setTeamOrder: "/admin/team/order",
  updateTeamMember: "/admin/team/members/{memberId}",
  publishTeamMember: "/admin/team/members/{memberId}/publish",
  unpublishTeamMember: "/admin/team/members/{memberId}/unpublish",
  deleteTeamMember: "/admin/team/members/{memberId}/delete",
  getTeamMemberPhoto: "/admin/team/members/{memberId}/photo",
  uploadTeamMemberPhoto: "/admin/team/members/{memberId}/photo",
  deleteTeamMemberPhoto: "/admin/team/members/{memberId}/photo/delete",
} as const;

/** The signed-in person's own gifts, claims, picture and account deletion (contract/donor-accounts.md). */
export interface AccountOperations {
  listMyDonations: { method: "GET"; request: null; response: MyDonationPage; status: 200; query: { "page"?: number; "pageSize"?: number; }; path: {  }; allowedStates: "authenticated"; };
  claimDonation: { method: "POST"; request: DonationClaimRequest; response: MyDonation; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  deleteMyAccount: { method: "POST"; request: DeleteAccountRequest; response: null; status: 204; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getMyPicture: { method: "GET"; request: null; response: ProfilePicture; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  uploadMyPicture: { method: "POST"; request: null; response: ProfilePicture; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getMyPictureFile: { method: "GET"; request: null; response: null; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  setMyPictureSettings: { method: "POST"; request: PictureSettingsRequest; response: ProfilePicture; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  deleteMyPicture: { method: "POST"; request: null; response: null; status: 204; query: {  }; path: {  }; allowedStates: "authenticated"; };
}

export const accountPaths = {
  listMyDonations: "/me/donations",
  claimDonation: "/me/donations/claim",
  deleteMyAccount: "/me/delete",
  getMyPicture: "/me/picture",
  uploadMyPicture: "/me/picture",
  getMyPictureFile: "/me/picture/file",
  setMyPictureSettings: "/me/picture/settings",
  deleteMyPicture: "/me/picture/delete",
} as const;

/** Email (contract/email.md, version 0.8.0): confirming a sign-up, password reset, changing the address, gift-email settings. */
export interface EmailOperations {
  confirmSignUp: { method: "POST"; request: ConfirmSignUpRequest; response: SignedIn; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required"; };
  checkSignUpLink: { method: "POST"; request: EmailLinkRequest; response: SignUpLinkCheck; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required"; };
  resendSignUpLink: { method: "POST"; request: EmailOnlyRequest; response: EmailRequestAccepted; status: 202; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required"; };
  requestPasswordReset: { method: "POST"; request: EmailOnlyRequest; response: EmailRequestAccepted; status: 202; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required"; };
  confirmEmailChange: { method: "POST"; request: EmailLinkRequest; response: null; status: 204; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  requestEmailChange: { method: "POST"; request: EmailChangeRequest; response: EmailRequestAccepted; status: 202; query: {  }; path: {  }; allowedStates: "authenticated"; };
  requestEmailProof: { method: "POST"; request: null; response: EmailRequestAccepted; status: 202; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getEmailPreferences: { method: "GET"; request: null; response: EmailPreferences; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  setEmailPreferences: { method: "POST"; request: EmailPreferences; response: EmailPreferences; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  optOutOfGiftEmails: { method: "POST"; request: EmailLinkRequest; response: null; status: 204; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
}

export const emailPaths = {
  confirmSignUp: "/auth/verify-email",
  checkSignUpLink: "/auth/verify-email/check",
  resendSignUpLink: "/auth/verify-email/resend",
  requestPasswordReset: "/auth/password-reset",
  confirmEmailChange: "/auth/email-change/confirm",
  requestEmailChange: "/me/email/change",
  requestEmailProof: "/me/email/verify",
  getEmailPreferences: "/me/email-preferences",
  setEmailPreferences: "/me/email-preferences",
  optOutOfGiftEmails: "/email/opt-out",
} as const;

/** Case administration (contract/case-administration.md, version 0.9.0). Needs cases.manage, case_updates.post, cases.review or fund.manage as each operation says. */
export interface CaseAdminOperations {
  listStaffCases: { method: "GET"; request: null; response: StaffCaseList; status: 200; query: { "state"?: "draft" | "in_review" | "active" | "funded" | "delivered" | "closed"; "page"?: number; "pageSize"?: number; }; path: {  }; allowedStates: "authenticated"; };
  createCase: { method: "POST"; request: CaseWriteRequest; response: StaffCaseDetail; status: 201; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getStaffCase: { method: "GET"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  updateCase: { method: "POST"; request: CaseWriteRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  deleteCaseDraft: { method: "POST"; request: null; response: null; status: 204; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  submitCase: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  withdrawCaseSubmission: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  sendCaseBack: { method: "POST"; request: CaseSendBackRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  approveCase: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  pauseCaseGifts: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  resumeCaseGifts: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  endCaseCollection: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  closeCase: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  clearCaseReviewFlag: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  markCaseDelivered: { method: "POST"; request: CaseDeliverRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  reopenCase: { method: "POST"; request: CaseReopenRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  withdrawCase: { method: "POST"; request: CaseWithdrawRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  getCasePrivateRecord: { method: "GET"; request: null; response: CasePrivateRecord; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  setCasePrivateRecord: { method: "POST"; request: CasePrivateRecord; response: CasePrivateRecord; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  getCaseConsentHistory: { method: "GET"; request: null; response: StaffCaseConsentHistory; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  attestCaseConsent: { method: "POST"; request: CaseConsentRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  uploadCaseCover: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  deleteCaseCover: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  addCaseGalleryPicture: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  setCaseGalleryOrder: { method: "POST"; request: CasePhotoOrderRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  replaceCaseGalleryPicture: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; "pictureId": string; }; allowedStates: "authenticated"; };
  deleteCaseGalleryPicture: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; "pictureId": string; }; allowedStates: "authenticated"; };
  setCasePictureDescriptions: { method: "POST"; request: CasePictureAltRequest; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  getCasePicture: { method: "GET"; request: null; response: null; status: 200; query: {  }; path: { "code": string; "pictureId": string; }; allowedStates: "authenticated"; };
  uploadCaseHandoverPicture: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  deleteCaseHandoverPicture: { method: "POST"; request: null; response: StaffCaseDetail; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  listStaffCaseUpdates: { method: "GET"; request: null; response: StaffCaseUpdateList; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  postCaseUpdate: { method: "POST"; request: CaseUpdateWriteRequest; response: StaffCaseUpdate; status: 201; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  editCaseUpdate: { method: "POST"; request: CaseUpdateWriteRequest; response: StaffCaseUpdate; status: 200; query: {  }; path: { "code": string; "updateId": string; }; allowedStates: "authenticated"; };
  translateCaseUpdate: { method: "POST"; request: CaseTranslationRequest; response: StaffCaseUpdate; status: 200; query: {  }; path: { "code": string; "updateId": string; }; allowedStates: "authenticated"; };
  removeCaseUpdate: { method: "POST"; request: null; response: StaffCaseUpdate; status: 200; query: {  }; path: { "code": string; "updateId": string; }; allowedStates: "authenticated"; };
  uploadCaseUpdatePicture: { method: "POST"; request: null; response: StaffCaseUpdate; status: 200; query: {  }; path: { "code": string; "updateId": string; }; allowedStates: "authenticated"; };
  deleteCaseUpdatePicture: { method: "POST"; request: null; response: StaffCaseUpdate; status: 200; query: {  }; path: { "code": string; "updateId": string; }; allowedStates: "authenticated"; };
  getFeaturedCases: { method: "GET"; request: null; response: FeaturedCases; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  setFeaturedCases: { method: "POST"; request: FeaturedCasesRequest; response: FeaturedCases; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getFundText: { method: "GET"; request: null; response: FundText; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  setFundText: { method: "POST"; request: FundTextRequest; response: FundText; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
}

export const caseAdminPaths = {
  listStaffCases: "/admin/cases",
  createCase: "/admin/cases",
  getStaffCase: "/admin/cases/{code}",
  updateCase: "/admin/cases/{code}",
  deleteCaseDraft: "/admin/cases/{code}/delete",
  submitCase: "/admin/cases/{code}/submit",
  withdrawCaseSubmission: "/admin/cases/{code}/withdraw-submission",
  sendCaseBack: "/admin/cases/{code}/send-back",
  approveCase: "/admin/cases/{code}/approve",
  pauseCaseGifts: "/admin/cases/{code}/pause",
  resumeCaseGifts: "/admin/cases/{code}/resume",
  endCaseCollection: "/admin/cases/{code}/end-collection",
  closeCase: "/admin/cases/{code}/close",
  clearCaseReviewFlag: "/admin/cases/{code}/review-flag/clear",
  markCaseDelivered: "/admin/cases/{code}/deliver",
  reopenCase: "/admin/cases/{code}/reopen",
  withdrawCase: "/admin/cases/{code}/withdraw",
  getCasePrivateRecord: "/admin/cases/{code}/private",
  setCasePrivateRecord: "/admin/cases/{code}/private",
  getCaseConsentHistory: "/admin/cases/{code}/consent",
  attestCaseConsent: "/admin/cases/{code}/consent",
  uploadCaseCover: "/admin/cases/{code}/cover",
  deleteCaseCover: "/admin/cases/{code}/cover/delete",
  addCaseGalleryPicture: "/admin/cases/{code}/photos",
  setCaseGalleryOrder: "/admin/cases/{code}/photos/order",
  replaceCaseGalleryPicture: "/admin/cases/{code}/photos/{pictureId}/replace",
  deleteCaseGalleryPicture: "/admin/cases/{code}/photos/{pictureId}/delete",
  setCasePictureDescriptions: "/admin/cases/{code}/pictures/alt",
  getCasePicture: "/admin/cases/{code}/pictures/{pictureId}",
  uploadCaseHandoverPicture: "/admin/cases/{code}/handover-photo",
  deleteCaseHandoverPicture: "/admin/cases/{code}/handover-photo/delete",
  listStaffCaseUpdates: "/admin/cases/{code}/updates",
  postCaseUpdate: "/admin/cases/{code}/updates",
  editCaseUpdate: "/admin/cases/{code}/updates/{updateId}",
  translateCaseUpdate: "/admin/cases/{code}/updates/{updateId}/translation",
  removeCaseUpdate: "/admin/cases/{code}/updates/{updateId}/remove",
  uploadCaseUpdatePicture: "/admin/cases/{code}/updates/{updateId}/photo",
  deleteCaseUpdatePicture: "/admin/cases/{code}/updates/{updateId}/photo/delete",
  getFeaturedCases: "/admin/featured",
  setFeaturedCases: "/admin/featured",
  getFundText: "/admin/fund",
  setFundText: "/admin/fund",
} as const;

/** Money out (contract/money-out.md, version 0.10.0): disbursements, their proof, transfers and corrections. */
export interface MoneyOperations {
  getCaseMoney: { method: "GET"; request: null; response: CaseMoney; status: 200; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  recordDisbursement: { method: "POST"; request: DisbursementRequest; response: StaffDisbursement; status: 201; query: {  }; path: { "code": string; }; allowedStates: "authenticated"; };
  getDisbursementProof: { method: "GET"; request: null; response: null; status: 200; query: {  }; path: { "entryId": string; }; allowedStates: "authenticated"; };
  uploadDisbursementProof: { method: "POST"; request: null; response: StaffDisbursement; status: 200; query: {  }; path: { "entryId": string; }; allowedStates: "authenticated"; };
  deleteDisbursementProof: { method: "POST"; request: null; response: StaffDisbursement; status: 200; query: {  }; path: { "entryId": string; }; allowedStates: "authenticated"; };
  correctDisbursement: { method: "POST"; request: DisbursementCorrectionRequest; response: StaffDisbursement; status: 200; query: {  }; path: { "entryId": string; }; allowedStates: "authenticated"; };
  recordTransfer: { method: "POST"; request: TransferRequest; response: StaffTransfer; status: 201; query: {  }; path: {  }; allowedStates: "authenticated"; };
  undoTransfer: { method: "POST"; request: TransferUndoRequest; response: StaffTransfer; status: 200; query: {  }; path: { "transferId": string; }; allowedStates: "authenticated"; };
}

export const moneyPaths = {
  getCaseMoney: "/admin/cases/{code}/money",
  recordDisbursement: "/admin/cases/{code}/disbursements",
  getDisbursementProof: "/admin/disbursements/{entryId}/proof",
  uploadDisbursementProof: "/admin/disbursements/{entryId}/proof",
  deleteDisbursementProof: "/admin/disbursements/{entryId}/proof/delete",
  correctDisbursement: "/admin/disbursements/{entryId}/reversals",
  recordTransfer: "/admin/transfers",
  undoTransfer: "/admin/transfers/{transferId}/reversals",
} as const;

/** Currencies (contract/currencies.md, version 0.11.0): the three currencies and their rates. The read is public; setting a rate needs exchange_rates.manage. */
export interface CurrencyOperations {
  listCurrencies: { method: "GET"; request: null; response: CurrencyList; status: 200; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  setExchangeRate: { method: "POST"; request: ExchangeRateRequest; response: Currency; status: 200; query: {  }; path: { "currency": string; }; allowedStates: "authenticated"; };
}

export const currencyPaths = {
  listCurrencies: "/currencies",
  setExchangeRate: "/admin/exchange-rates/{currency}",
} as const;

/** Super administration (contract/super-administration.md, version 0.12.0): payment methods and administrators. Needs payment_methods.manage or staff.manage; every change carries the re-check. */
export interface SuperAdminOperations {
  listAdminPaymentMethods: { method: "GET"; request: null; response: AdminPaymentMethodList; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  createPaymentMethod: { method: "POST"; request: PaymentMethodCreateRequest; response: AdminPaymentMethod; status: 201; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getAdminPaymentMethod: { method: "GET"; request: null; response: AdminPaymentMethod; status: 200; query: {  }; path: { "methodId": PaymentMethodId; }; allowedStates: "authenticated"; };
  renamePaymentMethod: { method: "POST"; request: PaymentMethodNamesRequest; response: AdminPaymentMethod; status: 200; query: {  }; path: { "methodId": PaymentMethodId; }; allowedStates: "authenticated"; };
  setPaymentMethodOrder: { method: "POST"; request: PaymentMethodOrderRequest; response: AdminPaymentMethodList; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  setPaymentMethodCurrency: { method: "POST"; request: PaymentMethodCurrencyRequest; response: AdminPaymentMethod; status: 200; query: {  }; path: { "methodId": PaymentMethodId; }; allowedStates: "authenticated"; };
  publishPaymentDetails: { method: "POST"; request: PaymentDetailsRequest; response: AdminPaymentMethod; status: 201; query: {  }; path: { "methodId": PaymentMethodId; }; allowedStates: "authenticated"; };
  activatePaymentMethod: { method: "POST"; request: PaymentMethodActivateRequest; response: AdminPaymentMethod; status: 200; query: {  }; path: { "methodId": PaymentMethodId; }; allowedStates: "authenticated"; };
  deactivatePaymentMethod: { method: "POST"; request: ReauthOnlyRequest; response: AdminPaymentMethod; status: 200; query: {  }; path: { "methodId": PaymentMethodId; }; allowedStates: "authenticated"; };
  listStaff: { method: "GET"; request: null; response: StaffList; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  createStaffAccount: { method: "POST"; request: StaffCreateRequest; response: StaffLink; status: 201; query: {  }; path: {  }; allowedStates: "authenticated"; };
  issueStaffActivationLink: { method: "POST"; request: ReauthOnlyRequest; response: StaffLink; status: 200; query: {  }; path: { "accountId": AccountId; }; allowedStates: "authenticated"; };
  issueStaffPasswordReset: { method: "POST"; request: StaffIdentityCheckRequest; response: StaffLink; status: 200; query: {  }; path: { "accountId": AccountId; }; allowedStates: "authenticated"; };
  recoverStaffAccess: { method: "POST"; request: StaffIdentityCheckRequest; response: StaffLink; status: 200; query: {  }; path: { "accountId": AccountId; }; allowedStates: "authenticated"; };
  setStaffCanDisburse: { method: "POST"; request: StaffCanDisburseRequest; response: StaffAccount; status: 200; query: {  }; path: { "accountId": AccountId; }; allowedStates: "authenticated"; };
  disableStaffAccount: { method: "POST"; request: ReauthOnlyRequest; response: StaffAccount; status: 200; query: {  }; path: { "accountId": AccountId; }; allowedStates: "authenticated"; };
  enableStaffAccount: { method: "POST"; request: ReauthOnlyRequest; response: StaffAccount; status: 200; query: {  }; path: { "accountId": AccountId; }; allowedStates: "authenticated"; };
}

export const superAdminPaths = {
  listAdminPaymentMethods: "/admin/payment-methods",
  createPaymentMethod: "/admin/payment-methods",
  getAdminPaymentMethod: "/admin/payment-methods/{methodId}",
  renamePaymentMethod: "/admin/payment-methods/{methodId}",
  setPaymentMethodOrder: "/admin/payment-method-order",
  setPaymentMethodCurrency: "/admin/payment-methods/{methodId}/currency",
  publishPaymentDetails: "/admin/payment-methods/{methodId}/details",
  activatePaymentMethod: "/admin/payment-methods/{methodId}/activate",
  deactivatePaymentMethod: "/admin/payment-methods/{methodId}/deactivate",
  listStaff: "/admin/staff",
  createStaffAccount: "/admin/staff",
  issueStaffActivationLink: "/admin/staff/{accountId}/activation",
  issueStaffPasswordReset: "/admin/staff/{accountId}/password-reset",
  recoverStaffAccess: "/admin/staff/{accountId}/recovery",
  setStaffCanDisburse: "/admin/staff/{accountId}/can-disburse",
  disableStaffAccount: "/admin/staff/{accountId}/disable",
  enableStaffAccount: "/admin/staff/{accountId}/enable",
} as const;

/** Site administration (contract/site-administration.md, version 0.13.0): categories (categories.manage), the audit log (audit.read), contact messages (contact_messages.read), and the public contact form (sendContactMessage, any session state). No re-check. */
export interface SiteAdminOperations {
  listAdminCategories: { method: "GET"; request: null; response: AdminCategoryList; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  createCategory: { method: "POST"; request: CategoryCreateRequest; response: AdminCategory; status: 201; query: {  }; path: {  }; allowedStates: "authenticated"; };
  renameCategory: { method: "POST"; request: CategoryNamesRequest; response: AdminCategory; status: 200; query: {  }; path: { "categoryId": CategoryId; }; allowedStates: "authenticated"; };
  setCategoryOrder: { method: "POST"; request: CategoryOrderRequest; response: AdminCategoryList; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  activateCategory: { method: "POST"; request: null; response: AdminCategory; status: 200; query: {  }; path: { "categoryId": CategoryId; }; allowedStates: "authenticated"; };
  deactivateCategory: { method: "POST"; request: null; response: AdminCategory; status: 200; query: {  }; path: { "categoryId": CategoryId; }; allowedStates: "authenticated"; };
  searchAuditEvents: { method: "POST"; request: AuditSearchRequest; response: AuditEventPage; status: 200; query: {  }; path: {  }; allowedStates: "authenticated"; };
  getAuditEvent: { method: "GET"; request: null; response: AuditEventDetail; status: 200; query: {  }; path: { "eventId": AuditEventId; }; allowedStates: "authenticated"; };
  sendContactMessage: { method: "POST"; request: ContactMessageRequest; response: null; status: 202; query: {  }; path: {  }; allowedStates: "anonymous" | "mfa_required" | "mfa_enrollment_required" | "authenticated"; };
  listContactMessages: { method: "GET"; request: null; response: ContactMessagePage; status: 200; query: { "state"?: "open" | "answered" | "all"; "before"?: ContactMessageCursor; }; path: {  }; allowedStates: "authenticated"; };
  setContactMessageAnswered: { method: "POST"; request: ContactMessageAnsweredRequest; response: ContactMessage; status: 200; query: {  }; path: { "messageId": ContactMessageId; }; allowedStates: "authenticated"; };
  deleteContactMessage: { method: "POST"; request: null; response: null; status: 204; query: {  }; path: { "messageId": ContactMessageId; }; allowedStates: "authenticated"; };
}

export const siteAdminPaths = {
  listAdminCategories: "/admin/categories",
  createCategory: "/admin/categories",
  renameCategory: "/admin/categories/{categoryId}",
  setCategoryOrder: "/admin/category-order",
  activateCategory: "/admin/categories/{categoryId}/activate",
  deactivateCategory: "/admin/categories/{categoryId}/deactivate",
  searchAuditEvents: "/admin/audit/search",
  getAuditEvent: "/admin/audit/events/{eventId}",
  sendContactMessage: "/contact",
  listContactMessages: "/admin/contact-messages",
  setContactMessageAnswered: "/admin/contact-messages/{messageId}/answered",
  deleteContactMessage: "/admin/contact-messages/{messageId}/delete",
} as const;
