(function () {
  const DEFAULT_HOSTS = [
    "https://wecima.tips",
    "https://wecima.show",
    "https://wecima.tube",
    "https://wecima.click",
    "https://wecima.makeup"
  ];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><defs><linearGradient id="wcG" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#818cf8"/><stop offset="100%" stop-color="#4f46e5"/></linearGradient></defs><rect width="64" height="64" rx="14" fill="#111426" stroke="url(#wcG)" stroke-width="2.5"/><path d="M15 22l9 20 8-14 8 14 9-20" fill="none" stroke="#818cf8" stroke-width="4.5" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "جميع الأفلام", path: "/movies/" },
    { id: "foreign-movies", title: "أفلام أجنبي", path: "/category/%d8%a3%d9%81%d9%84%d8%a7%d9%85/%d8%a3%d9%81%d9%84%d8%a7%d9%85-%d8%a3%d8%ac%d9%86%d8%a8%d9%8a/" },
    { id: "arab-movies", title: "أفلام عربي", path: "/category/%d8%a3%d9%81%d9%84%d8%a7%d9%85/%d8%a3%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a/" },
    { id: "series", title: "جميع المسلسلات", path: "/series/" },
    { id: "foreign-series", title: "مسلسلات أجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/" },
    { id: "arab-series", title: "مسلسلات عربية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b9%d8%b1%d8%a8%d9%8a/" },
    { id: "anime", title: "أنمي وكرتون", path: "/category/%d8%a3%d9%81%d9%84%d8%a7%d9%85-%d9%83%d8%b1%d8%aa%d9%88%d9%86/" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = DEFAULT_HOSTS[0];

  function getHosts() {
    return U()?.resolveSourceHosts?.("wecima", DEFAULT_HOSTS) || DEFAULT_HOSTS;
  }

  function isBlockedBody(body) {
    return /cf-chl|just a moment|challenges\.cloudflare|attention required|enable javascript and cookies|checking your browser|cf-turnstile/i.test(String(body || ""));
  }

  async function fetchWc(pathOrUrl, { forceWebView = false, timeoutMs = 13000, waitSelector = ".GridItem, .Thumb--GridItem, .Grid--WecimaPosts, .WatchServersList, header" } = {}) {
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
    throw lastErr || new Error("تعذر الاتصال بـ WeCima");
  }

  function parseCards(doc, baseUrl) {
    const cardEls = doc.querySelectorAll(".Grid--WecimaPosts .GridItem, .Thumb--GridItem, .GridItem, .Inner--GridItem, .MovieBlock, article.post");
    const items = [];
    const seen = new Set();

    const extractFromEl = (card, anchorOverride = null) => {
      const a = anchorOverride || card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/(?:category|tag|author|page)\/?/i.test(href)) return;
      seen.add(href);

      const bgEl = card.querySelector(".BG--GridItem, .hasyear, .Thumb--GridItem, [data-lazy-style]");
      const bgStyle = bgEl?.getAttribute("data-lazy-style") || bgEl?.getAttribute("style") || card.getAttribute("data-lazy-style") || card.getAttribute("style") || "";
      const bgMatch = bgStyle.match(/url\(['"]?([^'")]+)['"]?\)/i);
      const img = card.querySelector("img");
      const poster = U().cleanPoster(
        (bgMatch && bgMatch[1]) || img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"),
        baseUrl
      );

      const title = U().cleanText(
        card.querySelector("strong.hasyear, strong, h3, h2, .title")?.textContent
        || a?.getAttribute("title")
        || img?.getAttribute("alt")
        || a?.textContent
        || ""
      );
      if (!title || title.length < 2) return;
      const year = U().extractYear(card.querySelector(".year")?.textContent || "", title);
      const isSeries = /\/series\/|مسلسل|موسم|حلقة/i.test(href + " " + title);
      items.push({
        id: href,
        sourceId: "wecima",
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
    };

    for (const card of cardEls) extractFromEl(card);

    if (!items.length) {
      for (const a of doc.querySelectorAll("a[href*='/watch/'], a[href*='/series/'], a[href*='/film/'], a[href*='/movie/']")) {
        if (a.querySelector("img, .BG--GridItem, strong")) {
          extractFromEl(a.parentElement || a, a);
        }
      }
    }
    return items;
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.wecima = {
    id: "wecima",
    name: "وي سيما • WeCima",
    shortName: "وي سيما",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
    desc: "ماي سيما / وي سيما • أفلام ومسلسلات وسيرفرات تحميل مباشرة.",

    async getSections() {
      const out = [];
      const seen = new Set();
      const push = (t, h) => {
        const title = U().cleanText(t);
        if (!title || title.length < 2 || title.length > 38 || !h || h.startsWith("#") || /^javascript:/i.test(h)) return;
        let rel = h;
        try { rel = new URL(h, activeHost).pathname + new URL(h, activeHost).search; } catch (_) {}
        const key = rel.toLowerCase();
        if (seen.has(key)) return;
        seen.add(key);
        out.push({ id: key, title, path: rel });
      };

      for (const d of DEFAULT_SECTIONS) push(d.title, d.path);

      try {
        const res = await fetchWc("/", { waitSelector: "header nav a, .Menu a" });
        const doc = U().parseHtml(res.html);
        for (const a of doc.querySelectorAll("header nav a[href], .Menu a[href], nav a[href]")) {
          const href = a.getAttribute("href") || "";
          if (/\/(category|movies|series|anime)/i.test(href) && !/\/page\//i.test(href)) {
            push(a.textContent, href);
          }
        }
      } catch (_) {}
      return out.length ? out : DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      let res = await fetchWc(target);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetchWc(target, { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      if (!items.length && path !== "/") {
        res = await fetchWc("/", { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      let res = await fetchWc(`/search/${q}/`);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetchWc(`/search/${q}/`, { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchWc(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector(".Title--Content--Single-begin h1, h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const posterStyle = doc.querySelector(".separated--top")?.getAttribute("data-lazy-style") || doc.querySelector(".Poster--Single-begin")?.getAttribute("style") || "";
      const pMatch = posterStyle.match(/url\(['"]?([^'")]+)['"]?\)/i);
      const poster = U().cleanPoster((pMatch && pMatch[1]) || doc.querySelector("img")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".StoryMovieContent, .story, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      for (const a of doc.querySelectorAll(".Episodes--Seasons--Episodes a[href], .List--Seasons--Episodes a[href]")) {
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
      const res = await fetchWc(targetUrl, {
        forceWebView: true,
        timeoutMs: 16000,
        waitSelector: ".WatchServersList li, btn[data-url], .List--Download--Wecima--Single a"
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

      for (const li of doc.querySelectorAll(".WatchServersList li[data-url], btn[data-url], [data-url]")) {
        const u = li.getAttribute("data-url");
        if (u) add(u, U().cleanText(li.textContent || "") || "WeCima Server");
      }
      for (const a of doc.querySelectorAll(".List--Download--Wecima--Single a[href], a.hoverable[href]")) {
        const href = a.getAttribute("href") || "";
        const label = U().cleanText(a.textContent || "") || "تحميل";
        add(href, `تحميل • ${label}`, true);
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
