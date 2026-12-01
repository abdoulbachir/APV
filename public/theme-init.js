// Apply the saved preference before the first paint. Light is the default.
// (Emailed links carry their token in the fragment; the application reads and removes it as it
// starts, see src/identity/link-token.ts. This script leaves the address alone.)
try { document.documentElement.dataset.theme = localStorage.getItem("apv-theme") === "dark" ? "dark" : "light"; }
catch { document.documentElement.dataset.theme = "light"; }
