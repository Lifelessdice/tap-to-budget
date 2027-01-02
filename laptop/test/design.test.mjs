import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';

const android = readFileSync(new URL('../../android/app/src/main/kotlin/app/taptobudget/MainActivity.kt', import.meta.url), 'utf8');
const stylesheet = readFileSync(new URL('../public/style.css', import.meta.url), 'utf8');
const root = stylesheet.match(/^\s*:root\s*\{([^}]*)\}/)?.[1];
const darkRoot = stylesheet.match(/@media\s*\(\s*prefers-color-scheme\s*:\s*dark\s*\)\s*\{\s*:root\s*\{([^}]*)\}/)?.[1];

const tokens = {
  canvas: 'canvasColor',
  surface: 'surface',
  raised: 'raised',
  line: 'border',
  ink: 'ink',
  muted: 'muted',
  accent: 'accent',
  hero: 'forest',
  lime: 'lime',
};

function luminance(hex) {
  const channels = hex.match(/../g).map((pair) => {
    const value = Number.parseInt(pair, 16) / 255;
    return value <= 0.04045 ? value / 12.92 : ((value + 0.055) / 1.055) ** 2.4;
  });
  return 0.2126 * channels[0] + 0.7152 * channels[1] + 0.0722 * channels[2];
}

for (const [theme, block, androidIndex] of [['light', root, 1], ['dark', darkRoot, 2]]) {
  test(`${theme} semantic tokens match Android and meet text contrast`, () => {
    assert.ok(block, `Missing ${theme} CSS token block`);
    const colors = {};
    for (const [cssName, androidName] of Object.entries(tokens)) {
      const css = block.match(new RegExp(`--${cssName}\\s*:\\s*#([a-f0-9]{6}|[a-f0-9]{3})\\s*;`, 'i'))?.[1].toLowerCase();
      const kotlin = android.match(new RegExp(`private val ${androidName}\\s+get\\(\\)\\s*=\\s*tone\\(0xFF([a-f0-9]{6}),\\s*0xFF([a-f0-9]{6})\\)`, 'i'));
      assert.ok(css, `Missing CSS --${cssName}`);
      assert.ok(kotlin, `Missing Android ${androidName} tones`);
      colors[cssName] = css.length === 3 ? css.replace(/./g, '$&$&') : css;
      assert.equal(colors[cssName], kotlin[androidIndex].toLowerCase(), `CSS --${cssName} differs from Android ${androidName}`);
    }

    const onLime = android.match(/private val onLime\s*=\s*0xFF([a-f0-9]{6})/i)?.[1];
    assert.ok(onLime, 'Missing Android onLime color');
    const pairs = [
      ['ink on surface', colors.ink, colors.surface],
      ['ink on canvas', colors.ink, colors.canvas],
      ['muted on surface', colors.muted, colors.surface],
      ['white on hero', 'ffffff', colors.hero],
      ['dark ink on lime', onLime, colors.lime],
      ['accent on surface', colors.accent, colors.surface],
    ];
    for (const [name, foreground, background] of pairs) {
      const lightness = [luminance(foreground), luminance(background)];
      const ratio = (Math.max(...lightness) + 0.05) / (Math.min(...lightness) + 0.05);
      assert.ok(ratio >= 4.5, `${name} has ${ratio.toFixed(2)}:1 contrast`);
    }
  });
}
