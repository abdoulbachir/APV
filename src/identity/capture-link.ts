// Imported first by main.tsx: modules run in import order, so the token of an emailed link leaves
// the address bar before the router module reads the location (email.md 14).
import { captureLinkToken } from './link-token';
captureLinkToken();
