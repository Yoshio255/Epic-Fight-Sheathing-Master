// Generates the sheath of one of Fantasy Weapons' katanas, greatswords, rapiers, curved swords, daggers or straight swords (flat item, our own pixels):
//   node tools/make_katana_sheath.js <name> <path to the blade's *_large.png> [preview.png]
// e.g. node tools/make_katana_sheath.js nagakiba .../textures/item/weapon_nagakiba_large.png preview.png
// Writes <name>_sheath.png (same size as the blade picture) and the item model JSON into
// src/main/resources/assets/epic_fight_sheathing_master/. The blade picture is only READ, to take the shape of the blade
// from; nothing of it ends up in the output.
//
// The sheath is drawn exactly where the blade is drawn: same canvas, same display rotation / translation as the blade's model
// (fantasy_weapons:item/handheld_large_3x, _2x for a 32 px picture, the vanilla item/handheld for a 16 px one), a little larger (scale x, y: sides of equal pixels would z-fight) and thicker
// (scale z), so that it closes round the flat blade. It covers the blade from the guard to the tip; the guard and the handle
// stay outside.
const fs = require('fs'), zlib = require('zlib'), path = require('path');
const OUT = path.join(__dirname, '..', 'src/main/resources/assets/epic_fight_sheathing_master');
const NS = 'epic_fight_sheathing_master';

// Colours as [light side, dark side, edge]
const SILVER = ['#cbc8c2', '#928e88', '#46433f'];
const SHADE = '#67635e'; // the engraving on silver

// a rapier's: a slim leather sheath, a metal mouth, a ring a little below it (where it hangs from the belt), a metal chape
// (the blade is thin, most of its pixels are edge: the metal's edge colour is kept light so that the fittings show)
const STEEL = ['#e4e2dc', '#bdb9b2', '#8b8781'];
const rapier = (guardEnd, leather, metal) => ({
    guardEnd,
    paint: ({ rel, left, pick }) => {
        if (left <= 5 || rel <= 4 || rel === 9 || rel === 10) return pick(metal);
        if (rel === 5 || left === 6) return leather[2];
        return pick(leather);
    },
});

// a dagger's: short, so only a metal mouth and a metal chape
const dagger = (guardEnd, leather, metal) => ({
    guardEnd,
    paint: ({ rel, left, pick }) => {
        if (rel <= 1 || left <= 2) return pick(metal);
        return pick(leather);
    },
});

// a straight sword's: a metal mouth, a band a little below it, a metal chape, their lengths after the picture's size (n: the
// held picture, *_large, 32 or 48 px; never the 16 px inventory icon). halfWidth: the wide crossguards and their prongs
// reach up beside the blade, so only what is this near the blade's middle line is covered
const sword = (guardEnd, n, leather, metal) => ({
    guardEnd,
    halfWidth: 3,
    metal,
    paint: ({ rel, left, pick }) => {
        const k = n / 48, band = Math.round(9 * k);
        if (rel <= Math.round(4 * k) || left <= Math.round(5 * k) || rel === band || rel === band + 1) return pick(metal);
        return pick(leather);
    },
});

// per blade: the colours of the lacquer body (light side, dark side, edge) and of the mouth / end (same three)
const LOOKS = {
    // Elden Ring's Nagakiba: only long; a plain black-brown sheath
    nagakiba: {
        body: ['#4a3224', '#30201a', '#170f0b'],
        fitting: ['#5d4637', '#3d2c22', '#1f1510'],
        kojiri: ['#8a857c', '#5b5750', '#2c2926'], // the metal cap on the end (鐺)
        gold: true, // the guard is gold, the steel grey: gold pixels are not blade
    },
    // Elden Ring's Rivers of Blood: a guess, a black lacquer with a dark crimson in it. The blade is red itself and animated
    // (several frames in one tall picture): the shape is the first frame, apart from the stray sparks
    rivers_of_blood: {
        body: ['#4a1f20', '#2e1213', '#160809'],
        // gold fittings (the original has a lot of gold on the sheath): the mouth, the end cap, and bands between
        fitting: ['#f4c430', '#c8941c', '#8a6414'],
        kojiri: ['#f4c430', '#c8941c', '#8a6414'],
        ornament: ['#f4c430', '#c8941c', '#8a6414'],
        bands: [5, 10, 15, 20, 25], // each 2 steps along the sheath, counted from the mouth
        mouth: 4, // a longer gold mouth
        lastRow: 22, // below this row the picture is the guard
    },
    // Dark Souls III's Black Blade: nearly black, a brown with a little of the purple of red bean paste; nothing else on it
    black_katana: {
        body: ['#372529', '#241719', '#11090b'],
        fitting: ['#4a343a', '#302126', '#180f12'],
        kojiri: ['#6e6668', '#47413f', '#231f20'],
    },
    // no original to go by: a worn, faded moss black, plain, as a wandering swordsman's might be
    ronin_katana: {
        body: ['#3b4036', '#282c25', '#121410'],
        fitting: ['#51564a', '#373b32', '#1a1c17'],
        kojiri: ['#77716a', '#4d4944', '#262422'],
    },
    // Elden Ring's Knight's Greatsword (from the user's screenshot): a plain, worn dark scabbard, a thin silver tongue at the
    // mouth and an engraved silver chape on the end
    knight_greatsword: {
        guardEnd: 50,
        paint: ({ x, y, rel, left, across, pick }) => {
            if (left <= 6) return (x * 3 + y * 5) % 7 === 0 && left > 1 ? SHADE : pick(SILVER);
            if (left === 7) return '#151311';
            if (rel <= 1) return pick(['#57534e', '#3f3c38', '#1c1a18']); // the rim of the mouth
            if (rel >= 1 && rel <= 9 && Math.abs(across) < 1.1) return across < 0 ? SILVER[0] : SILVER[1]; // the tongue: a narrow strip
            const worn = (x * 7 + y * 13) % 11;
            return pick(worn === 0 ? ['#4c4740', '#38342f', '#151311'] : worn === 5 ? ['#322e2a', '#201e1b', '#151311'] : ['#423d37', '#2c2925', '#151311']);
        },
    },
    // Elden Ring's Banished Knight's Greatsword (from the user's screenshot): black leather, a long engraved silver mouth,
    // a silver band with dark flowers, pairs of small silver crests down the length, a silver chape
    banished_knight_greatsword: {
        guardEnd: 50,
        paint: ({ x, y, rel, left, edge, centre, pick }) => {
            const body = ['#36343a', '#232226', '#0f0e11'];
            const engraved = () => !edge && (x * 5 + y * 3) % 7 < 2 ? SHADE : pick(SILVER);
            if (left <= 4) return engraved();
            if (rel <= 5) return rel === 5 ? SILVER[2] : engraved();
            if (rel === 9 || rel === 13) return SILVER[2];
            if (rel > 9 && rel < 13) return !edge && (rel + (centre ? 0 : 1)) % 2 === 0 ? '#232226' : pick(SILVER);
            // the crests: small silver marks in the middle, the black leather round them
            if (rel >= 17 && (rel - 17) % 4 === 0 && centre) return '#bcb9b3';
            return pick(body);
        },
    },
    // the rapiers: our own design, brown, black and (for the one with red tassels) dark red leather
    generic_rapier: rapier(31, ['#7a5030', '#543621', '#24160c'], STEEL),
    estoc: rapier(32, ['#3b3a41', '#27262b', '#0f0f12'], STEEL),
    flesh_of_the_feaster_rapier: rapier(52, ['#702430', '#4a1720', '#1f080c'], STEEL),
    // the curved swords: the same fittings (our own design), colours after each hilt
    dark_lord_sword: rapier(56, ['#2e342f', '#1d221e', '#0b0e0b'], ['#a3ad9e', '#7c8675', '#545c4e']),
    sharp_curved_sword: rapier(32, ['#2f405e', '#1f2b46', '#0c1122'], STEEL),
    desert_wind: rapier(32, ['#8a2c26', '#5e1c1a', '#2a0b0a'], ['#f0d27a', '#c9a144', '#8f7029']),
    // ラーナの踊り子の刃: a wavy blade (like a flamberge's), and the sheath waves with it; the hilt's red and gold. The blade
    // leans off the middle line towards the point, the crossguard reaches further still
    dancing_blade_of_ranah: { ...rapier(48, ['#6a2022', '#461316', '#22090b'], ['#f0d27a', '#c9a144', '#8f7029']), halfWidth: 6 },
    // the daggers (not the savage one: that family has no sheaths), our own design
    thief_dagger: dagger(13, ['#46603f', '#30432d', '#141e12'], ['#d9c29a', '#a8926c', '#66583f']),
    old_dagger: dagger(13, ['#72503a', '#4e3525', '#21150f'], ['#b9b5a8', '#8a867a', '#55524a']),
    misericorde: dagger(13, ['#3d3c43', '#29282d', '#101013'], STEEL),
    evening_ghost_dagger: dagger(11, ['#423a66', '#2b2545', '#110e20'], STEEL), // dusk: a deep violet
    // the straight swords (not the savage one), our own design, colours after each hilt
    fates_beacon: sword(33, 32, ['#5a3a22', '#3d2615', '#1c1008'], ['#f0d27a', '#c9a144', '#8f7029']), // 運命の灯火: warm brown and gold
    wandering_wizard_sword: sword(49, 48, ['#3f4636', '#2a3024', '#12150f'], ['#a9a49b', '#7b766e', '#514d47']), // 放浪魔術師: moss, dull iron
    cursed_blade: sword(53, 48, ['#302a33', '#1f1a22', '#0c0a0e'], ['#a2aab4', '#6f7681', '#454a53']), // 呪われた刃: black with a violet in it
    kingslayer: sword(53, 48, ['#6a1f24', '#451216', '#1f070a'], ['#f4c430', '#c8941c', '#8a6414']), // 王殺し: royal red and gold
    old_blade: sword(30, 32, ['#66493a', '#463127', '#211612'], ['#9aa3b8', '#6b748a', '#454c5e']), // 古びた刃
    old_broadsword: sword(32, 32, ['#5a4a3c', '#3d3128', '#1c1612'], ['#b3aeb4', '#807b82', '#54505a']), // 古びたブロードソード
    sharp_sword: sword(51, 48, ['#34415c', '#222c41', '#0e1320'], ['#d8d8ea', '#a9abc4', '#6f7390']), // 鋭い剣: navy and pale steel
    fog_guard_sword: sword(52, 48, ['#5b6066', '#3f4348', '#1e2023'], ['#d3d6dd', '#a2a7b2', '#6c717c']), // 霧の守り人: fog grey
    dark_cover_sword: { ...sword(52, 48, ['#2a2c33', '#1a1b20', '#08090b'], ['#8d8a86', '#5f5c59', '#3a3836']), halfWidth: 2 }, // 影纏い: black, dark iron
    dead_gladiator_sword: sword(31, 32, ['#5e2a30', '#3f1a20', '#1c0a0d'], ['#c0a878', '#8f7a4f', '#5f5033']), // 死せる剣闘士: oxblood and bronze
    redeemer_sword: sword(48, 48, ['#d8d2bd', '#ada690', '#6b6553'], ['#d9b96a', '#a88a43', '#71592a']), // 救い手: ivory and old gold
    silver_knight_sword: sword(52, 48, ['#3c4a66', '#28324a', '#111726'], ['#e8e6de', '#b8bab8', '#7e838a']), // 銀騎士: deep blue and silver
    // Elden Ring's Great Katana: a guess, a plain black with a cold grey in it
    great_katana: {
        body: ['#3a3d4a', '#262933', '#0f1015'],
        fitting: ['#565a69', '#383b47', '#17181e'],
        kojiri: ['#8a857c', '#5b5750', '#2c2926'],
    },
};

const [name, bladePath, previewPath] = process.argv.slice(2);
if (!LOOKS[name] || !bladePath) {
    console.error('usage: node tools/make_katana_sheath.js <' + Object.keys(LOOKS).join('|') + '> <blade_large.png> [preview.png]');
    process.exit(1);
}
const look = LOOKS[name];
const rgb = hex => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16));

// ---- a small PNG reader (8 bit, not interlaced; RGBA, RGB or palette) ----
function readPng(file) {
    const b = fs.readFileSync(file);
    let pos = 8, w, h, type, plte = null, trns = null; const idat = [];
    while (pos < b.length) {
        const len = b.readUInt32BE(pos), t = b.toString('latin1', pos + 4, pos + 8), d = b.subarray(pos + 8, pos + 8 + len);
        if (t === 'IHDR') { w = d.readUInt32BE(0); h = d.readUInt32BE(4); type = d[9]; if (d[8] !== 8 || d[12] !== 0) throw new Error('unsupported png'); }
        else if (t === 'PLTE') plte = d; else if (t === 'tRNS') trns = d; else if (t === 'IDAT') idat.push(d); else if (t === 'IEND') break;
        pos += 12 + len;
    }
    const bpp = { 6: 4, 2: 3, 3: 1 }[type];
    if (!bpp) throw new Error('unsupported colour type ' + type);
    const raw = zlib.inflateSync(Buffer.concat(idat)), stride = w * bpp, px = Buffer.alloc(h * stride);
    for (let y = 0; y < h; y++) {
        const f = raw[y * (stride + 1)];
        for (let i = 0; i < stride; i++) {
            const x = raw[y * (stride + 1) + 1 + i];
            const a = i >= bpp ? px[y * stride + i - bpp] : 0, up = y ? px[(y - 1) * stride + i] : 0, c = i >= bpp && y ? px[(y - 1) * stride + i - bpp] : 0;
            const p = a + up - c, pa = Math.abs(p - a), pb = Math.abs(p - up), pc = Math.abs(p - c);
            px[y * stride + i] = (x + (f === 0 ? 0 : f === 1 ? a : f === 2 ? up : f === 3 ? (a + up) >> 1 : (pa <= pb && pa <= pc ? a : pb <= pc ? up : c))) & 255;
        }
    }
    const rgba = (x, y) => {
        const o = y * stride + x * bpp;
        if (type === 6) return [px[o], px[o + 1], px[o + 2], px[o + 3]];
        if (type === 2) return [px[o], px[o + 1], px[o + 2], 255];
        return [plte[px[o] * 3], plte[px[o] * 3 + 1], plte[px[o] * 3 + 2], trns && px[o] < trns.length ? trns[px[o]] : 255];
    };
    return { w, h, rgba };
}

function png(w, h, pixel) {
    const table = Array.from({ length: 256 }, (_, n) => {
        for (let k = 0; k < 8; k++) n = n & 1 ? 0xedb88320 ^ (n >>> 1) : n >>> 1;
        return n >>> 0;
    });
    const crc = b => (b.reduce((c, v) => table[(c ^ v) & 255] ^ (c >>> 8), 0xffffffff) ^ 0xffffffff) >>> 0;
    const chunk = (type, data) => {
        const body = Buffer.concat([Buffer.from(type), data]);
        const out = Buffer.alloc(body.length + 8);
        out.writeUInt32BE(data.length, 0);
        body.copy(out, 4);
        out.writeUInt32BE(crc(body), body.length + 4);
        return out;
    };
    const head = Buffer.alloc(13);
    head.writeUInt32BE(w, 0);
    head.writeUInt32BE(h, 4);
    head[8] = 8; // bits per channel
    head[9] = 6; // RGBA
    const raw = Buffer.alloc((w * 4 + 1) * h);
    for (let y = 0; y < h; y++) {
        for (let x = 0; x < w; x++) raw.set(pixel(x, y), y * (w * 4 + 1) + 1 + x * 4);
    }
    return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', head),
        chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

// ---- the shape: the blade's pixels past the guard (the blade runs from the lower left to the upper right) ----
const blade = readPng(bladePath);
const N = blade.w;
const gold = (x, y) => { const [r, , b] = blade.rgba(x, y); return r > b + 40; }; // the guard is gold, the steel is grey
const alongOf = (x, y) => x + (N - 1 - y); // along the blade (a 45 degree diagonal)
const GUARD_END = look.guardEnd ?? 48; // the guard's far side, in alongOf, measured on the blade's picture (48: the katanas)
const cover = new Set();
let first = Infinity, last = -Infinity;
const frames = 1; // an animated picture is several squares one below the other: the first one gives the shape
const opaque = (x, y, f) => x >= 0 && y >= 0 && x < N && y < N && blade.rgba(x, f * N + y)[3] !== 0;
// a pixel with no neighbour at all is a spark, not the blade
const alone = (x, y, f) => ![-1, 0, 1].some(dy => [-1, 0, 1].some(dx => (dx || dy) && opaque(x + dx, y + dy, f)));
for (let f = 0; f < frames; f++) for (let y = 0; y < N; y++) for (let x = 0; x < N; x++) {
    if (!opaque(x, y, f) || alone(x, y, f) || (look.gold && gold(x, y)) || alongOf(x, y) < GUARD_END || y > (look.lastRow ?? N)) continue;
    if (look.halfWidth !== undefined && Math.abs(x + y - (N - 1)) > look.halfWidth) continue;
    cover.add(x + ',' + y);
    first = Math.min(first, alongOf(x, y)); last = Math.max(last, alongOf(x, y));
}
const covered = (x, y) => cover.has(x + ',' + y);

const pts = [...cover].map(s => s.split(',').map(Number));

// mouths the user reshaped (only the shape: the colours are made here): pixels added over the guard, pixels taken away
const SHAPED = {
    wandering_wizard_sword: { add: [[23, 22], [23, 23], [24, 23], [24, 24], [25, 24]] },
    cursed_blade: { add: [[25, 20], [24, 21], [25, 21], [26, 21], [25, 22], [26, 22], [27, 22], [26, 23]] },
    kingslayer: { add: [[25, 20], [27, 22]], remove: [[28, 19], [27, 20]] },
    sharp_sword: { add: [[24, 22], [25, 22], [23, 23], [24, 23], [25, 23], [24, 24]] },
    fog_guard_sword: { add: [[24, 21], [25, 21], [22, 22], [23, 22], [24, 22], [25, 22], [26, 22], [22, 23], [23, 23], [24, 23],
        [25, 23], [26, 23], [23, 24], [24, 24], [25, 24], [24, 25], [25, 25]] },
    dark_cover_sword: { add: [[24, 20], [24, 21], [25, 21], [22, 22], [23, 22], [24, 22], [25, 22], [26, 22], [23, 23], [24, 23],
        [25, 23], [26, 23], [27, 23], [23, 24], [24, 24], [25, 24], [25, 25]] },
    dead_gladiator_sword: { add: [[14, 15], [14, 16], [15, 16], [14, 17], [15, 17], [16, 17]] },
    silver_knight_sword: { add: [[24, 21], [25, 21], [23, 22], [24, 22], [25, 22], [26, 22], [24, 23], [25, 23], [26, 23], [25, 24]] },
};
const shaped = SHAPED[name];
for (const [x, y] of shaped?.add ?? []) cover.add(x + ',' + y);
for (const [x, y] of shaped?.remove ?? []) cover.delete(x + ',' + y);

// a reshaped mouth is one piece of metal, lit from the upper left: a rim on each side (darker on the lower right and at the
// point, so that it stands off the guard), light to dark between them, one bright spot
const mouthLength = Math.round(4 * N / 48);
const isMouth = (x, y) => covered(x, y) && alongOf(x, y) - first <= mouthLength;
const mix = (a, b, t) => rgb(a).map((v, i) => Math.round(v + (rgb(b)[i] - v) * t));
function mouthColour(x, y) {
    const [light, dark, edge] = look.metal;
    const mouth = [];
    for (let v = 0; v < N; v++) for (let u = 0; u < N; u++) if (isMouth(u, v)) mouth.push([alongOf(u, v), u + v]);
    const across = mouth.filter(([a]) => Math.abs(a - alongOf(x, y)) <= 1).map(([, c]) => c);
    const low = Math.min(...across), high = Math.max(...across);
    const t = high === low ? 0.5 : (x + y - low) / (high - low);
    if (alongOf(x, y) === Math.min(...mouth.map(([a]) => a)) || t > 0.9) return mix(edge, '#000000', 0.25);
    if (t < 0.1) return mix(dark, edge, 0.5);
    const middle = (Math.max(...mouth.map(([a]) => a)) + Math.min(...mouth.map(([a]) => a))) / 2;
    if (t < 0.4) return Math.abs(alongOf(x, y) - middle) <= 1 ? mix(light, '#ffffff', 0.45) : rgb(light);
    return t <= 0.6 ? mix(light, dark, 0.5) : rgb(dark);
}
function colour(x, y) {
    if (shaped && isMouth(x, y)) return mouthColour(x, y);
    const along = alongOf(x, y);
    const edge = ![[1, 0], [-1, 0], [0, 1], [0, -1]].every(([dx, dy]) => covered(x + dx, y + dy));
    // across the sheath (x + y), against the middle of the sheath around here: the upper left side catches the light
    const near = pts.filter(([px, py]) => Math.abs(alongOf(px, py) - along) <= 3).map(([px, py]) => px + py);
    const upper = x + y < near.reduce((s, v) => s + v, 0) / near.length - 0.25;
    if (look.paint) {
        const mid = near.reduce((s, v) => s + v, 0) / near.length;
        return rgb(look.paint({ x, y, rel: along - first, left: last - along, edge, across: x + y - mid,
            centre: !edge && Math.abs(x + y - mid) < 1.2,
            pick: set => edge ? set[2] : upper ? set[0] : set[1] }));
    }
    // mouth (a little lighter), then the body, a dark ring where the cap begins, and the metal cap (鐺) on the end
    const rel = along - first;
    const band = (look.bands || []).some(b => rel === b || rel === b + 1);
    const set = last - along <= 3 ? look.kojiri : rel <= (look.mouth ?? 2) ? look.fitting : band ? look.ornament : look.body;
    if (last - along === 4) return rgb(look.body[2]);
    return rgb(edge ? set[2] : upper ? set[0] : set[1]);
}

// the cord (下緒) that ties the sheath to the belt, drawn by hand (user, on the nagakiba's) as a loop hanging below the mouth:
// x, y, d = dark / l = light. The three sheaths have the same shape around the mouth, so the one drawing serves them all.
const CORD = [[36,13,'d'],[35,14,'l'],[34,15,'d'],[35,15,'d'],[35,16,'d'],[34,17,'d'],[35,17,'d'],
        [34,18,'l'],[35,18,'l'],[34,19,'d'],[35,19,'l'],[34,20,'d'],[28,21,'d'],[29,21,'d'],[34,21,'l'],[29,22,'l'],[34,22,'d'],
        [29,23,'d'],[30,23,'l'],[33,23,'d'],[34,23,'l'],[30,24,'d'],[31,24,'d'],[33,24,'l'],[31,25,'l'],[32,25,'l'],[33,25,'d']];
const CORD_COLOURS = { // [dark, light]
    nagakiba: ['#2b0e02', '#361d00'],
    rivers_of_blood: ['#4a0a0c', '#751417'], // dark crimson
    great_katana: ['#101117', '#22242e'],
    black_katana: ['#160c10', '#2a1a20'],
    ronin_katana: ['#2a1618', '#45282b'], // the colour of the grip
};
// (only the katanas have a cord)
const cord = new Map((CORD_COLOURS[name] ? CORD : []).map(([x, y, k]) => [x + ',' + y, rgb(CORD_COLOURS[name][k === 'd' ? 0 : 1])]));

// pixels the user added by hand, mostly the fitting of the mouth (鯉口), which is often a few pixels short: x, y, colour
const DRAWN = {
    // the user's shape: the mouth's fitting drawn out to a point over the guard. Lit from the upper left, a dark rim on
    // the lower right and at the point (the guard under it is gold too); the band and the chape have the user's edge tone
    fates_beacon: [
        [17, 12, '#a9801f'], [16, 13, '#a9801f'], [15, 14, '#a9801f'],
        [17, 13, '#f0d27a'], [16, 14, '#fcebb0'], [15, 15, '#f0d27a'], [14, 16, '#835d0c'],
        [18, 13, '#d9b04a'], [17, 14, '#e6c05a'], [16, 15, '#d9b04a'], [15, 16, '#c9a144'],
        [18, 14, '#b88f2e'], [17, 15, '#b88f2e'], [16, 16, '#a9801f'], [15, 17, '#6b4c0a'],
        [19, 14, '#6b4c0a'], [18, 15, '#6b4c0a'], [17, 16, '#6b4c0a'],
        [19, 10, '#835d0c'], [21, 12, '#835d0c'],
        [27, 2, '#835d0c'], [28, 2, '#835d0c'], [29, 2, '#835d0c'], [29, 3, '#835d0c'], [29, 4, '#835d0c'],
    ],
    rivers_of_blood: [[23, 22, '#9b6c06'], [25, 22, '#9b6c06'], [23, 23, '#a1a1a1'], [24, 23, '#9b6c06'], [25, 23, '#9b6c06'],
        [24, 24, '#835d0c']],
};
const drawn = new Map((DRAWN[name] || []).map(([x, y, c]) => [x + ',' + y, rgb(c)]));

const over = key => drawn.get(key) || cord.get(key); // what lies over the generated sheath
const sheath = (x, y) => over(x + ',' + y) ? [...over(x + ',' + y), 255] : covered(x, y) ? [...colour(x, y), 255] : [0, 0, 0, 0];
const sheathName = name + '_sheath';
const size = N === 16 ? 0.88 : N === 32 ? 1.76 : 2.64; // the blade's 0.85, 1.70 or 2.55, a little larger
fs.writeFileSync(path.join(OUT, 'textures/item', sheathName + '.png'), png(N, N, sheath));
fs.writeFileSync(path.join(OUT, 'models/item', sheathName + '.json'), JSON.stringify({
    parent: 'minecraft:item/handheld',
    textures: { layer0: `${NS}:item/${sheathName}` },
    display: {
        // the blade's: rotation (0, -90, 55), translation (0, 4, 0.5), scale (2.55, 2.55, 0.85) or (1.7, 1.7, 0.85)
        thirdperson_righthand: { rotation: [0, -90, 55], translation: [0, 4.0, 0.5], scale: [size, size, 1.4] },
    },
}, null, 2) + '\n');
console.log(sheathName + ': ' + cover.size + ' pixels, along ' + first + '..' + last);

// preview: the blade, the sheath, and the two together, enlarged, on grey
if (previewPath) {
    const k = 6, W = N * k;
    const sample = (x, y, mode) => {
        const [sx, sy] = [Math.floor(x / k) % N, Math.floor(y / k)];
        const s = sheath(sx, sy), b = blade.rgba(sx, sy);
        return mode === 0 ? (b[3] ? b : null) : mode === 1 ? (s[3] ? s : null) : (s[3] ? s : b[3] ? b : null);
    };
    fs.writeFileSync(previewPath, png(W * 3, W, (x, y) => sample(x, y, Math.floor(x / W)) || [150, 150, 150, 255]));
}
