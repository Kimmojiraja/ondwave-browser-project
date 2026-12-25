#!/usr/bin/env node
// Merges the wrapper's base uBlock Origin + Brave resources (matching the pinned
// io.github.mlm-games:adblock AAR version in app/build.gradle.kts) with Brave's
// official MPL-2.0 adblock-resources dist/resources.json (consent-rr cookie banner
// rejectors and updated Brave video/unbreak resources).
//
// Zero external npm dependencies. Output is written atomically to
// app/src/main/assets/adblock/resources.json (gitignored). On network failure
// without --strict, removes any partial output and exits 0 so Gradle cleanly
// falls back to the 208-resource resources.json bundled inside the AAR.

const fs = require('fs');
const https = require('https');
const path = require('path');

const root = path.resolve(__dirname, '..');
const gradlePath = path.join(root, 'app', 'build.gradle.kts');
const outPath = path.join(root, 'app', 'src', 'main', 'assets', 'adblock', 'resources.json');
const strict = process.argv.includes('--strict');
const ALLOWED_KEYS = new Set(['name', 'aliases', 'kind', 'content', 'dependencies']);
const REQUIRED_CORE = [
  'empty',
  'noop.js',
  '1x1.gif',
  'set-constant.js',
  'abort-on-property-read.js',
  'json-prune.js',
  'brave-fix.js',
  'google-ima.js',
  'googlesyndication_adsbygoogle.js'
];
const BRAVE_RESOURCES_URL =
  'https://raw.githubusercontent.com/brave/adblock-resources/master/dist/resources.json';
const BASE64_RE = /^[A-Za-z0-9+/]*={0,2}$/;

function readWrapperVersion() {
  const gradle = fs.readFileSync(gradlePath, 'utf8');
  const m = gradle.match(/io\.github\.mlm-games:adblock:([0-9]+\.[0-9]+\.[0-9]+)/);
  if (!m) {
    throw new Error('Could not find io.github.mlm-games:adblock version in app/build.gradle.kts');
  }
  return m[1];
}

function fetchText(url, redirectsLeft = 3) {
  return new Promise((resolve, reject) => {
    const req = https.get(
      url,
      {
        headers: {
          'User-Agent': 'ondwave-build/1.0',
          Accept: 'application/json'
        },
        timeout: 25000
      },
      (res) => {
        if (
          res.statusCode >= 300 &&
          res.statusCode < 400 &&
          res.headers.location &&
          redirectsLeft > 0
        ) {
          res.resume();
          const next = new URL(res.headers.location, url).toString();
          resolve(fetchText(next, redirectsLeft - 1));
          return;
        }
        if (res.statusCode !== 200) {
          res.resume();
          reject(new Error(`HTTP ${res.statusCode} for ${url}`));
          return;
        }
        const chunks = [];
        res.on('data', (c) => chunks.push(c));
        res.on('end', () => resolve(Buffer.concat(chunks).toString('utf8')));
      }
    );
    req.on('timeout', () => {
      req.destroy(new Error(`Timeout fetching ${url}`));
    });
    req.on('error', reject);
  });
}

function sanitizeResource(raw) {
  if (!raw || typeof raw !== 'object') return null;
  if (typeof raw.name !== 'string' || !raw.name.trim()) return null;
  if (!raw.kind || typeof raw.kind !== 'object' || typeof raw.kind.mime !== 'string' || !raw.kind.mime.trim()) {
    return null;
  }
  if (typeof raw.content !== 'string') return null;
  const compactContent = raw.content.replace(/\s+/g, '');
  if (!BASE64_RE.test(compactContent)) return null;

  const aliases = Array.isArray(raw.aliases)
    ? raw.aliases.filter((a) => typeof a === 'string' && a.trim())
    : [];

  const out = {
    name: raw.name,
    aliases,
    kind: { mime: raw.kind.mime },
    content: compactContent
  };
  if (Array.isArray(raw.dependencies)) {
    const deps = raw.dependencies.filter((d) => typeof d === 'string' && d.trim());
    if (deps.length > 0) out.dependencies = deps;
  }
  // Reject unexpected schema changes early instead of producing a file adblock-rust drops.
  for (const key of Object.keys(out)) {
    if (!ALLOWED_KEYS.has(key)) return null;
  }
  return out;
}

function cleanupPartial(target) {
  try {
    if (fs.existsSync(target)) fs.unlinkSync(target);
  } catch (_) {}
}

async function main() {
  const version = readWrapperVersion();
  const baseUrl =
    `https://raw.githubusercontent.com/mlm-games/adblock-rs-kt-wrapper/${version}` +
    '/adblock/src/main/assets/adblock/resources.json';

  console.log(`Fetching base resources for adblock wrapper v${version}...`);
  const [baseText, braveText] = await Promise.all([
    fetchText(baseUrl),
    fetchText(BRAVE_RESOURCES_URL)
  ]);

  const baseRaw = JSON.parse(baseText);
  const braveRaw = JSON.parse(braveText);
  if (!Array.isArray(baseRaw) || baseRaw.length < 150) {
    throw new Error(`Base resources.json looks incomplete (count=${Array.isArray(baseRaw) ? baseRaw.length : 'non-array'})`);
  }
  if (!Array.isArray(braveRaw) || braveRaw.length < 20) {
    throw new Error(`Brave resources.json looks incomplete (count=${Array.isArray(braveRaw) ? braveRaw.length : 'non-array'})`);
  }

  const byName = new Map();
  let skippedBase = 0;
  for (const entry of baseRaw) {
    const clean = sanitizeResource(entry);
    if (!clean) {
      skippedBase++;
      continue;
    }
    byName.set(clean.name, clean);
  }

  for (const reqName of REQUIRED_CORE) {
    if (!byName.has(reqName)) {
      throw new Error(`Merged base missing required core resource: ${reqName}`);
    }
  }

  let addedFromBrave = 0;
  let updatedFromBrave = 0;
  let skippedBrave = 0;
  for (const entry of braveRaw) {
    const clean = sanitizeResource(entry);
    if (!clean) {
      skippedBrave++;
      continue;
    }
    const existing = byName.get(clean.name);
    if (!existing) {
      byName.set(clean.name, clean);
      addedFromBrave++;
    } else if (existing.content !== clean.content && !clean.name.endsWith('.fn')) {
      // Refresh Brave-owned scripts while preserving base aliases/dependencies.
      const mergedAliases = Array.from(new Set([...existing.aliases, ...clean.aliases]));
      const updated = {
        name: existing.name,
        aliases: mergedAliases,
        kind: clean.kind,
        content: clean.content
      };
      if (existing.dependencies) updated.dependencies = existing.dependencies;
      byName.set(clean.name, updated);
      updatedFromBrave++;
    }
  }

  const merged = Array.from(byName.values());
  if (merged.length < baseRaw.length) {
    throw new Error(`Refusing to downgrade resource count (${merged.length} < ${baseRaw.length})`);
  }

  const payload = JSON.stringify(merged);
  // Sanity check that our output round-trips cleanly.
  JSON.parse(payload);

  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  const tmpPath = `${outPath}.tmp`;
  fs.writeFileSync(tmpPath, payload, 'utf8');
  fs.renameSync(tmpPath, outPath);

  console.log(
    `Merged adblock resources: total=${merged.length} ` +
      `(base=${baseRaw.length}, +${addedFromBrave} new Brave, ${updatedFromBrave} updated Brave, ` +
      `skipped=${skippedBase}/${skippedBrave}, size=${(Buffer.byteLength(payload) / 1024).toFixed(1)} KB)`
  );
}

main().catch((err) => {
  cleanupPartial(`${outPath}.tmp`);
  if (strict) {
    console.error(`ERROR: Failed to merge adblock resources: ${err.message}`);
    process.exit(1);
  }
  // Remove any stale partial file so Gradle cleanly merges the AAR's built-in 208 resources.
  cleanupPartial(outPath);
  console.warn(`WARN: Could not merge Brave resources (${err.message}); falling back to AAR built-in resources.json`);
  process.exit(0);
});
