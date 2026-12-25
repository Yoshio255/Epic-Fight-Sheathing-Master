// Generates the sheath of Fantasy Weapons' wakizashi (a flat item, our own pixels):
//   node tools/make_wakizashi_sheath.js [preview.png]
// Writes the 16x16 texture and the item model JSON into src/main/resources/assets/epic_fight_sheathing_master/.
//
// The sheath is drawn exactly where the blade is drawn: same canvas and same display rotation / translation as the
// wakizashi (vanilla "item/handheld"), only a little larger (scale x, y: the sides of equal pixels would z-fight) and thicker (scale z), so that it closes
// round the flat blade. It covers the
// blade from the guard to one pixel past the tip; the guard and the handle stay outside.
const fs = require('fs'), zlib = require('zlib'), path = require('path');
const OUT = path.join(__dirname, '..', 'src/main/resources/assets/epic_fight_sheathing_master');
const NS = 'epic_fight_sheathing_master';
const NAME = 'wakizashi_sheath';

// row -> columns covered (the blade runs from the lower left to the upper right and bends at the tip)
const ROWS = {
    1: [15], 2: [11, 12, 13, 14, 15], 3: [10, 11, 12, 13, 14], 4: [9, 10, 11, 12, 13],
    5: [8, 9, 10, 11], 6: [7, 8, 9, 10], 7: [6, 7, 8, 9], 8: [7, 8],
};
const covered = (x, y) => (ROWS[y] || []).includes(x);

const rgb = hex => [1, 3, 5].map(i => parseInt(hex.slice(i, i + 2), 16));
function colour(x, y) {
    const along = x + (15 - y); // along the blade, from the mouth (14) to the end (29)
    const edge = ![[1, 0], [-1, 0], [0, 1], [0, -1]].every(([dx, dy]) => covered(x + dx, y + dy));
    const upper = x + y - 15 < 0; // the side that catches the light
    if (along <= 15 || along >= 27) return rgb(edge ? '#9a7018' : upper ? '#f4c430' : '#c8941c'); // mouth, end cap
    if (along === 20 || along === 21) return rgb(edge ? '#18151c' : '#37323f'); // the cord
    return rgb(edge ? '#2a1517' : upper ? '#7c4a43' : '#55302f'); // lacquer
}

function png(size, pixel) {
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
    head.writeUInt32BE(size, 0);
    head.writeUInt32BE(size, 4);
    head[8] = 8; // bits per channel
    head[9] = 6; // RGBA
    const raw = Buffer.alloc((size * 4 + 1) * size);
    for (let y = 0; y < size; y++) {
        for (let x = 0; x < size; x++) raw.set(pixel(x, y), y * (size * 4 + 1) + 1 + x * 4);
    }
    return Buffer.concat([Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]), chunk('IHDR', head),
        chunk('IDAT', zlib.deflateSync(raw)), chunk('IEND', Buffer.alloc(0))]);
}

// pixels the user added or recoloured by hand, round the mouth (鯉口) and the end: 'x,y' -> colour
const DRAWN = {
    '15,1': '#9b6c06', '14,2': '#9b6c06', '15,2': '#835d0c',
    '5,7': '#9b6c06', '6,7': '#9b6c06', '6,8': '#835d0c', '7,8': '#9b6c06', '8,8': '#835d0c',
};
const sheath = (x, y) => DRAWN[x + ',' + y] ? [...rgb(DRAWN[x + ',' + y]), 255] : covered(x, y) ? [...colour(x, y), 255] : [0, 0, 0, 0];
fs.writeFileSync(path.join(OUT, 'textures/item', NAME + '.png'), png(16, sheath));
fs.writeFileSync(path.join(OUT, 'models/item', NAME + '.json'), JSON.stringify({
    parent: 'minecraft:item/handheld',
    textures: { layer0: `${NS}:item/${NAME}` },
    display: {
        thirdperson_righthand: { rotation: [0, -90, 55], translation: [0, 4.0, 0.5], scale: [0.88, 0.88, 1.4] },
    },
}, null, 2) + '\n');

// preview: enlarged, on grey
if (process.argv[2]) {
    fs.writeFileSync(process.argv[2], png(320, (x, y) => {
        const p = sheath(Math.floor(x / 20), Math.floor(y / 20));
        return p[3] ? p : [150, 150, 150, 255];
    }));
}
