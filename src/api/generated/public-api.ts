// Generated from contract/openapi.yaml (v0.13.2). Do not edit.
// Run: cd contract && npm run generate:types
// Runtime constraints (patterns, numeric bounds, etc.) are enforced by contract tests.

export type DonationReference = string;
export type PaidDate = string;
export type DonationAmount = number;
export type LocalizedText = { "en": string; "fr": string; };
export type PaymentDetailsId = string;
export type RecipientField = { "labels": LocalizedText; "value": string; "format": "text" | "link"; };
export type PaymentMethodId = string;
export type PaymentMethod = { "currency"?: ForeignCurrency; "id": PaymentMethodId; "labels": LocalizedText; "position": number; "detailsId": PaymentDetailsId; "instructions": LocalizedText; "recipient": Array<RecipientField>; };
export type PaymentMethodList = { "methods": Array<PaymentMethod>; };
export type DonationState = "reported" | "confirmed" | "rejected";
export type PictureDescription = { "text": string; "language": Locale; };
export type TeamMemberName = string;
export type TeamMemberTitle = { "en": string; "fr": string; };
export type TeamMemberBio = { "en": string; "fr": string; };
export type TeamPhotoAlt = { "en": string; "fr": string; };
export type TeamMemberPhoto = { "url": MediaPath; "width": number; "height": number; "alt": TeamPhotoAlt; };
export type TeamMember = { "name": TeamMemberName; "title": TeamMemberTitle; "bio": TeamMemberBio | null; "photo": TeamMemberPhoto | null; };
export type TeamMemberList = { "members": Array<TeamMember>; };
export type MovementXof = number;
export type Xof = number;
export type SignedXof = number;
export type GiftTotal = number;
export type ForeignCurrency = "USD" | "EUR";
export type CurrencyCode = "XOF" | "USD" | "EUR";
export type ExchangeRate = string;
export type Currency = { "code": CurrencyCode; "minorUnit": 0 | 2; "xofPerUnit": ExchangeRate | null; "setAt": Timestamp | null; };
export type CurrencyList = { "kept": "XOF"; "currencies": Array<Currency>; };
export type GiftPayment = { "amount": DonationAmount; "currency": ForeignCurrency; };
export type Timestamp = string;
export type Locale = "en" | "fr";
export type MediaPath = string;
export type CategoryId = string;
export type Category = { "id": CategoryId; "labels": { "en": string; "fr": string; }; "position": number; "active": boolean; };
export type CaseKind = "case" | "fund";
export type PublicCaseStatus = "active" | "funded" | "delivered" | "closed";
export type ErrorCode = "validation_error" | "case_not_found" | "not_found" | "rate_limited" | "internal_error" | "unavailable" | "unauthenticated" | "mfa_required" | "mfa_enrollment_required" | "invalid_credentials" | "mfa_code_invalid" | "credential_invalid" | "forbidden" | "csrf_invalid" | "method_not_allowed" | "unsupported_media_type" | "payload_too_large" | "already_signed_in" | "registration_closed" | "case_not_accepting" | "payment_details_changed" | "idempotency_key_reused" | "reporting_paused" | "evidence_token_invalid" | "evidence_invalid" | "evidence_not_found" | "donation_not_found" | "donation_state_conflict" | "duplicate_payment_reference" | "correction_exceeds_remaining" | "reentry_not_allowed" | "platform_limit_reached" | "team_member_not_found" | "team_photo_not_found" | "team_photo_invalid" | "team_state_conflict" | "team_attestation_required" | "team_member_incomplete" | "team_limit_reached" | "donation_already_linked" | "picture_not_found" | "picture_invalid" | "email_unavailable" | "case_state_conflict" | "case_incomplete" | "case_consent_missing" | "case_photo_not_found" | "case_photo_invalid" | "case_photo_limit" | "case_update_not_found" | "case_update_locked" | "money_exceeds_available" | "currency_not_found" | "exchange_rate_missing" | "exchange_rate_changed" | "disbursement_not_found" | "transfer_not_found" | "proof_invalid" | "proof_not_found" | "payment_method_not_found" | "payment_method_exists" | "payment_method_state_conflict" | "payment_method_currency_fixed" | "payment_details_stale" | "payment_details_missing" | "staff_not_found" | "staff_state_conflict" | "staff_operator_only" | "account_exists" | "category_not_found" | "category_exists" | "category_label_taken" | "category_state_conflict" | "category_last_active" | "category_limit_reached" | "audit_event_not_found" | "contact_message_not_found" | "contact_message_state_conflict" | "contact_paused";
export type Error = { "error": { "code": ErrorCode; "message": string; "fields"?: Array<{ "name": string; "code": "required" | "invalid_type" | "invalid_value" | "out_of_range" | "too_long" | "too_short" | "invalid_format" | "unknown_field" | "compromised" | "same_as_current" | "card_number" | "tracking_code"; }>; "requestId"?: string; }; };
export type Site = { "timezone": string; "currency": "XOF"; "locales": Array<Locale>; "defaultLocale": Locale; "categories": Array<Category>; "fundCode": "FUND"; "pagination": { "defaultPageSize": number; "maxPageSize": number; }; };
export type Stats = { "received": Xof; "delivered": Xof; "available": SignedXof; "peopleHelped": number; "asOf": Timestamp; };
export type Case = { "code": string; "kind": CaseKind; "status": PublicCaseStatus; "acceptingDonations": boolean; "category": CategoryId | null; "featuredRank": number | null; "title": string; "titleLanguage": Locale; "publicName": string; "summary"?: string; "summaryLanguage"?: Locale; "story": string; "storyLanguage": Locale; "photoUrl": MediaPath | null; "photoThumbnailUrl": MediaPath | null; "photoAlt": string | null; "photoAltLanguage": Locale | null; "goal": MovementXof | null; "received": SignedXof; "delivered": Xof; "deadline": string | null; "deadlineTimezone": string | null; "deadlineEndsAt": Timestamp | null; "createdAt": Timestamp; };
export type CaseFinancials = { "externalDonations": Xof; "transfersIn": Xof; "transfersOut": Xof; "allocated": SignedXof; "delivered": Xof; "available": SignedXof; "hasShortfall": boolean; };
export type CasePhoto = { "id": string; "url": MediaPath; "thumbnailUrl": MediaPath; "alt": string; "altLanguage": Locale; "position": number; };
export type CaseUpdate = { "id": string; "caseCode": string; "text": string; "textLanguage": Locale; "photoUrl": MediaPath | null; "photoAlt": string | null; "photoAltLanguage": Locale | null; "date": Timestamp; "author": string; "authorAvatarUrl": MediaPath | null; };
export type PublicDonor = { "id": string; "name": string | null; "amount": MovementXof; "date": Timestamp; "avatarUrl": MediaPath | null; "avatarAlt"?: string; "avatarAltLanguage"?: Locale; };
export type LedgerKind = "donation" | "donation_reversal" | "refund" | "transfer_in" | "transfer_out" | "transfer_in_reversal" | "transfer_out_reversal" | "disbursement" | "disbursement_reversal";
export type LedgerEntry = { "paid"?: GiftPayment; "rate"?: ExchangeRate; "id": string; "kind": LedgerKind; "amount": MovementXof; "allocatedDelta": SignedXof; "deliveredDelta": SignedXof; "date": Timestamp; "label": string; "corrects": string | null; "correctedBy": Array<string>; "correctedAmount": Xof; "netAmount": Xof; "counterpartCaseCode": string | null; "reason"?: string; "reasonLanguage"?: Locale; };
export type HistoryCounts = { "updates": number; "donors": number; "ledger": number; "photos": number; };
export type CaseDetail = { "case": Case; "financials": CaseFinancials; "photos": Array<CasePhoto>; "updates": Array<CaseUpdate>; "donors": Array<PublicDonor>; "ledger": Array<LedgerEntry>; "counts": HistoryCounts; "asOf": Timestamp; };
export type CasePage = { "items": Array<Case>; "page": PageNumber; "pageSize": PageSizeValue; "totalItems": TotalItems; "totalPages": TotalPages; };
export type CaseUpdatePage = { "items": Array<CaseUpdate>; "page": PageNumber; "pageSize": PageSizeValue; "totalItems": TotalItems; "totalPages": TotalPages; };
export type RecentDonor = { "id": string; "name": string | null; "caseCode": string; "caseTitle": string; "date": Timestamp; };
export type RecentDonorList = { "items": Array<RecentDonor>; };
export type PublicDonorPage = { "items": Array<PublicDonor>; "page": PageNumber; "pageSize": PageSizeValue; "totalItems": TotalItems; "totalPages": TotalPages; };
export type LedgerEntryPage = { "items": Array<LedgerEntry>; "page": PageNumber; "pageSize": PageSizeValue; "totalItems": TotalItems; "totalPages": TotalPages; };
export type PageNumber = number;
export type PageSizeValue = number;
export type TotalItems = number;
export type TotalPages = number;
export type CaseTitleText = string;
export type CaseSummaryText = string;
export type CaseStoryText = string;
export type CasePictureAltText = string;
export type CaseUpdateText = string;
export type CaseTitles = { "en": CaseTitleText | null; "fr": CaseTitleText | null; };
export type CaseSummaries = { "en": CaseSummaryText | null; "fr": CaseSummaryText | null; };
export type CaseStories = { "en": CaseStoryText | null; "fr": CaseStoryText | null; };
export type CasePictureAlt = { "en": CasePictureAltText | null; "fr": CasePictureAltText | null; };
export type CasePictureAltBoth = { "en": CasePictureAltText; "fr": CasePictureAltText; };
export type CaseUpdateTexts = { "en": CaseUpdateText | null; "fr": CaseUpdateText | null; };
export type FundTextTitle = { "en": CaseTitleText; "fr": CaseTitleText; };
export type FundTextSummary = { "en": CaseSummaryText; "fr": CaseSummaryText; };
export type FundTextStory = { "en": CaseStoryText; "fr": CaseStoryText; };
export type TransferReasonText = string;
export type TransferReasons = { "en": TransferReasonText | null; "fr": TransferReasonText | null; };
export type PaymentMethodName = string;
export type PaymentMethodNames = { "en": PaymentMethodName; "fr": PaymentMethodName; };
export type PaymentInstructions = { "en": string; "fr": string; };
export type RecipientLabel = { "en": string; "fr": string; };
export type StaffLinkPurpose = "activation" | "password_reset" | "staff_recovery";
export type CategoryNames = { "en": string; "fr": string; };

export interface PublicReadOperations {
  getSite: { response: Site; query: {  }; path: {  }; };
  getStats: { response: Stats; query: {  }; path: {  }; };
  listCases: { response: CasePage; query: { "status"?: "active" | "completed"; "q"?: string; "category"?: CategoryId; "sort"?: "newest" | "deadline" | "closest" | "least" | "featured"; "page"?: number; "pageSize"?: number; }; path: {  }; };
  getCase: { response: CaseDetail; query: {  }; path: { "code": string; }; };
  listCaseUpdates: { response: CaseUpdatePage; query: { "page"?: number; "pageSize"?: number; }; path: { "code": string; }; };
  listCaseDonors: { response: PublicDonorPage; query: { "page"?: number; "pageSize"?: number; }; path: { "code": string; }; };
  listCaseLedger: { response: LedgerEntryPage; query: { "page"?: number; "pageSize"?: number; }; path: { "code": string; }; };
  listRecentDonors: { response: RecentDonorList; query: { "limit"?: number; }; path: {  }; };
  listTeamMembers: { response: TeamMemberList; query: {  }; path: {  }; };
}

export const publicReadPaths = {
  getSite: "/site",
  getStats: "/stats",
  listCases: "/cases",
  getCase: "/cases/{code}",
  listCaseUpdates: "/cases/{code}/updates",
  listCaseDonors: "/cases/{code}/donors",
  listCaseLedger: "/cases/{code}/ledger",
  listRecentDonors: "/donors/recent",
  listTeamMembers: "/team",
} as const;
