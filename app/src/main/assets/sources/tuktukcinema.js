(function () {
  const HOSTS = [
    "https://www.tuktukcinemas.com",
    "https://tuktukcinemas.com",
    "https://tuktukcinema.com"
  ];

  const HOST_CACHE_KEY = "oemixy_tuktuk_host_v2";
  const SEC_CACHE_KEY = "oemixy_tuktuk_secs_v2";
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="19" fill="none" stroke="#b975ff" stroke-width="3.5"/><path d="M27 23v18l15-9-15-9z" fill="#b975ff"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "أحدث الأفلام", path: "/movies/" },
    { id: "movies-en", title: "أفلام أجنبية", path: "/category/movies-foreign/" },
    { id: "movies-in", title: "أفلام هندية", path: "/category/movies-indian/" },
    { id: "movies-as", title: "أفلام آسيوية", path: "/category/movies-asian/" },
    { id: "movies-anime", title: "أفلام أنمي", path: "/category/anime-movies/" },
    { id: "series", title: "المسلسلات", path: "/series/" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/category/series-foreign/" },
    { id: "series-as", title: "مسلسلات آسيوية", path: "/category/series-asian/" },
    { id: "anime", title: "مسلسلات الأنمي", path: "/category/anime-series/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = (() => {
    try {
      return localStorage.getItem(HOST_CACHE_KEY) || HOSTS[0];
    } catch (_) {
      return HOSTS[0];
    }
  })();
  let cachedSections = null;

  async function fetchTt(pathOrUrl, { forceWebView = false, timeoutMs = 13000 } = {}) {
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
        const isCf = /cf-chl|just a moment|challenges\.cloudflare|attention required/i.test(body);
        if (res && res.ok && !isCf && body.length > 900) {
          try {
            activeHost = new URL(res.url || target).origin;
          } catch (_) {
            activeHost = host;
          }
          try { localStorage.setItem(HOST_CACHE_KEY, activeHost); } catch (_) {}
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 24000,
            headers: { Referer: `${host}/` }
          });
          if (wv && wv.ok && wv.body && wv.body.length > 900 && !/just a moment|cf-chl/i.test(wv.body)) {
            try {
              activeHost = new URL(wv.url || host).origin;
            } catch (_) {
              activeHost = host;
            }
            try { localStorage.setItem(HOST_CACHE_KEY, activeHost); } catch (_) {}
            return { html: wv.body, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ TukTukCinema");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".Block--Item, .Small--Box, .MovieItem, article.post");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector("h3, h2, .title")?.textContent ||
        a?.getAttribute("title") ||
        img?.getAttribute("alt") ||
        ""
      );
      if (!title) continue;

      const year = U().extractYear(title, card.textContent || "");
      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"),
        baseUrl
      );
      const quality = U().cleanText(card.querySelector(".quality, .ribbon")?.textContent || "");
      const isSeries = /\/(series|season|episode)\/|مسلسل|حلقة|موسم/i.test(href + " " + title);

      items.push({
        id: href,
        sourceId: "tuktukcinema",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: quality || "HD",
        genre: isSeries ? "مسلسل" : "فيلم",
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
      if (!t || t.length > 42 || !href || href.startsWith("#") || href.startsWith("javascript")) return;
      let rel = href;
      try {
        rel = new URL(href, activeHost).pathname + new URL(href, activeHost).search;
      } catch (_) {}
      if (/login|register|contact|dmca|privacy/i.test(rel)) return;
      const key = rel.replace(/\/$/, "").toLowerCase() || "/";
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: t, path: rel });
    };

    // Prioritize live menu sections from the active TukTukCinema domain!
    for (const a of doc.querySelectorAll("header nav a[href], nav a[href], .sub-menu a[href], .HeaderMenu a[href]")) {
      const href = a.getAttribute("href") || "";
      if (/\/(category|movies|series|anime|netflix|oscars)/i.test(href)) pushSec(a.textContent, href);
    }
    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);
    return out;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.tuktukcinema = {
    id: "tuktukcinema",
    name: "توك توك سينما • TukTukCinema",
    shortName: "توك توك",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات وأنمي مع فك التشفير والتحميل.",

    async getSections() {
      if (cachedSections && cachedSections.length > 8) return cachedSections;
      try {
        const stored = JSON.parse(localStorage.getItem(SEC_CACHE_KEY) || "null");
        if (stored && Array.isArray(stored.sections) && stored.sections.length > 8 && Date.now() - stored.ts < 6 * 3600 * 1000) {
          cachedSections = stored.sections;
          return cachedSections;
        }
      } catch (_) {}

      try {
        const res = await fetchTt("/");
        cachedSections = mergeSections(U().parseHtml(res.html));
        try { localStorage.setItem(SEC_CACHE_KEY, JSON.stringify({ sections: cachedSections, ts: Date.now() })); } catch (_) {}
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      try {
        const res = await fetchTt(target);
        const items = parseCards(U().parseHtml(res.html), res.baseUrl);
        if (items.length) return items;
      } catch (_) {}
      // If a cached section slug changed on site, fall back cleanly to home/recent
      const fallback = await fetchTt(page > 1 ? `/page/${page}/` : "/");
      return parseCards(U().parseHtml(fallback.html), fallback.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchTt(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchTt(url);
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1.post-title, h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(
        doc.querySelector(".poster img, .MainSingle .left img")?.getAttribute("data-src") ||
        doc.querySelector(".poster img, .MainSingle .left img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".story p, .StoryMovie")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        ""
      );

      const episodes = [];
      for (const a of doc.querySelectorAll(".allepcont a[href], .EpsList a[href]")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (epUrl) {
          episodes.push({
            number: episodes.length + 1,
            title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`,
            url: epUrl,
            poster,
            story,
            year
          });
        }
      }

      const seasons = doc.querySelectorAll(".allseasonss a[href]");
      if (!episodes.length && seasons.length) {
        const sTasks = Array.from(seasons).slice(0, 6).map(async (sA) => {
          const sUrl = U().absUrl(sA.getAttribute("href") || "", res.baseUrl);
          const sName = U().cleanText(sA.textContent || "");
          if (!sUrl) return [];
          try {
            const sRes = await fetchTt(sUrl);
            const sDoc = U().parseHtml(sRes.html);
            return Array.from(sDoc.querySelectorAll(".allepcont a[href], .EpsList a[href]")).map((a, idx) => ({
              number: idx + 1,
              title: `${sName} • ${U().cleanText(a.textContent) || `حلقة ${idx + 1}`}`,
              url: U().absUrl(a.getAttribute("href") || "", sRes.baseUrl),
              poster,
              story,
              year
            }));
          } catch (_) {
            return [];
          }
        });
        const settled = await Promise.allSettled(sTasks);
        for (const r of settled) {
          if (r.status === "fulfilled") episodes.push(...r.value);
        }
      }

      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const detailUrl = typeof item === "string" ? item : item?.url;
      if (!detailUrl) return [];
      const base = detailUrl.replace(/\/+$/, "");
      const watchUrl = base.endsWith("/watch") ? `${base}/` : `${base}/watch/`;

      let res;
      try {
        res = await fetchTt(watchUrl, { timeoutMs: 12000 });
      } catch (_) {
        res = await fetchTt(detailUrl, { timeoutMs: 12000 });
      }
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seenEmbed = new Set();

      const addEmbed = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seenEmbed.has(u) || u.includes("about:blank")) return;
        seenEmbed.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        tasks.push(
          U().withTimeout(
            U().resolveEmbedUrl(u, res.url, label, q),
            7500,
            [{ server: label, url: u, quality: q, isDownload, headers: { Referer: res.url } }]
          )
        );
      };

      for (const el of doc.querySelectorAll("[data-crypt], [data-link], [data-url], .watch--servers--list li")) {
        const crypt = el.getAttribute("data-crypt");
        const label = U().cleanText(el.textContent || "") || "TukTuk Server";
        if (crypt) {
          try {
            const decoded = atob(crypt);
            if (/^https?:\/\//i.test(decoded)) {
              addEmbed(decoded, label);
              continue;
            }
          } catch (_) {}
        }
        const link = el.getAttribute("data-link") || el.getAttribute("data-url") || el.getAttribute("data-src");
        if (link) addEmbed(link, label);
      }

      for (const ifr of doc.querySelectorAll("iframe[src], iframe[data-src]")) {
        const s = ifr.getAttribute("data-src") || ifr.getAttribute("src") || "";
        if (s) addEmbed(s, "TukTuk Player");
      }

      for (const a of doc.querySelectorAll(".downloadsList a[href], a.download[href], a[href*='/download/']")) {
        const href = a.getAttribute("href") || "";
        const text = U().cleanText(a.textContent || "") || "رابط تحميل";
        addEmbed(href, `تحميل • ${text}`, true);
      }

      const settled = await Promise.allSettled(tasks);
      const out = [];
      const seenUrl = new Set();
      for (const r of settled) {
        if (r.status !== "fulfilled" || !Array.isArray(r.value)) continue;
        for (const st of r.value) {
          if (!st?.url || seenUrl.has(st.url)) continue;
          seenUrl.add(st.url);
          out.push(st);
        }
      }
      return out;
    }
  };
})();
