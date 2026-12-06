import renewalFallback from './hope-window.svg';
import homeFallback from './new-home.svg';

export type CaseArtwork = 'renewal' | 'home';

// Optional local photographic assets. Keep the symbolic vector fallbacks so the
// sample remains buildable while its generated imagery is being added.
const images = import.meta.glob<string>('./*.webp', { eager: true, query: '?url', import: 'default' });
const photograph = {
  renewal: images['./hope-window.webp'],
  home: images['./new-home.webp'],
};

export function artworkSource(artwork: CaseArtwork) {
  const generated = photograph[artwork];
  return {
    url: generated || (artwork === 'home' ? homeFallback : renewalFallback),
    generated: !!generated,
  };
}

// Fixture-specific imagery is separate from the UI and applies only in mock mode.
const sampleArtwork: Readonly<Record<string, CaseArtwork>> = { 'HELP-014': 'home' };
// A case's illustration is chosen by its category (contract/site-administration.md 2.2): the six first
// categories keep theirs, and any other category, one added on /admin/categories included, uses that
// of `other`. Today the six share one illustration.
const byCategory: Readonly<Record<string, CaseArtwork>> = {
  education: 'renewal', medical: 'renewal', housing: 'renewal', family: 'renewal', emergency: 'renewal', other: 'renewal',
};
export function getCaseArtwork(code: string, category?: string): CaseArtwork {
  const sample = import.meta.env.VITE_API_MODE === 'mock' ? sampleArtwork[code] : undefined;
  return sample ?? (category !== undefined && Object.hasOwn(byCategory, category) ? byCategory[category]! : byCategory.other!);
}
