const AVATAR_PALETTE = [
  '#6C3DE8', // indigo
  '#00A878', // teal
  '#E84393', // pink
  '#FF8C42', // orange
  '#3D9BE9', // sky blue
  '#B23A48', // crimson
  '#4CAF50', // green
  '#9C27B0', // purple
];

function javaStringHashCode(str: string): number {
  let hash = 0;
  for (let i = 0; i < str.length; i++) {
    hash = (Math.imul(31, hash) + str.charCodeAt(i)) | 0;
  }
  return hash;
}

export function avatarColorFor(name: string): string {
  const idx = (javaStringHashCode(name) & 0x7fffffff) % AVATAR_PALETTE.length;
  return AVATAR_PALETTE[idx];
}

function hexToRgb(hex: string): [number, number, number] {
  const clean = hex.replace('#', '');
  const num = parseInt(clean, 16);
  return [(num >> 16) & 255, (num >> 8) & 255, num & 255];
}

function mixColors(hexA: string, hexB: string, ratio: number): string {
  const [r1, g1, b1] = hexToRgb(hexA);
  const [r2, g2, b2] = hexToRgb(hexB);
  const r = Math.round(r1 + (r2 - r1) * ratio);
  const g = Math.round(g1 + (g2 - g1) * ratio);
  const b = Math.round(b1 + (b2 - b1) * ratio);
  return `rgb(${r}, ${g}, ${b})`;
}

export function avatarNameColor(name: string, isDark: boolean): string {
  const base = avatarColorFor(name);
  return isDark ? mixColors(base, '#FFFFFF', 0.55) : mixColors(base, '#000000', 0.55);
}

export function initialFor(name: string): string {
  const trimmed = name.trim();
  return trimmed ? trimmed.slice(0, 1).toUpperCase() : '?';
}
