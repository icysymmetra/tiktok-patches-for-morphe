// Regenerate KawaiiFrames.java with Node 22 and lottie-web@5.13.0,
// puppeteer-core@24.31.0, @sparticuz/chromium@141.0.0 (Linux).
const fs = require('node:fs');
const path = require('node:path');
const zlib = require('node:zlib');
const puppeteer = require('puppeteer-core');
const chromium = require('@sparticuz/chromium');

const dir = path.resolve(__dirname, '../extensions/tiktok/src/main/java/app/morphe/extension/tiktok/adskip');
const source = fs.readFileSync(path.join(dir, 'KawaiiLottieData.java'), 'utf8');
const clips = [...source.matchAll(/case (\d+):[^\n]*\n\s*return ([^;]+);/g)].map(([, id, value], i) => {
    if (+id !== i) throw new Error('Unexpected clip order');
    const encoded = [...value.matchAll(/"([A-Za-z0-9+/=]+)"/g)].map(m => m[1]).join('');
    return JSON.parse(zlib.gunzipSync(Buffer.from(encoded, 'base64')));
});
const SIZE = 80, COLS = 10, ROWS = 8;

(async () => {
    if (clips.length !== 14) throw new Error('Expected all 14 clips');
    const browser = await puppeteer.launch({ executablePath: await chromium.executablePath(), args: chromium.args, headless: 'shell' });
    try {
        const page = await browser.newPage();
        await page.setContent('<div id="clip" style="width:80px;height:80px"></div>');
        await page.addScriptTag({ path: require.resolve('lottie-web/build/player/lottie.js') });
        const sheets = [];
        for (const clip of clips) {
            const data = await page.evaluate(async ({ clip, SIZE, COLS, ROWS }) => {
                const container = document.getElementById('clip');
                const animation = lottie.loadAnimation({ container, renderer: 'svg', autoplay: false, loop: false, animationData: clip });
                await new Promise((resolve, reject) => {
                    animation.addEventListener('DOMLoaded', resolve);
                    animation.addEventListener('error', reject);
                });
                const sheet = document.createElement('canvas');
                sheet.width = SIZE * COLS;
                sheet.height = SIZE * ROWS;
                const ctx = sheet.getContext('2d');
                const frames = COLS * ROWS;
                const svg = container.querySelector('svg');
                svg.setAttribute('width', SIZE);
                svg.setAttribute('height', SIZE);
                const serializer = new XMLSerializer();
                const samples = new Set();
                for (let i = 0; i < frames; i++) {
                    animation.goToAndStop(i * animation.totalFrames / frames, true);
                    // Rasterize a standalone SVG snapshot, never a reused Lottie canvas.
                    // Each frame is composited into its own transparent tile exactly once.
                    const snapshot = serializer.serializeToString(svg);
                    const image = new Image();
                    const url = URL.createObjectURL(new Blob([snapshot], { type: 'image/svg+xml' }));
                    try {
                        image.src = url;
                        await image.decode();
                        ctx.drawImage(image, (i % COLS) * SIZE, Math.floor(i / COLS) * SIZE, SIZE, SIZE);
                        if (i % 8 === 0) {
                            const pixels = ctx.getImageData((i % COLS) * SIZE, Math.floor(i / COLS) * SIZE, SIZE, SIZE).data;
                            samples.add(pixels.join(','));
                        }
                    } finally { URL.revokeObjectURL(url); }
                }
                if (samples.size < 2) throw new Error('Missing animation frames');
                animation.destroy();
                return sheet.toDataURL('image/webp', .92);
            }, { clip, SIZE, COLS, ROWS });
            const [mime, payload] = data.split(',');
            if (mime !== 'data:image/webp;base64' || payload.length < 1000) throw new Error('Missing animation sheet');
            sheets.push(payload);
        }
        const body = sheets.map((sheet, i) => '    private static String clip' + i + '() {\n        return new StringBuilder(' + sheet.length + ')\n' + sheet.match(/.{1,12000}/g).map(chunk => '                .append("' + chunk + '")\n').join('') + '                .toString();\n    }\n').join('\n');
        fs.writeFileSync(path.join(dir, 'KawaiiFrames.java'), 'package app.morphe.extension.tiktok.adskip;\n\n// Generated from KawaiiLottieData.java by scripts/render-adskip-kawaii.cjs.\nfinal class KawaiiFrames {\n    static final int SIZE = ' + SIZE + ';\n    static final int COLUMNS = ' + COLS + ';\n    static final int ROWS = ' + ROWS + ';\n    private KawaiiFrames() {}\n    static String base64(int index) {\n        switch (index) {\n' + sheets.map((_, i) => '            case ' + i + ': return clip' + i + '();\n').join('') + '            default: throw new IllegalArgumentException("Invalid emoji index " + index);\n        }\n    }\n\n' + body + '}\n');
    } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
