#!/usr/bin/env node
// Resona – wählbare App-Icons (iPad + Android).
//
// Erzeugt aus einer Liste von Varianten:
//   design/app-icons/svg/<id>.svg          – Quelle (auch für Android, ResonaIcons/svg)
//   design/app-icons/metadata.json         – Android-Katalog (Format von GenerateIconPackTask)
//   design/app-icons/vorschau.png          – Übersicht aller Icons
//   Trop/Assets.xcassets/AppIcon-<Name>.appiconset + Vorschaubild AppIconPreview-<Name>.imageset
//   Trop/Settings/AppIconCatalog.generated.swift
//
// Aufruf (im Repo-Wurzelordner): node scripts/app-icons/generate.js
// Rendern über das vorinstallierte Playwright-Chromium. Danach Alpha entfernen (iOS-Icons müssen deckend sein):
//   python3 -c "from PIL import Image;import glob;[Image.open(f).convert('RGB').save(f) for f in glob.glob('Trop/Assets.xcassets/AppIcon-*.appiconset/icon.png')]"

const fs = require('fs');
const path = require('path');
const { chromium } = require('playwright');

const root = path.resolve(__dirname, '..', '..');
const designDir = path.join(root, 'design', 'app-icons');
const svgDir = path.join(designDir, 'svg');
const assetsDir = path.join(root, 'Trop', 'Assets.xcassets');

// ---------- Bausteine ----------

const S = 1024;

function bg(id, g) {
  // g: { type: 'radial'|'linear', stops: [[offset, color], ...] }
  const stops = g.stops.map(([o, c]) => `<stop offset="${o}" stop-color="${c}"/>`).join('');
  const def = g.type === 'radial'
    ? `<radialGradient id="bg-${id}" cx="0.3" cy="0.22" r="1.05" fx="0.3" fy="0.22">${stops}</radialGradient>`
    : `<linearGradient id="bg-${id}" x1="0" y1="0" x2="1" y2="1">${stops}</linearGradient>`;
  return { def, rect: `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>` };
}

// Resona-Logo: Punkt + drei Schallbögen (wie AppIcon.png).
function arc(r, deg) {
  const cx = 372, cy = 512, a = (deg * Math.PI) / 180;
  const x = cx + r * Math.cos(a), y1 = cy - r * Math.sin(a), y2 = cy + r * Math.sin(a);
  return `M${x.toFixed(1)},${y1.toFixed(1)} A${r},${r} 0 0 1 ${x.toFixed(1)},${y2.toFixed(1)}`;
}

function logo(id, v) {
  const b = bg(id, v.bg);
  const [a1, a2, a3] = v.arcs;
  const dot = Array.isArray(v.dot)
    ? `<linearGradient id="dot-${id}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="${v.dot[0]}"/><stop offset="1" stop-color="${v.dot[1]}"/></linearGradient>`
    : '';
  const dotFill = Array.isArray(v.dot) ? `url(#dot-${id})` : v.dot;
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${S} ${S}" width="${S}" height="${S}">
<defs>${b.def}${dot}</defs>
${b.rect}
<circle cx="372" cy="512" r="122" fill="${dotFill}"/>
<g fill="none" stroke-linecap="round" stroke-width="56">
<path d="${arc(219, 58)}" stroke="${a1}"/>
<path d="${arc(320, 50.5)}" stroke="${a2}"/>
<path d="${arc(419, 42.5)}" stroke="${a3}"/>
</g>
</svg>
`;
}

// Einzelne Achtelnote.
function eighth(fill) {
  return `<g fill="${fill}">
<ellipse cx="0" cy="0" rx="128" ry="92" transform="translate(452 708) rotate(-24)"/>
<rect x="526" y="230" width="52" height="470" rx="6"/>
<path d="M552,230 C566,322 650,352 708,420 C770,492 760,584 704,664 C724,586 712,520 664,482 C626,452 590,440 552,436 Z"/>
</g>`;
}

// Zwei verbundene Achtelnoten.
function beamed(fill) {
  return `<g fill="${fill}">
<ellipse cx="0" cy="0" rx="112" ry="82" transform="translate(352 738) rotate(-24)"/>
<ellipse cx="0" cy="0" rx="112" ry="82" transform="translate(694 666) rotate(-24)"/>
<rect x="414" y="300" width="48" height="430" rx="6"/>
<rect x="756" y="228" width="48" height="430" rx="6"/>
<path d="M414,300 L804,228 L804,338 L414,410 Z"/>
</g>`;
}

function note(id, v) {
  const b = bg(id, v.bg);
  let fillDef = '';
  let fill = v.fill;
  if (Array.isArray(v.fill)) {
    const stops = v.fill.map(([o, c]) => `<stop offset="${o}" stop-color="${c}"/>`).join('');
    fillDef = `<linearGradient id="fg-${id}" x1="0" y1="0" x2="1" y2="1">${stops}</linearGradient>`;
    fill = `url(#fg-${id})`;
  }
  const glyph = v.shape === 'beamed' ? beamed(fill) : eighth(fill);
  const disc = v.disc ? `<circle cx="512" cy="512" r="360" fill="${v.disc}"/>` : '';
  // In der Scheibe etwas kleiner, damit die Note nicht über den Rand ragt.
  const g = v.disc ? `<g transform="translate(512 512) scale(0.82) translate(-542 -510)">${glyph}</g>` : glyph;
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${S} ${S}" width="${S}" height="${S}">
<defs>${b.def}${fillDef}</defs>
${b.rect}
${disc}
${g}
</svg>
`;
}

// ---------- Themen (Ideen aus dem ArchiveTune Icon Pack, im Resona-/Noten-Stil neu gezeichnet) ----------

const svgWrap = (defs, body) => `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${S} ${S}" width="${S}" height="${S}">
<defs>${defs}</defs>
${body}
</svg>
`;

function logoBody(dot, a1, a2, a3, strokeWidth = 56) {
  return `<circle cx="372" cy="512" r="122" fill="${dot}"/>
<g fill="none" stroke-linecap="round" stroke-width="${strokeWidth}">
<path d="${arc(219, 58)}" stroke="${a1}"/>
<path d="${arc(320, 50.5)}" stroke="${a2}"/>
<path d="${arc(419, 42.5)}" stroke="${a3}"/>
</g>`;
}

function blossom(cx, cy, r, fill, rot = 0) {
  const petals = [0, 72, 144, 216, 288].map((a) =>
    `<ellipse cx="0" cy="${-r * 0.55}" rx="${r * 0.36}" ry="${r * 0.55}" transform="rotate(${a})"/>`).join('');
  return `<g transform="translate(${cx} ${cy}) rotate(${rot})" fill="${fill}">${petals}<circle cx="0" cy="0" r="${r * 0.18}" fill="#FFF3F7"/></g>`;
}

function snowflake(cx, cy, r, color) {
  const arms = [0, 60, 120].map((a) => `<path d="M0,${-r} L0,${r}" transform="rotate(${a})"/>`).join('');
  return `<g transform="translate(${cx} ${cy})" stroke="${color}" stroke-width="${r * 0.16}" stroke-linecap="round">${arms}</g>`;
}

// Pixel-Achtelnote (16×16-Raster).
const PIXEL_NOTE = [
  '................',
  '.......##.......',
  '.......###......',
  '.......####.....',
  '.......##.##....',
  '.......##..##...',
  '.......##...#...',
  '.......##...#...',
  '.......##..#....',
  '.......##.......',
  '.......##.......',
  '...######.......',
  '..#######.......',
  '..#######.......',
  '...#####........',
  '................',
];
function pixelNote(fill, cell = 52, ox = 122, oy = 96) {
  let out = '';
  PIXEL_NOTE.forEach((row, y) => [...row].forEach((c, x) => {
    if (c === '#') out += `<rect x="${ox + x * cell}" y="${oy + y * cell}" width="${cell + 1}" height="${cell + 1}"/>`;
  }));
  return `<g fill="${fill}" shape-rendering="crispEdges">${out}</g>`;
}

const themes = {
  // Vice: eigener Sonnenuntergangs-Look (Pink/Orange, Palmen), Resona-Logo in Weiß mit Neon-Schein. Keine fremden Logos, Schriften oder Motive.
  vice: (id) => {
    const palm = (x, y, h, tilt) => `<g fill="#1A0B2E">
<rect x="${x - 9}" y="${y}" width="18" height="${h}" rx="9" transform="rotate(${tilt} ${x} ${y + h})"/>
<g transform="translate(${x + tilt * -4} ${y}) rotate(${tilt})">
<path d="M0,0 C-60,-40 -130,-30 -170,20 C-110,-5 -60,0 0,10 Z"/>
<path d="M0,0 C60,-40 130,-30 170,20 C110,-5 60,0 0,10 Z"/>
<path d="M0,0 C-30,-70 -100,-100 -150,-90 C-90,-70 -40,-40 0,8 Z"/>
<path d="M0,0 C30,-70 100,-100 150,-90 C90,-70 40,-40 0,8 Z"/>
<path d="M0,0 C-10,-60 10,-120 40,-140 C25,-90 20,-40 6,6 Z"/>
</g></g>`;
    return svgWrap(
    `<linearGradient id="bg-${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#2B0F4F"/><stop offset="0.38" stop-color="#C2187A"/><stop offset="0.66" stop-color="#FF6A3D"/><stop offset="1" stop-color="#FFC15E"/></linearGradient>
<linearGradient id="sun-${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#FFE7A0"/><stop offset="1" stop-color="#FF4FA0"/></linearGradient>`,
    `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>
<circle cx="560" cy="640" r="250" fill="url(#sun-${id})" opacity="0.9"/>
<rect x="0" y="800" width="${S}" height="224" fill="#1A0B2E"/>
<rect x="0" y="780" width="${S}" height="24" fill="#1A0B2E" opacity="0.6"/>
${palm(110, 470, 340, -6)}${palm(905, 420, 390, 7)}${palm(800, 560, 250, 4)}
<g opacity="0.4" transform="translate(0 -20)">${logoBody('#FF4FD8', '#7A1FA2', '#7A1FA2', '#7A1FA2', 84).replace('r="122"', 'r="134"')}</g>
<g transform="translate(0 -20)">${logoBody('#FFFFFF', '#FFFFFF', '#FFE3F4', '#FFC6E8')}</g>`);
  },

  sakura: (id) => svgWrap(
    `<linearGradient id="bg-${id}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#FFE4EE"/><stop offset="1" stop-color="#F7B3CC"/></linearGradient>`,
    `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>
${blossom(170, 170, 120, '#FF9EC0', 12)}${blossom(880, 860, 150, '#FF9EC0', -20)}${blossom(860, 160, 60, '#FFC2D8', 30)}${blossom(150, 880, 70, '#FFC2D8', 5)}
${logoBody('#D93D7A', '#E0578F', '#EC82AC', '#F5A9C6')}`),

  retro: (id) => {
    const bands = ['#FFB347', '#FF8A5B', '#F2607A', '#C94B8C', '#7E3A8F', '#3F2A6B'];
    const rects = bands.map((c, i) => `<rect x="0" y="${(i * S) / bands.length}" width="${S}" height="${S / bands.length + 1}" fill="${c}"/>`).join('');
    return svgWrap('', `<rect x="0" y="0" width="${S}" height="${S}" fill="${bands[0]}"/>${rects}
<g transform="translate(26 26)">${beamed('#2A1840')}</g>
${beamed('#FFF4E0')}`);
  },

  frost: (id) => svgWrap(
    `<linearGradient id="bg-${id}" x1="0" y1="0" x2="0.6" y2="1"><stop offset="0" stop-color="#DDF3FF"/><stop offset="0.55" stop-color="#7EC3EC"/><stop offset="1" stop-color="#2F6FA8"/></linearGradient>`,
    `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>
${snowflake(170, 190, 70, '#FFFFFF')}${snowflake(880, 140, 44, '#FFFFFF')}${snowflake(150, 820, 40, '#E6F6FF')}${snowflake(890, 880, 60, '#E6F6FF')}
${beamed('#FFFFFF')}`),

  neon: (id) => svgWrap(
    `<radialGradient id="bg-${id}" cx="0.35" cy="0.5" r="0.9"><stop offset="0" stop-color="#2A0F3D"/><stop offset="1" stop-color="#07030C"/></radialGradient>`,
    `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>
<g opacity="0.35">${logoBody('#3DF5FF', '#FF3DCB', '#B04DFF', '#3D7BFF', 96).replace('r="122"', 'r="150"')}</g>
${logoBody('#B9FCFF', '#FF6AD5', '#C77DFF', '#6E9BFF')}`),

  pixel: (id) => {
    const checks = [];
    for (let y = 0; y < 8; y++) for (let x = 0; x < 8; x++) if ((x + y) % 2 === 0) checks.push(`<rect x="${x * 128}" y="${y * 128}" width="128" height="128"/>`);
    return svgWrap('', `<rect x="0" y="0" width="${S}" height="${S}" fill="#5B3FD1"/>
<g fill="#6A4FE0">${checks.join('')}</g>
<g transform="translate(14 14)">${pixelNote('#2A1A70')}</g>
${pixelNote('#FFE66D')}`);
  },

  block: (id) => {
    // Grasblock: grüne Kante oben, Erde mit Sprenkeln, Pixelnote.
    const specks = [];
    const rnd = [3, 7, 1, 12, 9, 5, 14, 2, 10, 6, 13, 0, 8, 4, 11, 15];
    for (let y = 4; y < 16; y++) for (let x = 0; x < 16; x++) if ((rnd[x] + y * 3) % 5 === 0) specks.push(`<rect x="${x * 64}" y="${y * 64}" width="64" height="64"/>`);
    const grassDrops = [];
    for (let x = 0; x < 16; x++) if (rnd[x] % 3 === 0) grassDrops.push(`<rect x="${x * 64}" y="256" width="64" height="64"/>`);
    return svgWrap('', `<rect x="0" y="0" width="${S}" height="${S}" fill="#8B5A2B"/>
<g fill="#6E4520">${specks.join('')}</g>
<rect x="0" y="0" width="${S}" height="256" fill="#5DAA3A"/>
<g fill="#5DAA3A">${grassDrops.join('')}</g>
<g transform="translate(12 12)">${pixelNote('#2B1A0C')}</g>
${pixelNote('#FFFFFF')}`);
  },

  depth: (id) => svgWrap(
    `<radialGradient id="bg-${id}" cx="0.36" cy="0.5" r="0.8"><stop offset="0" stop-color="#123B5C"/><stop offset="1" stop-color="#030A14"/></radialGradient>`,
    `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>
<circle cx="372" cy="512" r="640" fill="#05121F" opacity="0.5"/>
<circle cx="372" cy="512" r="520" fill="#0A1E33" opacity="0.6"/>
<circle cx="372" cy="512" r="400" fill="#0E2944" opacity="0.6"/>
<circle cx="372" cy="512" r="280" fill="#133656" opacity="0.6"/>
${logoBody('#7FF0FF', '#4FD1E8', '#2E9CC4', '#1E6C95')}`),

  ramadan: (id) => svgWrap(
    `<linearGradient id="bg-${id}" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#0E1B4D"/><stop offset="1" stop-color="#1F0E3D"/></linearGradient>
<linearGradient id="gold-${id}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#FFE29A"/><stop offset="1" stop-color="#D9A33A"/></linearGradient>`,
    `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>
<circle cx="300" cy="300" r="190" fill="url(#gold-${id})"/>
<circle cx="372" cy="250" r="170" fill="#0F1A4B"/>
<path d="M820,170 L838,222 L892,222 L848,254 L864,306 L820,274 L776,306 L792,254 L748,222 L802,222 Z" fill="url(#gold-${id})"/>
<circle cx="180" cy="760" r="10" fill="#FFE29A"/><circle cx="900" cy="520" r="8" fill="#FFE29A"/><circle cx="560" cy="140" r="7" fill="#FFE29A"/>
<g transform="translate(140 60) scale(0.82)">${eighth(`url(#gold-${id})`)}</g>`),

  kawaii: (id) => svgWrap(
    `<linearGradient id="bg-${id}" x1="0" y1="0" x2="1" y2="1"><stop offset="0" stop-color="#FFD6EC"/><stop offset="1" stop-color="#C9C2FF"/></linearGradient>`,
    `<rect x="0" y="0" width="${S}" height="${S}" fill="url(#bg-${id})"/>
<path d="M160,200 l14,36 36,14 -36,14 -14,36 -14,-36 -36,-14 36,-14 z" fill="#FFFFFF"/>
<path d="M860,780 l10,26 26,10 -26,10 -10,26 -10,-26 -26,-10 26,-10 z" fill="#FFFFFF"/>
${eighth('#FFFFFF')}
<circle cx="418" cy="716" r="13" fill="#3A2A4A"/><circle cx="492" cy="684" r="13" fill="#3A2A4A"/>
<path d="M436,730 q20,14 40,-6" fill="none" stroke="#3A2A4A" stroke-width="8" stroke-linecap="round"/>
<ellipse cx="392" cy="748" rx="22" ry="12" fill="#FF9EC8"/><ellipse cx="528" cy="700" rx="22" ry="12" fill="#FF9EC8"/>`),
};

// ---------- Varianten ----------
// id: Android-Id + Grundlage für den iPad-Namen. name: Deutsch (Anzeige), en: Englisch (Schlüssel).

const RESONA_ARCS = ['#A0CBFF', '#5599C6', '#2A6890'];

const variants = [
  // Resona-Logo
  { id: 'resona-midnight', group: 'logo', en: 'Midnight', de: 'Mitternacht',
    svg: (id) => logo(id, { bg: { type: 'radial', stops: [[0, '#1A1F27'], [1, '#000000']] }, dot: ['#FFFFFF', '#CFE3FF'], arcs: RESONA_ARCS }) },
  { id: 'resona-light', group: 'logo', en: 'Light', de: 'Hell',
    svg: (id) => logo(id, { bg: { type: 'radial', stops: [[0, '#FFFFFF'], [1, '#D6E4F2']] }, dot: ['#2F7DB4', '#1C557E'], arcs: ['#2F7DB4', '#5E9DCB', '#9DC4E3'] }) },
  { id: 'resona-mono', group: 'logo', en: 'Monochrome', de: 'Monochrom',
    svg: (id) => logo(id, { bg: { type: 'radial', stops: [[0, '#222222'], [1, '#050505']] }, dot: '#FFFFFF', arcs: ['#FFFFFF', '#A6A6A6', '#5C5C5C'] }) },
  { id: 'resona-violet', group: 'logo', en: 'Violet', de: 'Violett',
    svg: (id) => logo(id, { bg: { type: 'radial', stops: [[0, '#4B2A8C'], [1, '#120824']] }, dot: ['#F3EBFF', '#D7C2FF'], arcs: ['#D2B8FF', '#9E74EC', '#6B45BC'] }) },
  { id: 'resona-sunset', group: 'logo', en: 'Sunset', de: 'Sonnenuntergang',
    svg: (id) => logo(id, { bg: { type: 'linear', stops: [[0, '#FF9A5A'], [0.5, '#E8467C'], [1, '#5A1446']] }, dot: ['#FFFFFF', '#FFE6D2'], arcs: ['#FFE2C6', '#FFC09E', '#FF9C8A'] }) },
  { id: 'resona-mint', group: 'logo', en: 'Mint', de: 'Mint',
    svg: (id) => logo(id, { bg: { type: 'radial', stops: [[0, '#14705D'], [1, '#04211B']] }, dot: ['#EFFFF8', '#BFF5E0'], arcs: ['#9AF2D3', '#4FC7A3', '#2A8F73'] }) },
  { id: 'resona-gold', group: 'logo', en: 'Gold', de: 'Gold',
    svg: (id) => logo(id, { bg: { type: 'radial', stops: [[0, '#3A2C14'], [1, '#0B0804']] }, dot: ['#FFF4D6', '#F5CF73'], arcs: ['#F5CF73', '#C99A3A', '#8A6524'] }) },

  // Noten
  { id: 'note-blue', group: 'notes', en: 'Note blue', de: 'Note blau',
    svg: (id) => note(id, { shape: 'eighth', bg: { type: 'linear', stops: [[0, '#4FA3FF'], [1, '#1B3F9E']] }, fill: '#FFFFFF' }) },
  { id: 'note-pink', group: 'notes', en: 'Note pink', de: 'Note pink',
    svg: (id) => note(id, { shape: 'eighth', bg: { type: 'linear', stops: [[0, '#FF8CC6'], [1, '#C2185B']] }, fill: '#FFFFFF' }) },
  { id: 'notes-violet', group: 'notes', en: 'Notes violet', de: 'Noten violett',
    svg: (id) => note(id, { shape: 'beamed', bg: { type: 'linear', stops: [[0, '#A77BFF'], [1, '#3B1C8C']] }, fill: '#FFFFFF' }) },
  { id: 'notes-orange', group: 'notes', en: 'Notes orange', de: 'Noten orange',
    svg: (id) => note(id, { shape: 'beamed', bg: { type: 'linear', stops: [[0, '#FFC04D'], [1, '#E8481C']] }, fill: '#FFFFFF' }) },
  { id: 'notes-green', group: 'notes', en: 'Notes green', de: 'Noten grün',
    svg: (id) => note(id, { shape: 'beamed', bg: { type: 'linear', stops: [[0, '#7BE38A'], [1, '#117A43']] }, fill: '#FFFFFF' }) },
  { id: 'notes-red', group: 'notes', en: 'Notes red', de: 'Noten rot',
    svg: (id) => note(id, { shape: 'beamed', bg: { type: 'linear', stops: [[0, '#FF6B6B'], [1, '#9E0F1F']] }, fill: '#FFFFFF' }) },
  { id: 'note-neon', group: 'notes', en: 'Note neon', de: 'Note neon',
    svg: (id) => note(id, { shape: 'eighth', bg: { type: 'radial', stops: [[0, '#1B2233'], [1, '#05070C']] }, fill: [[0, '#5CF2FF'], [1, '#7A5CFF']] }) },
  { id: 'notes-rainbow', group: 'notes', en: 'Notes rainbow', de: 'Noten Regenbogen',
    svg: (id) => note(id, { shape: 'beamed', bg: { type: 'radial', stops: [[0, '#1E1E26'], [1, '#050507']] }, fill: [[0, '#FF5F6D'], [0.35, '#FFC371'], [0.65, '#4BE3A0'], [1, '#5B8CFF']] }) },
  { id: 'note-white', group: 'notes', en: 'Note white', de: 'Note weiß',
    svg: (id) => note(id, { shape: 'eighth', bg: { type: 'radial', stops: [[0, '#FFFFFF'], [1, '#E3E6EB']] }, fill: '#111418' }) },
  { id: 'note-disc', group: 'notes', en: 'Note disc', de: 'Note Scheibe',
    svg: (id) => note(id, { shape: 'eighth', bg: { type: 'linear', stops: [[0, '#2C6BFF'], [1, '#8A2BE2']] }, disc: '#FFFFFF', fill: [[0, '#2C6BFF'], [1, '#8A2BE2']] }) },

  // Themen (nach Ideen aus dem ArchiveTune Icon Pack)
  { id: 'theme-vice', group: 'themes', en: 'Vice', de: 'Vice', svg: themes.vice },
  { id: 'theme-sakura', group: 'themes', en: 'Sakura', de: 'Sakura', svg: themes.sakura },
  { id: 'theme-retro', group: 'themes', en: 'Retro', de: 'Retro', svg: themes.retro },
  { id: 'theme-frost', group: 'themes', en: 'Frost', de: 'Frost', svg: themes.frost },
  { id: 'theme-neon', group: 'themes', en: 'Neon vibes', de: 'Neon', svg: themes.neon },
  { id: 'theme-depth', group: 'themes', en: 'Depth', de: 'Tiefe', svg: themes.depth },
  { id: 'theme-pixel', group: 'themes', en: 'Pixel', de: 'Pixel', svg: themes.pixel },
  { id: 'theme-block', group: 'themes', en: 'Block', de: 'Block', svg: themes.block },
  { id: 'theme-ramadan', group: 'themes', en: 'Ramadan', de: 'Ramadan', svg: themes.ramadan },
  { id: 'theme-kawaii', group: 'themes', en: 'Kawaii', de: 'Kawaii', svg: themes.kawaii },
];

// ArchiveTune-Community-Icons (CC BY-SA 4.0) aus dem IconPack-Submodul des Android-Repos.
// Standard: ../resona-android/IconPack, sonst ICONPACK_DIR setzen.
const iconPackDir = process.env.ICONPACK_DIR || path.resolve(root, '..', 'resona-android', 'IconPack');
const community = JSON.parse(fs.readFileSync(path.join(iconPackDir, 'metadata.json'), 'utf8')).map((e) => ({
  id: `community-${e.Id}`, group: 'community', en: e.Name, de: e.Name, author: e.Author,
  link: e.Link || e.GitHubAuthorUrl || '',
  svgFile: path.join(iconPackDir, 'svg', e.Source),
  background: e.BackgroundColor || '#FFFFFF',
}));

const pascal = (id) => id.split('-').map((p) => p[0].toUpperCase() + p.slice(1)).join('');
const iconName = (v) => `AppIcon-${pascal(v.id)}`;

// ---------- Ausgabe ----------

function writeJSON(file, obj) {
  fs.mkdirSync(path.dirname(file), { recursive: true });
  fs.writeFileSync(file, JSON.stringify(obj, null, 2) + '\n');
}

async function main() {
  fs.rmSync(svgDir, { recursive: true, force: true });
  fs.mkdirSync(svgDir, { recursive: true });

  // Standard-Icon als SVG mit ablegen (nur für die Vorschau, nicht im Katalog).
  const defaultSvg = logo('default', {
    bg: { type: 'radial', stops: [[0, '#226789'], [1, '#08121C']] },
    dot: ['#E2EFFF', '#A9CEFF'], arcs: RESONA_ARCS,
  });

  for (const v of variants) {
    v.svgText = v.svg(v.id);
    fs.writeFileSync(path.join(svgDir, `${v.id}.svg`), v.svgText);
  }
  for (const v of community) {
    const b64 = fs.readFileSync(v.svgFile).toString('base64');
    v.svgText = svgWrap('', `<rect x="0" y="0" width="${S}" height="${S}" fill="${v.background}"/>
<image href="data:image/svg+xml;base64,${b64}" x="0" y="0" width="${S}" height="${S}" preserveAspectRatio="xMidYMid slice"/>`);
  }

  // Android-Katalog (GenerateIconPackTask).
  writeJSON(path.join(designDir, 'metadata.json'), variants.map((v) => ({
    Id: v.id, Name: v.de, Author: 'Resona', Source: `${v.id}.svg`, BackgroundMode: 'integrated',
  })));

  const browser = await chromium.launch();
  const page = await browser.newPage({ viewport: { width: S, height: S }, deviceScaleFactor: 1 });
  async function render(svgText, file, size = S) {
    await page.setViewportSize({ width: size, height: size });
    await page.setContent(`<html><body style="margin:0;background:#000">${svgText.replace(`width="${S}" height="${S}"`, `width="${size}" height="${size}"`)}</body></html>`);
    await page.screenshot({ path: file, clip: { x: 0, y: 0, width: size, height: size }, omitBackground: false });
  }

  // iPad: Alternate-Icon-Sets + kleine Vorschaubilder für die Auswahl.
  for (const entry of fs.readdirSync(assetsDir)) {
    if (/^AppIcon-.+\.appiconset$/.test(entry) || /^AppIconPreview-.+\.imageset$/.test(entry)) {
      fs.rmSync(path.join(assetsDir, entry), { recursive: true, force: true });
    }
  }
  const all = [{ id: 'default', name: 'AppIcon', svgText: defaultSvg, preview: 'AppIconPreview-Default' }]
    .concat(variants.concat(community).map((v) => ({ ...v, name: iconName(v), preview: `AppIconPreview-${pascal(v.id)}` })));
  for (const v of all) {
    if (v.id !== 'default') {
      const set = path.join(assetsDir, `${v.name}.appiconset`);
      fs.mkdirSync(set, { recursive: true });
      await render(v.svgText, path.join(set, 'icon.png'));
      writeJSON(path.join(set, 'Contents.json'), {
        images: [{ filename: 'icon.png', idiom: 'universal', platform: 'ios', size: '1024x1024' }],
        info: { author: 'xcode', version: 1 },
      });
    }
    const img = path.join(assetsDir, `${v.preview}.imageset`);
    fs.mkdirSync(img, { recursive: true });
    if (v.id === 'default') {
      fs.copyFileSync(path.join(assetsDir, 'AppIcon.appiconset', 'AppIcon.png'), path.join(img, 'preview.png'));
      // auf 240 px verkleinern
      await page.setViewportSize({ width: 240, height: 240 });
      const b64 = fs.readFileSync(path.join(img, 'preview.png')).toString('base64');
      await page.setContent(`<html><body style="margin:0"><img src="data:image/png;base64,${b64}" width="240" height="240"></body></html>`);
      await page.screenshot({ path: path.join(img, 'preview.png'), clip: { x: 0, y: 0, width: 240, height: 240 } });
    } else {
      await render(v.svgText, path.join(img, 'preview.png'), 240);
    }
    writeJSON(path.join(img, 'Contents.json'), {
      images: [{ filename: 'preview.png', idiom: 'universal' }],
      info: { author: 'xcode', version: 1 },
    });
  }

  // Übersicht für Emil.
  const cells = all.map((v) => {
    const label = v.id === 'default' ? 'Standard' : v.de;
    const inner = v.id === 'default'
      ? `<img src="data:image/png;base64,${fs.readFileSync(path.join(assetsDir, 'AppIcon.appiconset', 'AppIcon.png')).toString('base64')}">`
      : v.svgText.replace(`width="${S}" height="${S}"`, '');
    return `<div class="c"><div class="i">${inner}</div><div class="l">${label}</div></div>`;
  }).join('');
  const cols = 6, rows = Math.ceil(all.length / cols), W = cols * 170 + 40, H = rows * 200 + 40;
  await page.setViewportSize({ width: W, height: H });
  await page.setContent(`<html><head><style>
    body{margin:0;background:#15171C;font:15px -apple-system,Roboto,sans-serif;color:#E8EAF0}
    .g{display:grid;grid-template-columns:repeat(${cols},150px);gap:20px 20px;padding:20px}
    .c{text-align:center}.i{width:150px;height:150px;border-radius:34px;overflow:hidden}
    .i svg,.i img{width:150px;height:150px;display:block}.l{margin-top:10px}
  </style></head><body><div class="g">${cells}</div></body></html>`);
  await page.screenshot({ path: path.join(designDir, 'vorschau.png'), clip: { x: 0, y: 0, width: W, height: H } });

  await browser.close();

  // Swift-Katalog.
  const swiftEntries = variants.concat(community).map((v) =>
    `        AppIconOption(id: "${v.id}", iconName: "${iconName(v)}", title: ${JSON.stringify(v.en)}, previewImage: "AppIconPreview-${pascal(v.id)}", group: .${v.group}${v.author ? `, author: ${JSON.stringify(v.author)}` : ''}),`
  ).join('\n');
  fs.writeFileSync(path.join(root, 'Trop', 'Settings', 'AppIconCatalog.generated.swift'),
`// Generiert von scripts/app-icons/generate.js – nicht von Hand ändern.

extension AppIconOption {
    static let alternates: [AppIconOption] = [
${swiftEntries}
    ]
}
`);

  // Übersetzungen ausgeben (für languages/*.json).
  console.log(JSON.stringify(Object.fromEntries(variants.map((v) => [v.en, v.de])), null, 2));
}

main().catch((e) => { console.error(e); process.exit(1); });
