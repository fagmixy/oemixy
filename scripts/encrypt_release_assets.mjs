#!/usr/bin/env node
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';

const MAGIC = Buffer.from('OEMXENC1', 'ascii');

function parseArgs(argv) {
  const opts = { assetsDir: path.resolve('app/src/main/assets'), dryRun: false };
  for (let i = 2; i < argv.length; i++) {
    if (argv[i] === '--assets-dir' && argv[i + 1]) {
      opts.assetsDir = path.resolve(argv[++i]);
    } else if (argv[i] === '--dry-run') {
      opts.dryRun = true;
    }
  }
  return opts;
}

export function encryptBufferAesGcm(plainBuf, oeKey) {
  if (plainBuf.subarray(0, MAGIC.length).equals(MAGIC)) {
    return plainBuf;
  }
  const aesKey = crypto.createHash('sha256').update(oeKey, 'utf8').digest();
  const iv = crypto.randomBytes(12);
  const cipher = crypto.createCipheriv('aes-256-gcm', aesKey, iv);
  const encrypted = Buffer.concat([cipher.update(plainBuf), cipher.final()]);
  const tag = cipher.getAuthTag();
  return Buffer.concat([MAGIC, iv, encrypted, tag]);
}

export function decryptBufferAesGcm(encBuf, oeKey) {
  if (!encBuf.subarray(0, MAGIC.length).equals(MAGIC)) {
    return encBuf;
  }
  const aesKey = crypto.createHash('sha256').update(oeKey, 'utf8').digest();
  const iv = encBuf.subarray(MAGIC.length, MAGIC.length + 12);
  const tag = encBuf.subarray(encBuf.length - 16);
  const ciphertext = encBuf.subarray(MAGIC.length + 12, encBuf.length - 16);
  const decipher = crypto.createDecipheriv('aes-256-gcm', aesKey, iv);
  decipher.setAuthTag(tag);
  return Buffer.concat([decipher.update(ciphertext), decipher.final()]);
}

function appendGithubEnv(name, value) {
  const envFile = process.env.GITHUB_ENV;
  if (!envFile || !value) return;
  fs.appendFileSync(envFile, `${name}=${value}\n`, 'utf8');
}

function main() {
  const oeKey = (process.env.OE_KEY || '').trim();
  if (!oeKey) {
    console.error('ERROR: OE_KEY environment variable / GitHub Secret is missing or empty.');
    process.exit(1);
  }

  const { assetsDir, dryRun } = parseArgs(process.argv);
  const showboxPath = path.join(assetsDir, 'sources', 'showbox.js');
  const teleboxPath = path.join(assetsDir, 'sources', 'telebox.js');
  const indexPath = path.join(assetsDir, 'index.html');

  let febboxToken = (process.env.FEBBOX_UI_TOKEN || '').trim();
  let teleboxToken = (process.env.TELEBOX_TOKEN || '').trim();

  if (fs.existsSync(showboxPath)) {
    let sb = fs.readFileSync(showboxPath, 'utf8');
    if (!febboxToken) {
      const m = sb.match(/DEFAULT_FEBBOX_TOKEN\s*=\s*"([^"]+)"/);
      if (m) febboxToken = m[1];
    }
    sb = sb.replace(/(const\s+DEFAULT_FEBBOX_TOKEN\s*=\s*\n?\s*)"[^"]*"/, '$1""');
    if (!dryRun) fs.writeFileSync(showboxPath, sb, 'utf8');
  }

  if (fs.existsSync(teleboxPath)) {
    let tb = fs.readFileSync(teleboxPath, 'utf8');
    if (!teleboxToken) {
      const m = tb.match(/DEFAULT_TOKEN\s*=\s*"([^"]+)"/);
      if (m) teleboxToken = m[1];
    }
    tb = tb.replace(/(const\s+DEFAULT_TOKEN\s*=\s*)"[^"]*"/, '$1""');
    if (!dryRun) fs.writeFileSync(teleboxPath, tb, 'utf8');
  }

  if (fs.existsSync(indexPath)) {
    let html = fs.readFileSync(indexPath, 'utf8');
    html = html.replace(
      /(const\s+TOKEN_SOURCE_DEFAULTS\s*=\s*\{[\s\S]*?\};)/,
      (block) => block
        .replace(/(showbox:\s*)"[^"]*"/, '$1""')
        .replace(/(telebox:\s*)"[^"]*"/, '$1""')
    );
    if (!dryRun) fs.writeFileSync(indexPath, html, 'utf8');
  }

  if (febboxToken) appendGithubEnv('FEBBOX_UI_TOKEN', febboxToken);
  if (teleboxToken) appendGithubEnv('TELEBOX_TOKEN', teleboxToken);

  const targets = [];
  if (fs.existsSync(indexPath)) targets.push(indexPath);
  const sourcesDir = path.join(assetsDir, 'sources');
  if (fs.existsSync(sourcesDir)) {
    for (const f of fs.readdirSync(sourcesDir)) {
      if (f.endsWith('.js')) targets.push(path.join(sourcesDir, f));
    }
  }

  let encryptedCount = 0;
  for (const filePath of targets) {
    const plain = fs.readFileSync(filePath);
    const encrypted = encryptBufferAesGcm(plain, oeKey);
    if (!dryRun) fs.writeFileSync(filePath, encrypted);
    encryptedCount++;
  }

  console.log(`Encrypted ${encryptedCount} asset file(s) with AES-256-GCM using OE_KEY.`);
}

const isCli = process.argv[1] && path.resolve(process.argv[1]) === path.resolve(new URL(import.meta.url).pathname);
if (isCli) main();
