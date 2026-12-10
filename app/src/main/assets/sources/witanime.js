(function () {
  const HOSTS = ["https://witanime.site", "https://witanime.quest", "https://witanime.lat"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M16 20l8 24 8-16 8 16 8-24" fill="none" stroke="#ff5c8a" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية • أحدث الحلقات", path: "/" },
    { id: "seasonal", title: "أنميات الموسم", path: "/seasonal" },
    { id: "browse", title: "قائمة الأنمي", path: "/browse" },
    { id: "movies", title: "أفلام الأنمي", path: "/browse?type=movie" },
    { id: "tv", title: "مسلسلات الأنمي", path: "/browse?type=tv" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchWit(pathOrUrl, { forceWebView = false, timeoutMs = 10000 } = {}) {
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
        if (res && res.ok && !isCf && body.length > 500) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, { useWebView: true, timeoutMs: 22000, headers: { Referer: `${host}/` } });
          if (wv && wv.ok && wv.body && !/just a moment|cf-chl/i.test(wv.body)) {
            try { activeHost = new URL(wv.url || host).origin; } catch (_) { activeHost = host; }
            return { html: wv.body, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ WitAnime");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".anime-card-container, .episodes-card-container, article.anime-card, .grid a[href*='/anime/'], .grid a[href*='/watch/'], .anime-list-content .col-lg-2, .card");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      const a = card.tagName === "A" ? card : card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || !/\/(anime|movie|watch|episode)\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector(".anime-card-title a, .episodes-card-title a, h3, h2, .title")?.textContent ||
        a?.getAttribute("title") ||
        img?.getAttribute("alt") ||
        ""
      );
      if (!title) continue;

      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("src"),
        baseUrl
      );
      const year = U().extractYear(title, card.textContent || "");
      const isSeries = !/\/movie\//i.test(href);

      items.push({
        id: href,
        sourceId: "witanime",
        type: isSeries ? "series" : "movie",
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
  window.StreamixySources.witanime = {
    id: "witanime",
    name: "ويت أنمي • WitAnime",
    shortName: "ويت أنمي",
    logo: LOGO_SVG,
    desc: "مسلسلات وأفلام الأنمي المترجمة • HD",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/browse";
      const sep = path.includes("?") ? "&" : "?";
      const target = page > 1 ? `${path}${sep}page=${page}` : path;
      const res = await fetchWit(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      let res = await fetchWit(`/browse?q=${q}`);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetchWit(`/?s=${q}`);
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchWit(url);
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1, .anime-details-title")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(
        doc.querySelector(".anime-thumbnail img, .poster img, img")?.getAttribute("src") || item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector("p.anime-story, .story, .description, meta[name='description']")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        ""
      );

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll("a[href*='/watch/'], .episodes-list a[href], #ULEpisodesList a[href]")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!epUrl || seenEp.has(epUrl)) continue;
        seenEp.add(epUrl);
        const epTitle = U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`;
        episodes.push({ number: episodes.length + 1, title: epTitle, url: epUrl, poster, story, year });
      }

      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchWit(targetUrl, { forceWebView: true, timeoutMs: 16000 });
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seen = new Set();
      const addEmbed = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seen.has(u) || u.includes("about:blank")) return;
        seen.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        tasks.push(U().withTimeout(U().resolveEmbedUrl(u, targetUrl, label, q), 7000, [{ server: label, url: u, quality: q, isDownload, headers: { Referer: targetUrl } }]));
      };

      // Check watchPlayer sourcesUrl endpoint if present
      const srcApiMatch = res.html.match(/sourcesUrl\s*:\s*['"]([^'"]+)['"]/i);
      if (srcApiMatch) {
        try {
          const apiUrl = U().absUrl(srcApiMatch[1], res.baseUrl);
          const apiRes = await fetchWit(apiUrl, { timeoutMs: 9000 });
          try {
            const j = JSON.parse(apiRes.html);
            const arr = Array.isArray(j) ? j : (j.sources || j.servers || j.data || []);
            for (const s of arr) {
              const u = s?.url || s?.src || s?.embed || "";
              const lbl = U().cleanText(`${s?.name || s?.server || "WitAnime"} ${s?.quality || ""}`);
              if (u) addEmbed(u, lbl);
            }
          } catch (_) {
            const sDoc = U().parseHtml(apiRes.html);
            for (const el of sDoc.querySelectorAll("[data-url],[data-ep-url],iframe[src],a[href]")) {
              const u = el.getAttribute("data-url") || el.getAttribute("data-ep-url") || el.getAttribute("src") || el.getAttribute("href");
              if (u) addEmbed(u, U().cleanText(el.textContent) || "WitAnime Server");
            }
          }
        } catch (_) {}
      }

      for (const el of doc.querySelectorAll("[data-ep-url], [data-url], #episode-servers a, ul#episode-servers li a, iframe[src]")) {
        const u = el.getAttribute("data-ep-url") || el.getAttribute("data-url") || el.getAttribute("src") || el.getAttribute("href") || "";
        if (!u || u.startsWith("#")) continue;
        addEmbed(u, U().cleanText(el.textContent || "") || "WitAnime Server");
      }

      for (const a of doc.querySelectorAll(".download-links a[href], #download a[href], a[href*='mediafire'], a[href*='mega.nz'], a[href*='drive.google']")) {
        addEmbed(a.getAttribute("href"), `تحميل • ${U().cleanText(a.textContent) || "مباشر"}`, true);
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
