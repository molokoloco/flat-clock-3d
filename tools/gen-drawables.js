#!/usr/bin/env node
// Génère les VectorDrawables de l'horloge (cadran, aiguilles, aperçu, icône).
// Usage : node tools/gen-drawables.js
// Repère : viewport 220x220, centre (110,110), rayon du cadran R = 100.
// Les distances partent du centre ; une valeur négative dépasse de l'autre côté de l'axe.
'use strict';
const fs = require('fs');
const path = require('path');

const OUT = path.join(__dirname, '..', 'app', 'src', 'main', 'res', 'drawable');
const C = 110;
const SIZE_DP = 400; // AnalogClock réduit mais n'agrandit pas : grande taille intrinsèque.

const n = (v) => +v.toFixed(3);

// Point à la distance r du centre, à l'angle deg (0 = midi, sens horaire).
function pt(r, deg, cx = C, cy = C) {
  const a = (deg * Math.PI) / 180;
  return [n(cx + r * Math.sin(a)), n(cy - r * Math.cos(a))];
}

function seg(from, to, deg, cx, cy) {
  const [x1, y1] = pt(from, deg, cx, cy);
  const [x2, y2] = pt(to, deg, cx, cy);
  return `M${x1},${y1} L${x2},${y2}`;
}

// Graduations : 48 minutes, 8 heures, 4 cardinales = 60.
function ticks(scale = 1, cx = C, cy = C) {
  const minor = [], hour = [], major = [];
  for (let i = 0; i < 60; i++) {
    const deg = i * 6;
    if (i % 15 === 0) major.push(seg(80 * scale, 100 * scale, deg, cx, cy));
    else if (i % 5 === 0) hour.push(seg(84 * scale, 100 * scale, deg, cx, cy));
    else minor.push(seg(93 * scale, 100 * scale, deg, cx, cy));
  }
  return { minor, hour, major };
}

const strokePath = (d, color, width, cap = 'butt') =>
  `    <path\n        android:pathData="${d}"\n        android:strokeColor="${color}"\n` +
  `        android:strokeWidth="${width}"\n        android:strokeLineCap="${cap}" />`;

const circle = (r, color, cx = C, cy = C) =>
  `    <path\n        android:pathData="M${n(cx - r)},${cy} a${r},${r} 0 1,0 ${2 * r},0 a${r},${r} 0 1,0 ${-2 * r},0 Z"\n` +
  `        android:fillColor="${color}" />`;

function vector(body, { dp = SIZE_DP, vp = 220 } = {}) {
  return `<?xml version="1.0" encoding="utf-8"?>\n<!-- Généré par tools/gen-drawables.js : ne pas modifier à la main. -->\n` +
    `<vector xmlns:android="http://schemas.android.com/apk/res/android"\n` +
    `    android:width="${dp}dp"\n    android:height="${dp}dp"\n` +
    `    android:viewportWidth="${vp}"\n    android:viewportHeight="${vp}">\n${body}\n</vector>\n`;
}

// Aiguilles vers midi : de -back (sous l'axe) à +len (vers 12 h).
const HANDS = {
  hour: { back: 10, len: 54, width: 9, color: '@color/ink' },
  minute: { back: 12, len: 91, width: 5, color: '@color/ink' },
  second: { back: 18, len: 96, width: 2, color: '@color/accent' },
};
const handPath = (h) => `M${C},${C + h.back} L${C},${C - h.len}`;
const hub = () => [circle(8, '@color/accent'), circle(3, '@color/ground')].join('\n');

function dialBody() {
  const t = ticks();
  return [
    strokePath(t.minor.join(' '), '@color/minor', 2),
    strokePath(t.hour.join(' '), '@color/ink', 4),
    strokePath(t.major.join(' '), '@color/ink', 7),
  ].join('\n');
}

const rotated = (deg, inner) =>
  `    <group\n        android:pivotX="${C}"\n        android:pivotY="${C}"\n        android:rotation="${deg}">\n` +
  inner.replace(/^/gm, '    ') + `\n    </group>`;

function handsAt(h, m, s) {
  const sDeg = s * 6, mDeg = m * 6 + s * 0.1, hDeg = (h % 12) * 30 + m * 0.5;
  return [
    rotated(n(hDeg), strokePath(handPath(HANDS.hour), HANDS.hour.color, HANDS.hour.width, 'round')),
    rotated(n(mDeg), strokePath(handPath(HANDS.minute), HANDS.minute.color, HANDS.minute.width, 'round')),
    rotated(n(sDeg), strokePath(handPath(HANDS.second), HANDS.second.color, HANDS.second.width, 'round') + '\n' + hub()),
  ].join('\n');
}

const files = {
  'clock_dial.xml': vector(dialBody()),
  'clock_hand_hour.xml': vector(strokePath(handPath(HANDS.hour), HANDS.hour.color, HANDS.hour.width, 'round')),
  'clock_hand_minute.xml': vector(strokePath(handPath(HANDS.minute), HANDS.minute.color, HANDS.minute.width, 'round')),
  'clock_hand_second.xml': vector(strokePath(handPath(HANDS.second), HANDS.second.color, HANDS.second.width, 'round') + '\n' + hub()),
  // Aperçu statique (previewImage), pour les lanceurs qui ignorent previewLayout : 10:09:36.
  'widget_preview_image.xml': vector(
    `    <path\n        android:pathData="M24,0 H196 A24,24 0 0 1 220,24 V196 A24,24 0 0 1 196,220 H24 A24,24 0 0 1 0,196 V24 A24,24 0 0 1 24,0 Z"\n` +
    `        android:fillColor="@color/ground" />\n` + dialBody() + '\n' + handsAt(10, 9, 36),
    { dp: 180 },
  ),
  // Premier plan de l'icône adaptative : cadran réduit dans la zone sûre (rayon 33 sur 108).
  'ic_launcher_foreground.xml': (() => {
    const k = 0.3, cx = 54, cy = 54;
    const major = [], hour = [];
    for (let i = 0; i < 12; i++) {
      (i % 3 === 0 ? major : hour).push(seg((i % 3 === 0 ? 80 : 86) * k, 100 * k, i * 30, cx, cy));
    }
    const hand = (deg, len, back, w, color) =>
      `    <group\n        android:pivotX="${cx}"\n        android:pivotY="${cy}"\n        android:rotation="${deg}">\n` +
      `    ` + strokePath(`M${cx},${n(cy + back * k)} L${cx},${n(cy - len * k)}`, color, n(w * k * 1.4), 'round').replace(/\n/g, '\n    ') +
      `\n    </group>`;
    return vector([
      strokePath(hour.join(' '), '@color/ink', n(4 * k * 1.4)),
      strokePath(major.join(' '), '@color/ink', n(7 * k * 1.4)),
      hand(304.5, 54, 10, 9, '@color/ink'),
      hand(54, 91, 12, 5, '@color/ink'),
      hand(216, 96, 18, 2.4, '@color/accent'),
      circle(n(8 * k * 1.3), '@color/accent', cx, cy),
    ].join('\n'), { dp: 108, vp: 108 });
  })(),
};

fs.mkdirSync(OUT, { recursive: true });
for (const [name, xml] of Object.entries(files)) {
  fs.writeFileSync(path.join(OUT, name), xml, 'utf8');
}
const t = ticks();
console.log(`graduations : ${t.minor.length} minutes + ${t.hour.length} heures + ${t.major.length} cardinales = ${t.minor.length + t.hour.length + t.major.length}`);
console.log(`écrit : ${Object.keys(files).join(', ')}`);
