// app/src/main/assets/sources/faselhd.js — Streamixy v2 Source for FaselHD

const FASELHD_HOSTS = [
  "https://www.faselhd.club",
  "https://faselhd.club",
  "https://www.faselhd.cc",
  "https://faselhd.one"
];

const DEFAULT_HEADERS = {
  "User-Agent":
    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
  "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
  "Accept-Language": "ar,en-US;q=0.9,en;q=0.8",
  "Referer": "https://www.faselhd.club/"
};

function resolveUrl(href, baseUrl = FASELHD_HOSTS[0]) {
  if (!href) return "";
  const clean = String(href).trim();
  if (/^https?:\/\//i.test(clean)) return clean;
  const root = String(baseUrl || FASELHD_HOSTS[0]).replace(/\/+$/, "");
  return `${root}/${clean.replace(/^\/+/, "")}`;
}

function cleanPoster(src) {
  if (!src) return "";
  const trimmed = String(src).trim();
  if (!trimmed || trimmed.includes("placeholder") || trimmed.includes("blank.gif")) return "";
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
  const hosts = baseUrl ? [baseUrl, ...FASELHD_HOSTS.filter((h) => h !== baseUrl)] : FASELHD_HOSTS;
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

  throw lastError || new Error("Failed to fetch from FaselHD hosts");
}

function extractArchiveFromDoc(doc, baseUrl) {
  const items = [];
  const cards = doc.querySelectorAll(
    ".postDiv, .movieArticle, .block-post, article.post, .col-xl-2 .post-box"
  );

  for (const card of cards) {
    const linkEl = card.querySelector("a[href*='/movies/'], a[href*='/series/'], a[href*='/anime/'], a");
    const titleEl = card.querySelector(".h1, .title, h2, h3, .post-title");
    const imgEl = card.querySelector("img");

    const href = (linkEl?.getAttribute("href") || "").trim();
    const title = (
      titleEl?.textContent ||
      imgEl?.getAttribute("alt") ||
      linkEl?.getAttribute("title") ||
      ""
    )
      .replace(/\s+/g, " ")
      .trim();

    const poster = cleanPoster(
      imgEl?.getAttribute("data-src") || imgEl?.getAttribute("data-lazy-src") || imgEl?.getAttribute("src")
    );

    const rating =
      card.querySelector(".rate, .rating, .imdb")?.textContent?.replace(/\s+/g, " ").trim() || null;
    const quality =
      card.querySelector(".quality, .label-quality, .badge")?.textContent?.replace(/\s+/g, " ").trim() ||
      null;

    const isSeries =
      href.includes("/series/") ||
      href.includes("/anime/") ||
      /مسلسل|أنمي|موسم|حلقة/i.test(title);

    if (href && title) {
      items.push({
        id: href,
        source: "faselhd",
        type: isSeries ? "series" : "movie",
        title,
        poster,
        rating,
        quality,
        episodesHint: null,
        tags: [],
        url: resolveUrl(href, baseUrl)
      });
    }
  }

  return items;
}

function extractSeriesFromDoc(doc, baseUrl) {
  const title = (
    doc.querySelector("h1.title, h1.entry-title, .single-title h1, h1")?.textContent || ""
  )
    .replace(/\s+/g, " ")
    .trim();

  const story = (
    doc.querySelector(".story, .post-content p, .description, meta[name='description']")?.textContent ||
    doc.querySelector("meta[name='description']")?.getAttribute("content") ||
    ""
  )
    .replace(/\s+/g, " ")
    .trim();

  const coverImg = doc.querySelector(".poster img, .movie-poster img, .single-poster img, img");
  const poster = cleanPoster(
    coverImg?.getAttribute("data-src") || coverImg?.getAttribute("src")
  );

  const episodes = [];
  const epLinks = doc.querySelectorAll(
    "#EPList a, .epAll a, .episodes-list a, a[href*='/episodes/']"
  );

  epLinks.forEach((a, idx) => {
    const href = (a.getAttribute("href") || "").trim();
    const epTitle = (a.textContent || a.getAttribute("title") || "").replace(/\s+/g, " ").trim();
    if (href) {
      episodes.push({
        number: idx + 1,
        title: epTitle || `الحلقة ${idx + 1}`,
        path: href,
        url: resolveUrl(href, baseUrl),
        thumbnail: poster
      });
    }
  });

  return {
    source: "faselhd",
    type: "series",
    title,
    story,
    poster,
    meta: {},
    episodes
  };
}

function extractStreamsFromDoc(doc, baseUrl) {
  const streams = [];
  const seen = new Set();

  const serverButtons = doc.querySelectorAll(
    ".server-btn, .servers-list li, [data-url], [data-link], [data-src], iframe[src], video source[src], a[href*='.mp4'], a[href*='.m3u8']"
  );

  for (const el of serverButtons) {
    const rawUrl = (
      el.getAttribute("data-url") ||
      el.getAttribute("data-link") ||
      el.getAttribute("data-src") ||
      el.getAttribute("src") ||
      el.getAttribute("href") ||
      ""
    ).trim();

    if (!rawUrl || rawUrl.startsWith("javascript:") || rawUrl === "#") continue;

    const fullUrl = resolveUrl(rawUrl, baseUrl);
    if (seen.has(fullUrl)) continue;
    seen.add(fullUrl);

    const name = (el.textContent || el.getAttribute("title") || "FaselHD Server")
      .replace(/\s+/g, " ")
      .trim();

    streams.push({
      name,
      url: fullUrl,
      isDirect: /\.(mp4|mkv|m3u8)(\?|$)/i.test(fullUrl)
    });
  }

  return streams;
}

const faselhdSource = {
  id: "faselhd",
  name: "فاصل إعلاني",
  hosts: FASELHD_HOSTS,

  getSections() {
    return [
      { id: "home", label: "الرئيسية", path: "/" },
      { id: "movies", label: "أفلام", path: "/movies" },
      { id: "series", label: "مسلسلات", path: "/series" },
      { id: "anime", label: "أنمي", path: "/anime" }
    ];
  },

  buildSectionUrl(sectionOrPath, page = 1, baseUrl = FASELHD_HOSTS[0]) {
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
    const path = `/?s=${q}${page > 1 ? `&paged=${page}` : ""}`;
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

    const seriesData = extractSeriesFromDoc(doc, activeHost);
    if (seriesData.episodes.length > 0) {
      return { ...seriesData, baseUrl: activeHost };
    }

    return {
      source: "faselhd",
      type: "movie",
      title: seriesData.title,
      story: seriesData.story,
      poster: seriesData.poster,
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

export default faselhdSource;
