import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import dns from 'node:dns/promises';
import net from 'node:net';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ASSETS_DIR = path.join(__dirname, 'app', 'src', 'main', 'assets');
const PORT = 3000;
const HOST = '0.0.0.0';

const MIME_TYPES = {
  '.html': 'text/html; charset=utf-8',
  '.js': 'application/javascript; charset=utf-8',
  '.json': 'application/json; charset=utf-8',
  '.css': 'text/css; charset=utf-8',
  '.png': 'image/png',
  '.jpg': 'image/jpeg',
  '.jpeg': 'image/jpeg',
  '.webp': 'image/webp',
  '.svg': 'image/svg+xml'
};

function isPrivateIp(ip) {
  if (net.isIPv4(ip)) {
    const parts = ip.split('.').map(Number);
    if (parts[0] === 10 || parts[0] === 127 || parts[0] === 0) return true;
    if (parts[0] === 169 && parts[1] === 254) return true;
    if (parts[0] === 172 && parts[1] >= 16 && parts[1] <= 31) return true;
    if (parts[0] === 192 && parts[1] === 168) return true;
    return false;
  }
  if (net.isIPv6(ip)) {
    const lower = ip.toLowerCase();
    return lower === '::1' || lower.startsWith('fc') || lower.startsWith('fd') || lower.startsWith('fe80');
  }
  return true;
}

async function assertPublicHttpUrl(rawUrl) {
  const parsed = new URL(rawUrl);
  if (parsed.protocol !== 'http:' && parsed.protocol !== 'https:') {
    throw new Error('Only HTTP/HTTPS URLs are allowed');
  }
  const hostname = parsed.hostname;
  if (!hostname || hostname === 'localhost') {
    throw new Error('Blocked host');
  }
  if (net.isIP(hostname)) {
    if (isPrivateIp(hostname)) throw new Error('Blocked private IP');
  } else {
    const records = await dns.lookup(hostname, { all: true });
    if (!records.length || records.some((r) => isPrivateIp(r.address))) {
      throw new Error('Blocked private address');
    }
  }
  return parsed;
}

function readJsonBody(req) {
  return new Promise((resolve, reject) => {
    let raw = '';
    req.on('data', (chunk) => {
      raw += chunk;
      if (raw.length > 1024 * 1024) {
        reject(new Error('Body too large'));
        req.destroy();
      }
    });
    req.on('end', () => {
      try {
        resolve(raw ? JSON.parse(raw) : {});
      } catch (e) {
        reject(e);
      }
    });
    req.on('error', reject);
  });
}

const server = http.createServer(async (req, res) => {
  const reqUrl = new URL(req.url || '/', `http://${req.headers.host || 'localhost'}`);

  if (reqUrl.pathname === '/api/fetch' && req.method === 'POST') {
    try {
      const payload = await readJsonBody(req);
      const targetUrl = String(payload.url || '');
      await assertPublicHttpUrl(targetUrl);

      const rawHeaders = payload.headers && typeof payload.headers === 'object' ? payload.headers : {};
      const cleanHeaders = {};
      let timeoutMs = 12000;
      let postBody = payload.body;
      for (const [k, v] of Object.entries(rawHeaders)) {
        if (k.toLowerCase() === 'x-timeout-ms') timeoutMs = Math.min(Math.max(Number(v) || 12000, 2500), 25000);
        else if (k.toLowerCase() === 'x-body' && !postBody) postBody = v;
        else if (!k.toLowerCase().startsWith('x-use-') && !k.toLowerCase().startsWith('x-return-')) cleanHeaders[k] = v;
      }

      const controller = new AbortController();
      const timer = setTimeout(() => controller.abort(), timeoutMs);
      const upstream = await fetch(targetUrl, {
        method: payload.method === 'POST' ? 'POST' : 'GET',
        headers: {
          'User-Agent':
            'Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36',
          ...cleanHeaders
        },
        body: payload.method === 'POST' && postBody ? String(postBody) : undefined,
        signal: controller.signal
      });
      clearTimeout(timer);

      const text = await upstream.text();
      const setCookies = upstream.headers.getSetCookie ? upstream.headers.getSetCookie().map((c) => c.split(';')[0]).join('; ') : '';
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(
        JSON.stringify({
          ok: upstream.ok,
          status: upstream.status,
          url: upstream.url || targetUrl,
          cookies: setCookies,
          body: text
        })
      );
    } catch (err) {
      res.writeHead(200, { 'Content-Type': 'application/json; charset=utf-8' });
      res.end(
        JSON.stringify({
          ok: false,
          status: 0,
          body: '',
          error: err instanceof Error ? err.message : 'Fetch error'
        })
      );
    }
    return;
  }

  let relPath = decodeURIComponent(reqUrl.pathname).replace(/^\/+/, '');
  if (!relPath) relPath = 'index.html';

  const filePath = path.resolve(ASSETS_DIR, relPath);
  if (!filePath.startsWith(ASSETS_DIR + path.sep) && filePath !== ASSETS_DIR) {
    res.writeHead(403);
    res.end('Forbidden');
    return;
  }

  fs.readFile(filePath, (err, data) => {
    if (err) {
      res.writeHead(404, { 'Content-Type': 'text/plain; charset=utf-8' });
      res.end('Not Found');
      return;
    }
    const ext = path.extname(filePath).toLowerCase();
    res.writeHead(200, {
      'Content-Type': MIME_TYPES[ext] || 'application/octet-stream',
      'Cache-Control': 'no-cache'
    });
    res.end(data);
  });
});

server.listen(PORT, HOST, () => {
  console.log(`Streamixy preview server running at http://${HOST}:${PORT}`);
});
