export const VALID_SIZES = new Set(['small', 'medium', 'large', 'xl']);
export const MAX_EXTRACTED_TEXT_CHARS = 1_000_000;

export const VALID_FONTS = new Set([
  'editorial', 'literary', 'print', 'humanist', 'grotesk', 'mono',
  'serif', 'sans', 'system'
]);

export const VALID_THEMES = new Set([
  'linen', 'atelier', 'vellum', 'broadsheet', 'botanical', 'saffron', 'porcelain', 'wisteria', 'draft', 'inkwell',
  'ember', 'obsidian', 'espresso', 'abyss', 'canopy', 'velvet', 'terminal', 'fjord', 'mulberry', 'beacon'
]);

const EDITORIAL_STACK = 'Georgia, "Iowan Old Style", "Palatino Linotype", "Book Antiqua", Palatino, serif';
const LITERARY_STACK = 'Charter, "Bitstream Charter", "Sitka Text", Cambria, "Times New Roman", serif';
const PRINT_STACK = '"Times New Roman", Times, "Liberation Serif", Georgia, serif';
const HUMANIST_STACK = '"Optima", "Candara", "Noto Sans", system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif';
const GROTESK_STACK = 'system-ui, -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, "Helvetica Neue", Arial, sans-serif';
const MONO_STACK = 'ui-monospace, "Cascadia Code", "Fira Code", "SFMono-Regular", Menlo, Consolas, monospace';

export const fontMap = {
  editorial: { family: EDITORIAL_STACK, weight: 600, url: null },
  literary: { family: LITERARY_STACK, weight: 600, url: null },
  print: { family: PRINT_STACK, weight: 700, url: null },
  humanist: { family: HUMANIST_STACK, weight: 600, url: null },
  grotesk: { family: GROTESK_STACK, weight: 700, url: null },
  mono: { family: MONO_STACK, weight: 600, url: null },
  // Generic aliases
  serif: { family: LITERARY_STACK, weight: 600, url: null },
  sans: { family: GROTESK_STACK, weight: 600, url: null },
  system: { family: GROTESK_STACK, weight: 600, url: null }
};

export const DEFAULT_TYPOGRAPHY = {
  size: 'medium',
  lineHeight: 1.8,
  letterSpacing: -0.01,
  margin: 24,
  maxWidth: 680
};

export const lightPresets = [
  {
    name: 'Linen',
    theme: 'linen',
    font: 'editorial',
    fontLabel: 'Editorial Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#faf6ef', ink: '#261e18', accent: '#a23b26' },
    desc: 'Warm linen book · Serif'
  },
  {
    name: 'Atelier',
    theme: 'atelier',
    font: 'grotesk',
    fontLabel: 'Modern Sans',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#fcfcfc', ink: '#161618', accent: '#1c1c20' },
    desc: 'Crisp studio white · Sans'
  },
  {
    name: 'Vellum',
    theme: 'vellum',
    font: 'literary',
    fontLabel: 'Literary Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#f4ead5', ink: '#3a2a1a', accent: '#924c14' },
    desc: 'Rich sepia paperback · Serif'
  },
  {
    name: 'Broadsheet',
    theme: 'broadsheet',
    font: 'print',
    fontLabel: 'Print Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#f1eee5', ink: '#1d1d1b', accent: '#8f1d1d' },
    desc: 'Sharp classic print · Times'
  },
  {
    name: 'Botanical',
    theme: 'botanical',
    font: 'humanist',
    fontLabel: 'Humanist Sans',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#eef3ec', ink: '#1a2b20', accent: '#266141' },
    desc: 'Calm sage study · Humanist'
  },
  {
    name: 'Saffron',
    theme: 'saffron',
    font: 'editorial',
    fontLabel: 'Editorial Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#fff9e8', ink: '#382208', accent: '#b35409' },
    desc: 'Sunlit golden paper · Serif'
  },
  {
    name: 'Porcelain',
    theme: 'porcelain',
    font: 'humanist',
    fontLabel: 'Humanist Sans',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#f4f7fb', ink: '#142336', accent: '#1d5fa8' },
    desc: 'Cool daylight clarity · Sans'
  },
  {
    name: 'Wisteria',
    theme: 'wisteria',
    font: 'literary',
    fontLabel: 'Literary Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#f7f2fc', ink: '#2a1b3d', accent: '#6d38b8' },
    desc: 'Soft lilac prose · Serif'
  },
  {
    name: 'Draft',
    theme: 'draft',
    font: 'mono',
    fontLabel: 'Monospace',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#f8f9fa', ink: '#1e242b', accent: '#0d60b8' },
    desc: 'Clean technical notes · Mono'
  },
  {
    name: 'Inkwell',
    theme: 'inkwell',
    font: 'grotesk',
    fontLabel: 'Modern Sans',
    color: 'high',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#ffffff', ink: '#000000', accent: '#000000' },
    desc: 'High-contrast crisp · Sans'
  }
];

export const darkPresets = [
  {
    name: 'Ember',
    theme: 'ember',
    font: 'editorial',
    fontLabel: 'Editorial Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#191614', ink: '#f0e7db', accent: '#d96b43' },
    desc: 'Warm charcoal & ember · Serif'
  },
  {
    name: 'Obsidian',
    theme: 'obsidian',
    font: 'grotesk',
    fontLabel: 'Modern Sans',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#050506', ink: '#e6e6eb', accent: '#f07167' },
    desc: 'Pure OLED midnight · Sans'
  },
  {
    name: 'Espresso',
    theme: 'espresso',
    font: 'literary',
    fontLabel: 'Literary Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#1d1713', ink: '#efe3d2', accent: '#e0a458' },
    desc: 'Dark roast bookroom · Serif'
  },
  {
    name: 'Abyss',
    theme: 'abyss',
    font: 'humanist',
    fontLabel: 'Humanist Sans',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#0c1624', ink: '#e2ecf7', accent: '#56b4f5' },
    desc: 'Deep ocean navy · Humanist'
  },
  {
    name: 'Canopy',
    theme: 'canopy',
    font: 'editorial',
    fontLabel: 'Editorial Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#131e17', ink: '#e1ece2', accent: '#76c48a' },
    desc: 'Quiet moss forest · Serif'
  },
  {
    name: 'Velvet',
    theme: 'velvet',
    font: 'literary',
    fontLabel: 'Literary Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#151221', ink: '#eae4f7', accent: '#b794f4' },
    desc: 'Deep indigo dusk · Serif'
  },
  {
    name: 'Terminal',
    theme: 'terminal',
    font: 'mono',
    fontLabel: 'Monospace',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#111418', ink: '#dce4ee', accent: '#5cd68d' },
    desc: 'Crisp phosphor code · Mono'
  },
  {
    name: 'Fjord',
    theme: 'fjord',
    font: 'humanist',
    fontLabel: 'Humanist Sans',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#1f2630', ink: '#e3eaf2', accent: '#82c7d9' },
    desc: 'Cool arctic slate · Sans'
  },
  {
    name: 'Mulberry',
    theme: 'mulberry',
    font: 'editorial',
    fontLabel: 'Editorial Serif',
    color: 'default',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#1e141b', ink: '#f4e6ef', accent: '#f29cb8' },
    desc: 'Cozy plum evening · Serif'
  },
  {
    name: 'Beacon',
    theme: 'beacon',
    font: 'grotesk',
    fontLabel: 'Modern Sans',
    color: 'high',
    ...DEFAULT_TYPOGRAPHY,
    swatch: { bg: '#0e0e10', ink: '#ffffff', accent: '#facc15' },
    desc: 'High-contrast night · Sans'
  }
];

export const textColorMap = {
  light: { default: null, soft: '#57534e', warm: '#4a2c14', cool: '#1e3a5f', high: '#000000' },
  dark: { default: null, soft: '#c8c2b8', warm: '#f6e7cb', cool: '#d7e8fb', high: '#ffffff' }
};

export const STATE_IDLE = 'idle';
export const STATE_PLAYING = 'playing';
export const STATE_PAUSED = 'paused';
export const CHUNK_TARGET = 190;
export const WORDS_PER_MIN = 180;
export const BOUNDARY_FALLBACK_MS = 100;
export const VOICE_POLL_MS = 250;
export const VOICE_POLL_TIMEOUT = 5000;
export const KEEP_ALIVE_MS = 10000;
export const PAGEHIDE_CANCEL_TIMEOUT = 15000;
export const SPEED_STEPS = [0.8, 1.0, 1.2, 1.5, 1.8, 2.0];
