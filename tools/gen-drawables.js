#!/usr/bin/env node
// Génère le premier plan de l'icône (VectorDrawable). Cadran et aiguilles de l'Horloge de précision : retirés en 3.4.
// Usage : node tools/gen-drawables.js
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

const files = {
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
console.log(`écrit : ${Object.keys(files).join(', ')}`);
