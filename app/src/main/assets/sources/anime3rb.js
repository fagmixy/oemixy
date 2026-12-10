(function () {
  const HOSTS = ["https://anime3rb.com", "https://www.anime3rb.com"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="18" fill="none" stroke="#f43f5e" stroke-width="3.5"/><path d="M25 24h14l-7 8 7 8H25" fill="none" stroke="#f43f5e" stroke-width="3.5" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "latest", title: "أحدث الحلقات", path: "/episode/latest" },
    { id: "list", title: "قائمة الأنمي", path: "/titles/list" },
    { id: "movies", title: "أفلام الأنمي", path: "/titles/list?type=movie" },
    { id: "airing", title: "يعرض حالياً", path: "/titles/list?status=airing" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchA3(pathOrUrl, { forceWebView = false, timeoutMs = 13000 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, { useWebView: forceWebView, timeoutMs, headers: { Referer: `${host}/` } });
        const body = res?.body || "";
        const isCf = /cf-chl|just a moment|challenges\.cloudflare/i.test(body);
        if (res && res.ok && !isCf && body.length > 700) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, { useWebView: true, timeoutMs: 24000, headers: { Referer: `${host}/` } });
          if (wv && wv.ok && wv.body && !/just a moment|cf-chl/i.test(wv.body)) {
            try { activeHost = new URL(wv.url || host).origin; } catch (_) { activeHost = host; }
            return { html: wv.body, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ Anime3rb");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".title-card, .episode-card, a[href*='/titles/'], a[href*='/episode/']");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.tagName === "A" ? card : card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/titles\/list/i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector("h2, h3, .title-name, .video-title")?.textContent || img?.getAttribute("alt") || a?.getAttribute("title") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
      const year = U().extractYear(title, card.textContent || "");
      items.push({
        id: href,
        sourceId: "anime3rb",
        type: "series",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: "HD",
        genre: "أنمي مترجم",
        story: ""
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.anime3rb = {
    id: "anime3rb",
    name: "أنمي عرب • Anime3rb",
    shortName: "Anime3rb",
    logo: LOGO_SVG,
    desc: "حلقات وأفلام الأنمي بجودات 1080p و 720p وسيرفرات متعددة.",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/episode/latest";
      const sep = path.includes("?") ? "&" : "?";
      const target = page > 1 ? `${path}${sep}page=${page}` : path;
      const res = await fetchA3(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchA3(`/search?q=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchA3(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector("img.poster, .cover img, img")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".synopsis, .story, p.leading-relaxed")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll("a[href*='/episode/']")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!epUrl || epUrl === url || epUrl.endsWith("/latest") || seenEp.has(epUrl)) continue;
        seenEp.add(epUrl);
        episodes.push({ number: episodes.length + 1, title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`, url: epUrl, poster, story, year });
      }
      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchA3(targetUrl, { forceWebView: true, timeoutMs: 17000 });
      const doc = U().parseHtml(res.html);

      const out = [];
      const seen = new Set();
      for (const s of doc.querySelectorAll("video source[src], a[href*='.mp4'], a[download]")) {
        const u = U().absUrl(s.getAttribute("src") || s.getAttribute("href") || "", res.baseUrl);
        if (!u || seen.has(u)) continue;
        seen.add(u);
        const q = U().extractQuality(u + " " + (s.getAttribute("label") || s.textContent || "")) || "HD";
        out.push({
          server: `Anime3rb • ${q}`,
          url: u,
          quality: q,
          isDownload: s.tagName === "A",
          headers: { Referer: targetUrl }
        });
      }
      for (const ifr of doc.querySelectorAll("iframe[src]")) {
        const s = U().absUrl(ifr.getAttribute("src") || "", res.baseUrl);
        if (s && !s.includes("challenges.cloudflare") && !seen.has(s)) {
          const resolved = await U().withTimeout(U().resolveEmbedUrl(s, targetUrl, "Anime3rb Player", "HD"), 6500, []);
          for (const st of resolved) {
            if (!seen.has(st.url)) {
              seen.add(st.url);
              out.push(st);
            }
          }
        }
      }
      return out;
    }
  };
})();
