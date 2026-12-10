(function () {
  const HOSTS = ["https://animee4up.com", "https://anime4up.rest", "https://w1.anime4up.tv"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M18 44L30 18h4l12 26h-6l-2.5-6H26.5L24 44h-6z" fill="#38bdf8"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "أحدث الحلقات", path: "/" },
    { id: "list", title: "قائمة الأنمي", path: "/%d9%82%d8%a7%d8%a6%d9%85%d8%a9-%d8%a7%d9%84%d8%a7%d9%86%d9%85%d9%8a/" },
    { id: "movies", title: "أفلام الأنمي", path: "/anime-type/movie-3/" },
    { id: "seasons", title: "مواعيد الأنمي", path: "/anime-show-dates-4/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchA4u(pathOrUrl, { forceWebView = false, timeoutMs = 11000 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, { useWebView: forceWebView, timeoutMs, headers: { Referer: `${host}/` } });
        if (res && res.ok && res.body && !/just a moment|cf-chl/i.test(res.body)) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: res.body, baseUrl: activeHost, url: res.url || target };
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ Anime4up");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".anime-card-container, .episodes-card-container, .anime-list-content .col-lg-2");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector(".anime-card-title a, .episodes-card-title a, h3, h2")?.textContent || img?.getAttribute("alt") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
      const year = U().extractYear(title, card.textContent || "");
      items.push({
        id: href,
        sourceId: "anime4up",
        type: "series",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: "HD",
        genre: "أنمي",
        story: ""
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.anime4up = {
    id: "anime4up",
    name: "أنمي فور أب • Anime4Up",
    shortName: "Anime4Up",
    logo: LOGO_SVG,
    desc: "حلقات وأفلام الأنمي المترجمة • HD",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchA4u(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchA4u(`/?search_param=animes&s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchA4u(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1.anime-details-title, h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".anime-thumbnail img, img.thumbnail")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector("p.anime-story, .story")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      for (const a of doc.querySelectorAll("#ULEpisodesList a[href], .episodes-list-content a[href]")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (epUrl) {
          episodes.push({ number: episodes.length + 1, title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`, url: epUrl, poster, story, year });
        }
      }
      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchA4u(targetUrl, { forceWebView: true, timeoutMs: 16000 });
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seen = new Set();
      const add = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seen.has(u) || u.includes("about:blank")) return;
        seen.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        tasks.push(U().withTimeout(U().resolveEmbedUrl(u, targetUrl, label, q), 7000, [{ server: label, url: u, quality: q, isDownload, headers: { Referer: targetUrl } }]));
      };

      for (const el of doc.querySelectorAll("#episode-servers li a[data-ep-url], [data-ep-url], .wa-real-player iframe[src], iframe[src]")) {
        const u = el.getAttribute("data-ep-url") || el.getAttribute("src") || "";
        if (u) add(u, U().cleanText(el.textContent || "") || "Anime4Up Server");
      }
      for (const a of doc.querySelectorAll("#download a[href], .download-links a[href]")) {
        add(a.getAttribute("href"), `تحميل • ${U().cleanText(a.textContent) || "مباشر"}`, true);
      }

      const settled = await Promise.allSettled(tasks);
      const out = [];
      const seenOut = new Set();
      for (const r of settled) {
        if (r.status !== "fulfilled" || !Array.isArray(r.value)) continue;
        for (const st of r.value) {
          if (!st?.url || seenOut.has(st.url)) continue;
          seenOut.add(st.url);
          out.push(st);
        }
      }
      return out;
    }
  };
})();
