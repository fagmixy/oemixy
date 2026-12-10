(function () {
  const HOSTS = ["https://5tv.rest", "https://www.5tv.rest"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><rect x="14" y="16" width="36" height="32" rx="8" fill="none" stroke="#10b981" stroke-width="3.5"/><text x="32" y="39" text-anchor="middle" fill="#10b981" font-family="sans-serif" font-weight="900" font-size="20">5TV</text></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "new", title: "أحدث الإضافات", path: "/new-rows/" },
    { id: "movies", title: "أحدث الأفلام", path: "/latest-movies/" },
    { id: "series", title: "أحدث المسلسلات", path: "/latest-series/" },
    { id: "episodes", title: "أحدث الحلقات", path: "/latest-episodes/" },
    { id: "discover", title: "استكشف", path: "/discover/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetch5tv(pathOrUrl, { forceWebView = false, timeoutMs = 10000 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, { useWebView: forceWebView, timeoutMs, headers: { Referer: `${host}/` } });
        if (res && res.ok && res.body) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: res.body, baseUrl: activeHost, url: res.url || target };
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ 5TV");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".ftv-card, .ftv-poster, article.post, .card, .movie-card");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.tagName === "A" ? card : card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/(category|genre|tag|discover)\/?$/i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector(".ftv-card-title, h3, h2, .title")?.textContent || a?.getAttribute("title") || img?.getAttribute("alt") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
      const year = U().extractYear(title, card.textContent || "");
      const isSeries = /\/(series|episode)\/|مسلسل|موسم|حلقة/i.test(href + " " + title);
      items.push({
        id: href,
        sourceId: "fivetv",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: "HD",
        genre: isSeries ? "مسلسل" : "فيلم",
        story: ""
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.fivetv = {
    id: "fivetv",
    name: "فايف تيفي • 5TV",
    shortName: "5TV",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات وحلقات جديدة • HD",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/new-rows/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetch5tv(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetch5tv(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetch5tv(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1, .ftv-title")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".ftv-poster img, .poster img, img")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".ftv-story, .story, .description, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll(".ftv-episodes a[href], .episodes a[href], a[href*='/episode/']")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!epUrl || epUrl === url || seenEp.has(epUrl)) continue;
        seenEp.add(epUrl);
        episodes.push({ number: episodes.length + 1, title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`, url: epUrl, poster, story, year });
      }
      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetch5tv(targetUrl);
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seen = new Set();
      const add = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seen.has(u) || u.includes("about:blank")) return;
        seen.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        tasks.push(U().withTimeout(U().resolveEmbedUrl(u, targetUrl, label, q), 6500, [{ server: label, url: u, quality: q, isDownload, headers: { Referer: targetUrl } }]));
      };

      for (const el of doc.querySelectorAll("[data-server-url], [data-url], iframe[src]")) {
        const u = el.getAttribute("data-server-url") || el.getAttribute("data-url") || el.getAttribute("src");
        if (u) add(u, U().cleanText(el.textContent || "") || "5TV Server");
      }
      for (const a of doc.querySelectorAll(".ftv-downloads a[href], a.download[href]")) {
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
