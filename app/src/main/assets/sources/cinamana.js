(function () {
  const DEFAULT_HOSTS = [
    "https://cinamana.online",
    "https://www.cinamana.online",
    "https://cinamana.site",
    "https://cinamana.tv",
    "https://cinamana.net"
  ];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><defs><linearGradient id="cmG" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#fb923c"/><stop offset="100%" stop-color="#ea580c"/></linearGradient></defs><rect width="64" height="64" rx="14" fill="#17120e" stroke="url(#cmG)" stroke-width="2.5"/><circle cx="32" cy="32" r="17" fill="#f97316" fill-opacity="0.14" stroke="#fb923c" stroke-width="3.5"/><path d="M27 24v16l13-8-13-8z" fill="#fb923c"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "1. الرئيسية", path: "/" },
    { id: "movies", title: "2. الأفلام", path: "/movies/" },
    { id: "series", title: "3. المسلسلات", path: "/series/" },
    { id: "anime", title: "4. الأنمي", path: "/anime/" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = DEFAULT_HOSTS[0];

  function getHosts() {
    return U()?.resolveSourceHosts?.("cinamana", DEFAULT_HOSTS) || DEFAULT_HOSTS;
  }

  function isBlockedBody(body) {
    return /cf-chl|just a moment|challenges\.cloudflare|attention required|enable javascript|checking your browser|cf-turnstile/i.test(String(body || ""));
  }

  async function fetchCm(pathOrUrl, { forceWebView = false, timeoutMs = 13000, waitSelector = ".Block--Item, .MovieBlock, .Small--Box, .Thumb--GridItem, .GridItem, article" } = {}) {
    const http = window.OEMixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const allHosts = getHosts();
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...allHosts.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, {
          useWebView: forceWebView,
          timeoutMs,
          headers: { Referer: `${host}/`, "X-Wait-Selector": waitSelector }
        });
        const body = res?.body || "";
        const isCf = isBlockedBody(body);
        if (res && res.ok && !isCf && body.length > 700) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 24000,
            headers: { Referer: `${host}/`, "X-Wait-Selector": waitSelector }
          });
          if (wv && wv.ok && wv.body && !isBlockedBody(wv.body)) {
            try { activeHost = new URL(wv.url || host).origin; } catch (_) { activeHost = host; }
            return { html: wv.body, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ Cinamana");
  }

  function parseCards(doc, baseUrl) {
    const cardEls = doc.querySelectorAll(".Block--Item, .BlockItem, .MovieBlock, .Small--Box, .Thumb--GridItem, .GridItem, .movie-card, .film-item, article.post, .post-box, .box-item, .Slider--Item");
    const items = [];
    const seen = new Set();

    const extractFromEl = (card, anchorOverride = null) => {
      const a = anchorOverride || card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/(category|tag|author|page)\//i.test(href)) return;
      seen.add(href);

      const bgEl = card.querySelector("[data-lazy-style], [style*='background']");
      const bgStyle = bgEl?.getAttribute("data-lazy-style") || bgEl?.getAttribute("style") || card.getAttribute("style") || "";
      const bgMatch = bgStyle.match(/url\(['"]?([^'")]+)['"]?\)/i);
      const img = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector("h3, h2, h4, .title, strong, .BlockTitle")?.textContent
        || a?.getAttribute("title")
        || img?.getAttribute("alt")
        || a?.textContent
        || ""
      );
      if (!title || title.length < 2) return;
      const poster = U().cleanPoster(
        (bgMatch && bgMatch[1]) || img?.getAttribute("data-src") || img?.getAttribute("data-original") || img?.getAttribute("src"),
        baseUrl
      );
      const year = U().extractYear(title, card.textContent || "");
      const quality = U().extractQuality(card.querySelector(".quality, .ribbon")?.textContent || "") || "HD";
      const isSeries = /\/(series|season|episode)\/|مسلسل|موسم|حلقة/i.test(href + " " + title);
      items.push({
        id: href,
        sourceId: "cinamana",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality,
        genre: isSeries ? "مسلسل" : "فيلم",
        story: ""
      });
    };

    for (const card of cardEls) extractFromEl(card);

    if (!items.length) {
      for (const a of doc.querySelectorAll("a[href*='/watch/'], a[href*='/movie/'], a[href*='/film/'], a[href*='/series/']")) {
        if (a.querySelector("img, [style*='background']")) {
          extractFromEl(a.parentElement || a, a);
        }
      }
    }
    return items;
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.cinamana = {
    id: "cinamana",
    name: "سينمانا • Cinamana",
    shortName: "سينمانا",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
    desc: "أفلام ومسلسلات • HD",

    async getSections() {
      const out = [];
      const seen = new Set();
      const push = (t, h) => {
        const title = U().cleanText(t);
        if (!title || title.length < 2 || title.length > 36 || !h || h.startsWith("#")) return;
        let rel = h;
        try { rel = new URL(h, activeHost).pathname + new URL(h, activeHost).search; } catch (_) {}
        const key = rel.toLowerCase();
        if (seen.has(key)) return;
        seen.add(key);
        out.push({ id: key, title, path: rel });
      };
      for (const d of DEFAULT_SECTIONS) push(d.title, d.path);

      try {
        const res = await fetchCm("/", { waitSelector: "header nav a, nav a" });
        const doc = U().parseHtml(res.html);
        for (const a of doc.querySelectorAll("header nav a[href], nav a[href]")) {
          const href = a.getAttribute("href") || "";
          if (/\/(category|movies|series|anime|type)/i.test(href) && !/\/(tag|author|page)\//i.test(href)) {
            push(a.textContent, href);
          }
        }
      } catch (_) {}
      return out.length ? out : DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      let res = await fetchCm(target);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetchCm(target, { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      if (!items.length && path !== "/") {
        res = await fetchCm("/", { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      let res = await fetchCm(`/?s=${q}`);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetchCm(`/?s=${q}`, { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchCm(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".poster img, img.wp-post-image")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".story, .StoryMovie, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      for (const a of doc.querySelectorAll(".EpsList a[href], .allepcont a[href], .Episodes a[href]")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (epUrl && !episodes.some((e) => e.url === epUrl)) {
          episodes.push({ number: episodes.length + 1, title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`, url: epUrl, poster, story, year });
        }
      }
      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchCm(targetUrl, {
        forceWebView: true,
        timeoutMs: 16000,
        waitSelector: "[data-watch], [data-link], [data-url], [data-src], iframe[src]"
      });
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seen = new Set();
      const add = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seen.has(u) || u.includes("about:blank")) return;
        seen.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        const fallback = [{ server: label, url: u, quality: q, isDownload, headers: { Referer: targetUrl } }];
        tasks.push(
          U().withTimeout(
            U().resolveEmbedUrl(u, targetUrl, label, q).then((arr) => (Array.isArray(arr) && arr.length ? arr : fallback)),
            6500,
            fallback
          )
        );
      };

      for (const el of doc.querySelectorAll("[data-watch], [data-link], [data-url], [data-src], [data-embed], iframe[src]")) {
        const u = el.getAttribute("data-watch") || el.getAttribute("data-link") || el.getAttribute("data-url") || el.getAttribute("data-src") || el.getAttribute("data-embed") || el.getAttribute("src");
        if (u) add(u, U().cleanText(el.textContent || "") || "Cinamana Server");
      }
      for (const a of doc.querySelectorAll("a.download[href], .downloads a[href]")) {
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
