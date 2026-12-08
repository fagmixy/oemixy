// app/src/main/assets/sources/akwam.js — Streamixy v2 Source for Akwam

const AKWAM_HOSTS = [
  "https://akwam.ss",
  "https://akwam.ee",
  "https://akwam.it",
  "https://old.akwam.ss"
];

const DEFAULT_HEADERS = {
  "User-Agent":
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
  "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
  "Accept-Language": "ar,en-US;q=0.9,en;q=0.8",
  "Referer": "https://akwam.ss/"
};

function resolveUrl(href, baseUrl = AKWAM_HOSTS[0]) {
  if (!href) return "";
  const clean = String(href).trim();
  if (/^https?:\/\//i.test(clean)) return clean;
  const root = String(baseUrl || AKWAM_HOSTS[0]).replace(/\/+$/, "");
  return `${root}/${clean.replace(/^\/+/, "")}`;
}

function cleanPoster(src) {
  if (!src) return "";
  const trimmed = String(src).trim();
  if (!trimmed || trimmed.includes("placeholder.png")) return "";
  return trimmed;
}

function parseHtmlDocument(html) {
  if (typeof DOMParser !== "undefined") {
    const parser = new DOMParser();
    const doc = parser.parseFromString(html, "text/html");
    return {
      querySelectorAll: (sel) => Array.from(doc.querySelectorAll(sel)),
      querySelector: (sel) => doc.querySelector(sel)
    };
  }
  return null;
}

async function fetchWithFailover(urlOrPath, { baseUrl, timeoutMs = 10000 } = {}) {
  const hosts = baseUrl ? [baseUrl, ...AKWAM_HOSTS.filter((h) => h !== baseUrl)] : AKWAM_HOSTS;
  let lastError = null;

  for (const host of hosts) {
    const target = resolveUrl(urlOrPath, host);
    const controller = typeof AbortController !== "undefined" ? new AbortController() : null;
    const timer = controller ? setTimeout(() => controller.abort(), timeoutMs) : null;

    try {
      const res = await fetch(target, {
        headers: { ...DEFAULT_HEADERS, Referer: `${host.replace(/\/+$/, "")}/` },
        signal: controller ? controller.signal : undefined
      });
      if (timer) clearTimeout(timer);
      if (!res.ok) throw new Error(`HTTP ${res.status} on ${target}`);
      const html = await res.text();
      return { html, baseUrl: host, url: target };
    } catch (err) {
      if (timer) clearTimeout(timer);
      lastError = err;
    }
  }

  throw lastError || new Error("Failed to fetch from Akwam hosts");
}

function extractArchiveFromDoc(doc, baseUrl) {
  const items = [];
  const boxes = doc.querySelectorAll(".widget-body .entry-box.entry-box-1");

  for (const box of boxes) {
    const linkEl = box.querySelector(".entry-image a.box") || box.querySelector(".entry-title a");
    const titleEl = box.querySelector(".entry-title a");
    const imgEl = box.querySelector(".entry-image img");

    const href = (linkEl?.getAttribute("href") || titleEl?.getAttribute("href") || "").trim();
    const title = (titleEl?.textContent || imgEl?.getAttribute("alt") || "")
      .replace(/\s+/g, " ")
      .trim();
    const poster = cleanPoster(imgEl?.getAttribute("data-src") || imgEl?.getAttribute("src"));
    const rating = box.querySelector(".labels .label.rating")?.textContent?.trim() || null;
    const quality = box.querySelector(".labels .label.quality")?.textContent?.trim() || null;
    const episodesHint = box.querySelector(".labels .label.series")?.textContent?.trim() || null;

    const tags = Array.from(box.querySelectorAll(".entry-body .badge"))
      .map((b) => (b.textContent || "").replace(/\s+/g, " ").trim())
      .filter(Boolean);

    const isSeries = href.includes("/series/") || Boolean(episodesHint);

    if (href && title) {
      items.push({
        id: href,
        source: "akwam",
        type: isSeries ? "series" : "movie",
        title,
        poster,
        rating,
        quality,
        episodesHint,
        tags,
        url: resolveUrl(href, baseUrl)
      });
    }
  }

  return items;
}

function extractSeriesFromDoc(doc, baseUrl) {
  const title = (doc.querySelector("h1.entry-title")?.textContent || "")
    .replace(/\s+/g, " ")
    .trim();
  const story = (
    doc.querySelector(".widget-body h2 > div")?.textContent ||
    doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
    ""
  )
    .replace(/\s+/g, " ")
    .trim();

  const coverImg = doc.querySelector(".movie-cover img");
  const poster = cleanPoster(coverImg?.getAttribute("data-src") || coverImg?.getAttribute("src"));

  const meta = {};
  for (const el of doc.querySelectorAll(".movie-cover .font-size-16")) {
    const line = (el.textContent || "").replace(/\s+/g, " ").trim();
    if (!line) continue;
    if (line.includes("اللغة")) meta.language = line;
    else if (line.includes("الترجمة")) meta.subtitles = line;
    else if (line.includes("الجودة")) meta.quality = line;
    else if (line.includes("الإنتاج")) meta.production = line;
    else if (line.includes("السنة")) meta.year = line;
    else if (line.includes("المدة")) meta.duration = line;
  }

  const episodes = [];
  const epRows = doc.querySelectorAll("#series-episodes .bg-primary2");
  epRows.forEach((row, index) => {
    const epLink = row.querySelector("h2.font-size-18 a");
    const href = (epLink?.getAttribute("href") || "").trim();
    const epTitle = (epLink?.textContent || "").replace(/\s+/g, " ").trim();
    const epImg = row.querySelector("img");
    const thumbnail =
      cleanPoster(epImg?.getAttribute("data-src") || epImg?.getAttribute("src")) || poster;

    if (href) {
      episodes.push({
        number: index + 1,
        title: epTitle || `الحلقة ${index + 1}`,
        path: href,
        url: resolveUrl(href, baseUrl),
        thumbnail
      });
    }
  });

  return {
    source: "akwam",
    type: "series",
    title,
    story,
    poster,
    meta,
    episodes
  };
}

function extractStreamsFromDoc(doc, baseUrl) {
  const streams = [];
  const seen = new Set();

  const candidates = doc.querySelectorAll(
    'a[href*="/download/"], a[href*="/watch/"], a[href*=".mp4"], a[href*=".mkv"], a[href*=".m3u8"], video source[src], iframe[src]'
  );

  for (const el of candidates) {
    const rawUrl = (el.getAttribute("href") || el.getAttribute("src") || "").trim();
    if (!rawUrl || rawUrl.startsWith("javascript:") || rawUrl.includes("aarems.org")) continue;

    const fullUrl = resolveUrl(rawUrl, baseUrl);
    if (seen.has(fullUrl)) continue;
    seen.add(fullUrl);

    const labelText = (el.textContent || el.getAttribute("title") || el.getAttribute("data-quality") || "")
      .replace(/\s+/g, " ")
      .trim();

    streams.push({
      name: labelText || "Akwam Link",
      url: fullUrl,
      isDirect: /\.(mp4|mkv|m3u8)(\?|$)/i.test(fullUrl)
    });
  }

  return streams;
}

const akwamSource = {
  id: "akwam",
  name: "أكوام",
  hosts: AKWAM_HOSTS,

  getSections() {
    return [
      { id: "home", label: "الرئيسية", path: "/" },
      { id: "movies", label: "أفلام", path: "/movies" },
      { id: "series", label: "مسلسلات", path: "/series" },
      { id: "movies-ar", label: "أفلام عربي", path: "/movies?section=29" },
      { id: "movies-en", label: "أفلام أجنبي", path: "/movies?section=30" },
      { id: "series-ar", label: "مسلسلات عربي", path: "/series?section=29" },
      { id: "series-en", label: "مسلسلات أجنبي", path: "/series?section=30" },
      { id: "series-tr", label: "مسلسلات تركي", path: "/series?section=32" },
      { id: "netflix", label: "NETFLIX", path: "/movies?category=72" }
    ];
  },

  buildSectionUrl(sectionOrPath, page = 1, baseUrl = AKWAM_HOSTS[0]) {
    const sections = this.getSections();
    const found = sections.find((s) => s.id === sectionOrPath);
    let rawPath = found ? found.path : sectionOrPath || "/";

    if (page > 1) {
      const sep = rawPath.includes("?") ? "&" : "?";
      rawPath = `${rawPath}${sep}page=${page}`;
    }
    return resolveUrl(rawPath, baseUrl);
  },

  async getItems({ section = "home", page = 1, baseUrl } = {}) {
    const targetUrl = this.buildSectionUrl(section, page, baseUrl);
    const { html, baseUrl: activeHost } = await fetchWithFailover(targetUrl, { baseUrl });
    const doc = parseHtmlDocument(html);
    if (!doc) return { items: [], baseUrl: activeHost, rawHtml: html };
    return {
      items: extractArchiveFromDoc(doc, activeHost),
      baseUrl: activeHost
    };
  },

  async search(query, { page = 1, baseUrl } = {}) {
    const q = encodeURIComponent(String(query || "").trim());
    const path = `/search?q=${q}${page > 1 ? `&page=${page}` : ""}`;
    const { html, baseUrl: activeHost } = await fetchWithFailover(path, { baseUrl });
    const doc = parseHtmlDocument(html);
    if (!doc) return { items: [], baseUrl: activeHost, rawHtml: html };
    return {
      items: extractArchiveFromDoc(doc, activeHost),
      baseUrl: activeHost
    };
  },

  async getDetails(urlOrPath, { baseUrl } = {}) {
    const { html, baseUrl: activeHost } = await fetchWithFailover(urlOrPath, { baseUrl });
    const doc = parseHtmlDocument(html);
    if (!doc) return { baseUrl: activeHost, rawHtml: html };

    if (doc.querySelector("#series-episodes")) {
      return extractSeriesFromDoc(doc, activeHost);
    }

    return {
      source: "akwam",
      type: "movie",
      title: (doc.querySelector("h1.entry-title")?.textContent || "").replace(/\s+/g, " ").trim(),
      story: (
        doc.querySelector(".widget-body h2 > div")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim(),
      poster: cleanPoster(
        doc.querySelector(".movie-cover img")?.getAttribute("data-src") ||
          doc.querySelector(".movie-cover img")?.getAttribute("src")
      ),
      streams: extractStreamsFromDoc(doc, activeHost),
      baseUrl: activeHost
    };
  },

  async getStreams(urlOrPath, { baseUrl } = {}) {
    const { html, baseUrl: activeHost } = await fetchWithFailover(urlOrPath, { baseUrl });
    const doc = parseHtmlDocument(html);
    if (!doc) return [];
    return extractStreamsFromDoc(doc, activeHost);
  }
};

export default akwamSource;
