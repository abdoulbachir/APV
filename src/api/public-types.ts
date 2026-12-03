// Application conveniences around the generated contract; no hand-written response DTOs.
import type { CasePage, PublicReadOperations } from './generated/public-api';
export type { Locale, Xof, PublicCaseStatus, LedgerKind, Category, Site, Stats, Case, CaseFinancials, CasePhoto, CaseUpdate, PublicDonor, LedgerEntry, CaseDetail } from './generated/public-api';
/** Contract 0.11.0 renamed Cents to Xof (whole F CFA). Kept until the frontend's currency work (milestone 6 build) replaces it. */
export type Cents = import('./generated/public-api').Xof;
export type Page<T> = Omit<CasePage,'items'> & {items:T[]};
export type CaseQuery = PublicReadOperations['listCases']['query'];
export type PageQuery = PublicReadOperations['listCaseUpdates']['query'];
export type Sort = NonNullable<CaseQuery['sort']>;
