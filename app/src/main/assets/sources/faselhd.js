(function () {
  const HOSTS = [
    "https://www.faselhd.cc",
    "https://faselhd.club",
    "https://www.faselhd.club",
    "https://faselhd.one",
    "https://web18.faselhd.club"
  ];

  const HOST_CACHE_KEY = "oemixy_fasel_host_v1";
  const SEC_CACHE_KEY = "oemixy_fasel_secs_v1";
  const DAY_MS = 24 * 60 * 60 * 1000;

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="14" fill="#3b2d12" stroke="#f5b942" stroke-width="2"/><rect x="16" y="20" width="32" height="24" rx="4" fill="none" stroke="#f5b942" stroke-width="3"/><path d="M28 27v10l10-5-10-5z" fill="#f5b942"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "جميع الأفلام", path: "/movies" },
    { id: "movies-top", title: "الأفلام الأعلى تقييماً", path: "/movies_top_votes" },
    { id: "movies-imdb", title: "أفضل أفلام IMDb", path: "/movies_top_imdb" },
    { id: "asian-movies", title: "أفلام آسيوية", path: "/asian-movies" },
    { id: "hindi-movies", title: "أفلام هندية", path: "/hindi" },
    { id: "anime-movies", title: "أفلام أنمي", path: "/anime-movies" },
    { id: "series", title: "جميع المسلسلات", path: "/series" },
    { id: "recent-episodes", title: "أحدث الحلقات", path: "/episodes" },
    { id: "asian-series", title: "مسلسلات آسيوية", path: "/asian-series" },
    { id: "anime", title: "مسلسلات أنمي", path: "/anime" },
    { id: "anime-episodes", title: "حلقات الأنمي", path: "/anime-episodes" },
    { id: "tvshows", title: "برامج تلفزيونية", path: "/tvshows" },
    { id: "oscars", title: "أفلام الأوسكار", path: "/oscars-winners" }
  ];

  const U = () => window.StreamixyUtils;

  function loadStickyHost() {
    try {
      const saved = JSON.parse(localStorage.getItem(HOST_CACHE_KEY) || "null");
      if (saved && saved.host && Date.now() - saved.ts < DAY_MS) {
        return saved.host;
      }
    } catch (_) {}
    return HOSTS[0];
  }

  function saveStickyHost(host) {
    try {
      localStorage.setItem(HOST_CACHE_KEY, JSON.stringify({ host, ts: Date.now() }));
    } catch (_) {}
  }

  let activeHost = loadStickyHost();
  let cachedSections = null;

  async function fetchFasel(pathOrUrl, { forceWebView = false, timeoutMs = 11000 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];

    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, {
          useWebView: forceWebView,
          timeoutMs,
          headers: { Referer: `${host}/` }
        });
        const body = res?.body || "";
        const isCf = /cf-chl|just a moment|challenges\.cloudflare/i.test(body);
        if (res && res.ok && !isCf && body.length > 1000) {
          try {
            activeHost = new URL(res.url || target).origin;
          } catch (_) {
            activeHost = host;
          }
          saveStickyHost(activeHost);
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 20000,
            headers: { Referer: `${host}/` }
          });
          if (wv && wv.ok && wv.body && wv.body.length > 1000 && !/just a moment|cf-chl/i.test(wv.body)) {
            activeHost = host;
            saveStickyHost(activeHost);
            return { html: wv.body, baseUrl: host, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر تجاوز حماية فاصل إعلاني");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".postDiv, .movieArticle, .block-post, article.post");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector(".h1, h1, h2, h3, .title, .post-title")?.textContent ||
        img?.getAttribute("alt") ||
        a?.getAttribute("title") ||
        ""
      );
      if (!title) continue;

      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"),
        baseUrl
      );
      const quality = U().cleanText(card.querySelector(".quality, .label-quality")?.textContent || "");
      const rating = U().cleanText(card.querySelector(".pImdb, .rate, .rating")?.textContent || "");
      const isSeries = /\/(series|anime|seasons|asian-series)\//i.test(href) || /موسم|مسلسل/i.test(title);

      items.push({
        id: href,
        sourceId: "faselhd",
        type: isSeries ? "series" : "movie",
        title,
        url: href,
        poster,
        rating: rating ? `${rating} ★` : "",
        quality: quality || "HD",
        genre: isSeries ? "مسلسل / أنمي" : "فيلم",
        story: ""
      });
    }
    return items;
  }

  function mergeSections(doc) {
    const out = [];
    const seen = new Set();
    const pushSec = (title, href) => {
      const t = U().cleanText(title);
      if (!t || t.length > 42 || !href || href === "#" || href.startsWith("javascript")) return;
      let rel = href;
      try {
        rel = new URL(href, activeHost).pathname + new URL(href, activeHost).search;
      } catch (_) {}
      if (/login|register|contact|dmca|privacy|sitemap/i.test(rel)) return;
      const key = rel.toLowerCase();
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: t, path: rel });
    };

    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);

    const navLinks = doc.querySelectorAll("nav a[href], .navbar-nav a[href], .dropdown-menu a[href], .menu a[href]");
    for (const a of navLinks) {
      const href = a.getAttribute("href") || "";
      if (/\/(movies|series|anime|asian|hindi|episodes|tvshows|oscars)/i.test(href)) {
        pushSec(a.textContent, href);
      }
    }
    return out;
  }

  function extractM3u8FromPlayerHtml(html, playerUrl) {
    const out = [];
    const seen = new Set();
    const cleaned = String(html || "").replace(/\\\//g, "/");

    const qMatches = [...cleaned.matchAll(/["']?(?:hd1080|hd720|sd480|sd360|file|url)["']?\s*[:=]\s*["'](https?:\/\/[^"']+\.(?:m3u8|mp4)[^"']*)["']/gi)];
    for (const m of qMatches) {
      const u = m[1];
      if (seen.has(u)) continue;
      seen.add(u);
      const q = /1080/.test(u) || /1080/.test(m[0]) ? "1080p" : /720/.test(u) || /720/.test(m[0]) ? "720p" : /480/.test(u) || /480/.test(m[0]) ? "480p" : /360/.test(u) ? "360p" : "Auto";
      out.push({
        server: `فاصل مباشر • ${q}`,
        url: u,
        quality: q,
        headers: { Referer: playerUrl || `${activeHost}/` }
      });
    }

    const allMedia = [...cleaned.matchAll(/https?:\/\/[^"'<>\s\\]+\.(?:m3u8|mp4)[^"'<>\s\\]*/gi)];
    for (const m of allMedia) {
      const u = m[0];
      if (seen.has(u)) continue;
      seen.add(u);
      out.push({
        server: "فاصل مباشر • HLS",
        url: u,
        quality: /1080/.test(u) ? "1080p" : /720/.test(u) ? "720p" : "HD",
        headers: { Referer: playerUrl || `${activeHost}/` }
      });
    }

    const doc = U().parseHtml(cleaned);
    for (const btn of doc.querySelectorAll(".hd_btn[data-url], button[data-url], li[data-url]")) {
      const u = U().absUrl(btn.getAttribute("data-url") || "", activeHost);
      if (!u || seen.has(u)) continue;
      seen.add(u);
      const label = U().cleanText(btn.textContent || "") || "سيرفر";
      out.push({
        server: `فاصل • ${label}`,
        url: u,
        quality: label,
        headers: { Referer: playerUrl || `${activeHost}/` }
      });
    }

    return out;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.faselhd = {
    id: "faselhd",
    name: "فاصل إعلاني • FaselHD",
    shortName: "فاصل إعلاني",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات وأنمي • HD",

    async getSections() {
      if (cachedSections && cachedSections.length > 10) return cachedSections;
      try {
        const stored = JSON.parse(localStorage.getItem(SEC_CACHE_KEY) || "null");
        if (stored && Array.isArray(stored.sections) && stored.sections.length > 10 && Date.now() - stored.ts < 6 * 3600 * 1000) {
          cachedSections = stored.sections;
          return cachedSections;
        }
      } catch (_) {}

      try {
        const res = await fetchFasel("/", { timeoutMs: 12000 });
        const doc = U().parseHtml(res.html);
        const merged = mergeSections(doc);
        cachedSections = merged.length ? merged : DEFAULT_SECTIONS;
        try {
          localStorage.setItem(SEC_CACHE_KEY, JSON.stringify({ sections: cachedSections, ts: Date.now() }));
        } catch (_) {}
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}` : path;
      const res = await fetchFasel(target, { timeoutMs: 13000 });
      const doc = U().parseHtml(res.html);
      return parseCards(doc, res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchFasel(`/?s=${q}`, { timeoutMs: 13000 });
      const doc = U().parseHtml(res.html);
      return parseCards(doc, res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchFasel(url, { timeoutMs: 12000 });
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1.title, h1, .h1")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".posterImg img, .poster img, .movie-poster img")?.getAttribute("data-src") ||
        doc.querySelector(".posterImg img, .poster img, .movie-poster img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".singleDesc p, .story, .post-content p")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        item?.story ||
        ""
      );

      const episodes = [];
      const epEls = doc.querySelectorAll("#epAll a[href], .epAll a[href], #EPList a[href]");
      epEls.forEach((a, idx) => {
        const href = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        const epTitle = U().cleanText(a.textContent || "") || `الحلقة ${idx + 1}`;
        if (href) {
          episodes.push({ number: idx + 1, title: epTitle, url: href, poster, story });
        }
      });

      const seasonEls = doc.querySelectorAll(".seasonDiv[onclick], #seasonList .seasonDiv");
      if (!episodes.length && seasonEls.length) {
        const seasonTasks = Array.from(seasonEls).slice(0, 6).map(async (sDiv, sIdx) => {
          const onClick = sDiv.getAttribute("onclick") || "";
          const m = onClick.match(/['"]([^'"]+)['"]/) || [null, sDiv.getAttribute("data-href")];
          const sUrl = m[1] ? U().absUrl(m[1].startsWith("?p=") ? `/${m[1]}` : m[1], res.baseUrl) : "";
          if (!sUrl) return [];
          const sTitle = U().cleanText(sDiv.querySelector(".title")?.textContent || `الموسم ${sIdx + 1}`);
          try {
            const sRes = await fetchFasel(sUrl, { timeoutMs: 10000 });
            const sDoc = U().parseHtml(sRes.html);
            return Array.from(sDoc.querySelectorAll("#epAll a[href], .epAll a[href]")).map((a, i) => ({
              number: i + 1,
              title: `${sTitle} • ${U().cleanText(a.textContent || `حلقة ${i + 1}`)}`,
              url: U().absUrl(a.getAttribute("href") || "", sRes.baseUrl),
              poster,
              story
            }));
          } catch (_) {
            return [];
          }
        });
        const batches = await Promise.allSettled(seasonTasks);
        for (const b of batches) {
          if (b.status === "fulfilled") episodes.push(...b.value);
        }
      }

      return {
        ...item,
        title: title || item?.title,
        poster,
        story: story || "لا تتوفر قصة إضافية.",
        episodes
      };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchFasel(targetUrl, { timeoutMs: 12000 });
      const doc = U().parseHtml(res.html);

      const streams = [];
      const seen = new Set();
      const pushStream = (st) => {
        if (!st?.url || seen.has(st.url)) return;
        seen.add(st.url);
        streams.push(st);
      };

      const playerUrls = new Set();
      const mainIframe = doc.querySelector("iframe[name='player_iframe'], .player-embed iframe, iframe[src*='video_player']");
      if (mainIframe) {
        const src = mainIframe.getAttribute("data-src") || mainIframe.getAttribute("src") || "";
        if (src) playerUrls.add(U().absUrl(src, res.baseUrl));
      }

      for (const el of doc.querySelectorAll(".tabs-ul li[onclick], ul.tabs-ul li, [data-url], [data-link]")) {
        const oc = el.getAttribute("onclick") || "";
        const m = oc.match(/['"](https?:\/\/[^'"]+|\/video_player[^'"]+)['"]/i);
        if (m) playerUrls.add(U().absUrl(m[1], res.baseUrl));
        const du = el.getAttribute("data-url") || el.getAttribute("data-link");
        if (du) playerUrls.add(U().absUrl(du, res.baseUrl));
      }

      const resolveTasks = Array.from(playerUrls).slice(0, 6).map(async (pUrl, idx) => {
        if (/\.(m3u8|mp4)(\?|$)/i.test(pUrl)) {
          return [{ server: `فاصل • سيرفر ${idx + 1}`, url: pUrl, quality: "HD", headers: { Referer: targetUrl } }];
        }
        try {
          const pRes = await fetchFasel(pUrl, { forceWebView: pUrl.includes("video_player"), timeoutMs: 12000 });
          const extracted = extractM3u8FromPlayerHtml(pRes.html, pUrl);
          if (extracted.length) return extracted;
          return await U().resolveEmbedUrl(pUrl, targetUrl, `فاصل • سيرفر ${idx + 1}`);
        } catch (_) {
          return [];
        }
      });

      for (const dl of doc.querySelectorAll(".downloadLinks a[href], a.download_btn[href], a[href*='/download/']")) {
        const href = U().absUrl(dl.getAttribute("href") || "", res.baseUrl);
        if (href && !href.includes("#")) {
          resolveTasks.push(U().resolveEmbedUrl(href, targetUrl, `تحميل • ${U().cleanText(dl.textContent) || "فاصل"}`, "تحميل"));
        }
      }

      const settled = await Promise.allSettled(resolveTasks);
      for (const s of settled) {
        if (s.status === "fulfilled" && Array.isArray(s.value)) {
          for (const st of s.value) pushStream(st);
        }
      }

      return streams;
    }
  };
})();
