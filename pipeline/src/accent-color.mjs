const LANGUAGE_RGB = {
  rust: [222, 114, 71],
  kotlin: [169, 123, 255],
  typescript: [49, 120, 198],
  javascript: [241, 224, 90],
  python: [53, 114, 165],
  go: [0, 173, 216],
  "c++": [243, 75, 125],
  c: [120, 134, 150],
  "c#": [23, 134, 0],
  swift: [240, 81, 56],
  java: [176, 114, 25],
  dart: [0, 180, 171],
  zig: [236, 145, 92],
  shell: [137, 224, 81],
  ruby: [204, 52, 45],
  php: [119, 123, 180],
  vue: [65, 184, 131],
  svelte: [255, 62, 0],
  lua: [56, 108, 224],
  elixir: [110, 74, 126],
};

const DEFAULT_RGB = [59, 130, 246]; // #3B82F6

function rgbToHsl(r, g, b) {
  const rn = r / 255;
  const gn = g / 255;
  const bn = b / 255;
  const max = Math.max(rn, gn, bn);
  const min = Math.min(rn, gn, bn);
  const l = (max + min) / 2;
  if (max === min) return [0, 0, l];
  const d = max - min;
  const s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
  let h = 0;
  if (max === rn) h = (gn - bn) / d + (gn < bn ? 6 : 0);
  else if (max === gn) h = (bn - rn) / d + 2;
  else h = (rn - gn) / d + 4;
  return [h * 60, s, l];
}

export function computeAccentRgb(language, imagePixelsRgb = null) {
  if (imagePixelsRgb && imagePixelsRgb.length >= 3) {
    const buckets = new Map();
    const len = imagePixelsRgb.length - (imagePixelsRgb.length % 3);
    for (let i = 0; i < len; i += 3) {
      const r = imagePixelsRgb[i];
      const g = imagePixelsRgb[i + 1];
      const b = imagePixelsRgb[i + 2];
      const [h, s, l] = rgbToHsl(r, g, b);
      if (s < 0.18 || l < 0.12 || l > 0.88) continue;
      const weight = s * (1 - Math.abs(l - 0.52));
      const key = Math.floor(h / 30);
      const cur = buckets.get(key) || { r: 0, g: 0, b: 0, w: 0 };
      cur.r += r * weight;
      cur.g += g * weight;
      cur.b += b * weight;
      cur.w += weight;
      buckets.set(key, cur);
    }
    if (buckets.size > 0) {
      const best = [...buckets.values()].sort((a, b) => b.w - a.w)[0];
      return [
        Math.max(0, Math.min(255, Math.round(best.r / best.w))),
        Math.max(0, Math.min(255, Math.round(best.g / best.w))),
        Math.max(0, Math.min(255, Math.round(best.b / best.w))),
      ];
    }
  }
  const key = String(language || "").toLowerCase();
  return [...(LANGUAGE_RGB[key] || DEFAULT_RGB)];
}
