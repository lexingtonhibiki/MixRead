import { build } from 'esbuild';
import { mkdir, copyFile, readdir, stat, writeFile, rm, readFile } from 'node:fs/promises';
import { resolve, dirname, relative, extname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { deflateSync } from 'node:zlib';

const __dirname = dirname(fileURLToPath(import.meta.url));
const rootDir = resolve(__dirname, '..');
const distDir = resolve(rootDir, 'dist');
const iconsDir = resolve(distDir, 'icons');

/**
 * Generates a crisp minimal RGBA PNG icon (calm editorial slate tile with subtle ivory "M" glyph)
 * using only Node's built-in zlib so the build has zero native/image dependencies.
 */
function createMinimalIconPng(size) {
  const pixels = Buffer.alloc(size * size * 4);
  const bg = [38, 45, 56, 255];      // calm editorial ink slate
  const border = [64, 76, 94, 255];  // soft frame
  const fg = [244, 241, 234, 255];   // warm paper ivory
  const accent = [184, 152, 102, 255]; // understated gold underline

  const radius = Math.max(2, Math.round(size * 0.18));
  const stroke = Math.max(1.5, size * 0.11);

  for (let y = 0; y < size; y++) {
    for (let x = 0; x < size; x++) {
      const idx = (y * size + x) * 4;
      // Rounded square mask
      const dx = Math.max(radius - x, 0, x - (size - 1 - radius));
      const dy = Math.max(radius - y, 0, y - (size - 1 - radius));
      const dist = Math.hypot(dx, dy);
      if (dist > radius + 0.5) {
        pixels[idx + 3] = 0;
        continue;
      }

      let color = dist > radius - 1 ? border : bg;

      // Normalized coordinates [0, 1]
      const nx = x / (size - 1);
      const ny = y / (size - 1);

      // Editorial "M" monogram
      const inVerticalBounds = ny >= 0.24 && ny <= 0.72;
      const leftStem = Math.abs(nx - 0.27) <= stroke / size / 1.8 && inVerticalBounds;
      const rightStem = Math.abs(nx - 0.73) <= stroke / size / 1.8 && inVerticalBounds;
      const leftDiag =
        ny >= 0.24 &&
        ny <= 0.56 &&
        nx >= 0.27 &&
        nx <= 0.5 &&
        Math.abs((nx - 0.27) / 0.23 - (ny - 0.24) / 0.30) <= stroke / size * 2.1;
      const rightDiag =
        ny >= 0.24 &&
        ny <= 0.56 &&
        nx >= 0.5 &&
        nx <= 0.73 &&
        Math.abs((0.73 - nx) / 0.23 - (ny - 0.24) / 0.30) <= stroke / size * 2.1;

      const underline = ny >= 0.78 && ny <= 0.83 && nx >= 0.26 && nx <= 0.74;

      if (leftStem || rightStem || leftDiag || rightDiag) {
        color = fg;
      } else if (underline) {
        color = accent;
      }

      pixels[idx] = color[0];
      pixels[idx + 1] = color[1];
      pixels[idx + 2] = color[2];
      pixels[idx + 3] = color[3];
    }
  }

  return encodePng(size, size, pixels);
}

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i++) {
    c ^= buf[i];
    for (let k = 0; k < 8; k++) {
      c = (c >>> 1) ^ (0xedb88320 & -(c & 1));
    }
  }
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, data) {
  const typeBuf = Buffer.from(type, 'ascii');
  const lenBuf = Buffer.alloc(4);
  lenBuf.writeUInt32BE(data.length, 0);
  const crcBuf = Buffer.alloc(4);
  crcBuf.writeUInt32BE(crc32(Buffer.concat([typeBuf, data])), 0);
  return Buffer.concat([lenBuf, typeBuf, data, crcBuf]);
}

function encodePng(width, height, rgba) {
  const signature = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  ihdr[10] = 0;
  ihdr[11] = 0;
  ihdr[12] = 0;

  const stride = width * 4;
  const raw = Buffer.alloc((stride + 1) * height);
  for (let y = 0; y < height; y++) {
    const rowStart = y * (stride + 1);
    raw[rowStart] = 0; // filter None
    rgba.copy(raw, rowStart + 1, y * stride, (y + 1) * stride);
  }

  const compressed = deflateSync(raw, { level: 9 });
  return Buffer.concat([
    signature,
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', compressed),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}

async function listFilesRecursive(dir) {
  const entries = await readdir(dir, { withFileTypes: true });
  const files = [];
  for (const entry of entries) {
    const full = resolve(dir, entry.name);
    if (entry.isDirectory()) {
      files.push(...(await listFilesRecursive(full)));
    } else {
      files.push(full);
    }
  }
  return files;
}

function formatKb(bytes) {
  return `${(bytes / 1024).toFixed(2)} KB`;
}

async function main() {
  await rm(distDir, { recursive: true, force: true });
  await mkdir(iconsDir, { recursive: true });

  const commonBuildOptions = {
    bundle: true,
    minify: true,
    target: ['es2022', 'chrome114', 'firefox121'],
    sourcemap: false,
    legalComments: 'none',
    metafile: true,
    logLevel: 'info',
  };

  const [contentRes, bgRes, popupRes, optionsRes] = await Promise.all([
    build({
      ...commonBuildOptions,
      entryPoints: [resolve(rootDir, 'src/content/index.ts')],
      outfile: resolve(distDir, 'content.js'),
      format: 'iife',
    }),
    build({
      ...commonBuildOptions,
      entryPoints: [resolve(rootDir, 'src/background/index.ts')],
      outfile: resolve(distDir, 'background.js'),
      format: 'esm',
    }),
    build({
      ...commonBuildOptions,
      entryPoints: [resolve(rootDir, 'src/popup/popup.ts')],
      outfile: resolve(distDir, 'popup.js'),
      format: 'iife',
    }),
    build({
      ...commonBuildOptions,
      entryPoints: [resolve(rootDir, 'src/options/options.ts')],
      outfile: resolve(distDir, 'options.js'),
      format: 'iife',
    }),
  ]);

  const staticCopies = [
    ['manifest.json', 'manifest.json'],
    ['src/content/styles.css', 'content.css'],
    ['src/popup/index.html', 'popup.html'],
    ['src/popup/popup.css', 'popup.css'],
    ['src/options/index.html', 'options.html'],
    ['src/options/options.css', 'options.css'],
  ];

  await Promise.all(
    staticCopies.map(([srcRel, dstRel]) =>
      copyFile(resolve(rootDir, srcRel), resolve(distDir, dstRel)),
    ),
  );

  await Promise.all([
    writeFile(resolve(iconsDir, 'icon16.png'), createMinimalIconPng(16)),
    writeFile(resolve(iconsDir, 'icon48.png'), createMinimalIconPng(48)),
    writeFile(resolve(iconsDir, 'icon128.png'), createMinimalIconPng(128)),
  ]);

  // Verify manifest JSON & required dist assets exist and are non-empty
  const requiredOutputs = [
    'manifest.json',
    'content.js',
    'content.css',
    'background.js',
    'popup.html',
    'popup.js',
    'popup.css',
    'options.html',
    'options.js',
    'options.css',
    'icons/icon16.png',
    'icons/icon48.png',
    'icons/icon128.png',
  ];
  for (const rel of requiredOutputs) {
    const info = await stat(resolve(distDir, rel));
    if (info.size <= 0) {
      throw new Error(`Required extension build asset is empty: ${rel}`);
    }
  }
  const parsedManifest = JSON.parse(await readFile(resolve(distDir, 'manifest.json'), 'utf8'));
  if (parsedManifest.manifest_version !== 3) {
    throw new Error(`Expected MV3 manifest_version=3, got ${parsedManifest.manifest_version}`);
  }

  // Extract lexicon input share from esbuild metafiles for transparent reporting
  const lexiconBytesByBundle = {};
  for (const [label, res] of [
    ['content.js', contentRes],
    ['background.js', bgRes],
    ['popup.js', popupRes],
    ['options.js', optionsRes],
  ]) {
    const outputs = Object.values(res.metafile?.outputs ?? {});
    const firstOut = outputs[0];
    const inputs = firstOut?.inputs ?? {};
    const lexEntry = Object.entries(inputs).find(([k]) => k.replaceAll('\\', '/').endsWith('src/core/lexicon.ts'));
    if (lexEntry) {
      lexiconBytesByBundle[label] = lexEntry[1].bytesInOutput;
    }
  }

  const allFiles = (await listFilesRecursive(distDir)).sort();
  let totalBytes = 0;
  const categoryTotals = { js: 0, css: 0, html: 0, json: 0, png: 0, other: 0 };

  console.log('\nMixRead v3 Extension Build Output (dist/):');
  for (const file of allFiles) {
    const info = await stat(file);
    totalBytes += info.size;
    const rel = relative(distDir, file).replaceAll('\\', '/');
    const ext = extname(rel).slice(1).toLowerCase();
    if (ext in categoryTotals) {
      categoryTotals[ext] += info.size;
    } else {
      categoryTotals.other += info.size;
    }
    const lexNote = lexiconBytesByBundle[rel]
      ? `  [lexicon: ${lexiconBytesByBundle[rel]} B / ${formatKb(lexiconBytesByBundle[rel])}]`
      : '';
    console.log(`  ${rel.padEnd(22)} ${String(info.size).padStart(7)} bytes (${formatKb(info.size)})${lexNote}`);
  }

  const lexiconTotal = Object.values(lexiconBytesByBundle).reduce((a, b) => a + b, 0);
  const jsCodeOnly = Math.max(0, categoryTotals.js - lexiconTotal);

  console.log('\nCategory Breakdown:');
  console.log(`  JS (code only)         ${String(jsCodeOnly).padStart(7)} bytes (${formatKb(jsCodeOnly)})`);
  console.log(`  JS (lexicon data)      ${String(lexiconTotal).padStart(7)} bytes (${formatKb(lexiconTotal)})`);
  console.log(`  CSS                    ${String(categoryTotals.css).padStart(7)} bytes (${formatKb(categoryTotals.css)})`);
  console.log(`  HTML                   ${String(categoryTotals.html).padStart(7)} bytes (${formatKb(categoryTotals.html)})`);
  console.log(`  Manifest + Icons       ${String(categoryTotals.json + categoryTotals.png).padStart(7)} bytes (${formatKb(categoryTotals.json + categoryTotals.png)})`);
  console.log(`  TOTAL                  ${String(totalBytes).padStart(7)} bytes (${formatKb(totalBytes)})`);
}

main().catch((err) => {
  console.error(err);
  process.exitCode = 1;
});
