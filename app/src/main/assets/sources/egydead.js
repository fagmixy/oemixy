(function () {
  const HOSTS = [
    "https://tv11.egydead.live/h2",
    "https://tv11.egydead.live",
    "https://egydead.media"
  ];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M18 18h28v28H18z" fill="none" stroke="#ff3d71" stroke-width="3.5"/><path d="M24 26h16M24 32h12M24 38h16" stroke="#ff3d71" stroke-width="3.5" stroke-linecap="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "أحدث الإضافات", path: "/" },
    { id: "movies", title: "أحدث الأفلام", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
    { id: "movies-ar", title: "أفلام عربية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a/" },
    { id: "movies-in", title: "أفلام هندية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a%d8%a9/" },
    { id: "movies-as", title: "أفلام آسيوية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
    { id: "movies-tr", title: "أفلام تركية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9/" },
    { id: "movies-anime", title: "أفلام كرتون وأنمي", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%83%d8%b1%d8%aa%d9%88%d9%86/" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
    { id: "series-ar", title: "مسلسلات عربية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b9%d8%b1%d8%a8%d9%8a/" },
    { id: "series-tr", title: "مسلسلات تركية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9/" },
    { id: "series-as", title: "مسلسلات آسيوية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
    { id: "series-anime", title: "مسلسلات أنمي", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d9%86%d9%85%d9%8a/" },
    { id: "episodes", title: "أحدث الحلقات", path: "/episode/" },
    { id: "ramadan", title: "مسلسلات رمضان", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b1%d9%85%d8%b6%d8%a7%d9%86/" },
    { id: "wwe", title: "عروض مصارعة", path: "/category/%d9%85%d8%b5%d8%a7%d8%b1%d8%b9%d8%a9/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeBase = HOSTS[0];
  let cachedSections = null;

  function buildEgyUrl(pathOrUrl, base = activeBase) {
    if (/^https?:\/\//i.test(pathOrUrl)) return pathOrUrl;
    const cleanBase = String(base).replace(/\/+$/, "");
    const cleanPath = String(pathOrUrl || "/").replace(/^\/+/, "");
    return cleanPath ? `${cleanBase}/${cleanPath}` : `${cleanBase}/`;
  }

  async function fetchEd(pathOrUrl, { method = "GET", body = null, headers = {}, forceWebView = false, timeoutMs = 12000 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const bases = isAbs ? [new URL(pathOrUrl).origin] : [activeBase, ...HOSTS.filter((h) => h !== activeBase)];

    let lastErr = null;
    for (const base of bases) {
      const target = isAbs ? pathOrUrl : buildEgyUrl(pathOrUrl, base);
      try {
        const res = await http.request(target, {
          method,
          body,
          useWebView: forceWebView,
          timeoutMs,
          headers: { Referer: `${base}/`, ...headers }
        });
        const html = res?.body || "";
        const isCf = /cf-chl|just a moment|challenges\.cloudflare/i.test(html);
        if (res && res.ok && !isCf && html.length > 900) {
          if (!isAbs) activeBase = base;
          return { html, baseUrl: base, url: res.url || target };
        }
        if (!forceWebView && method === "GET" && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 18000,
            headers: { Referer: `${base}/` }
          });
          if (wv && wv.ok && wv.body && wv.body.length > 900) {
            if (!isAbs) activeBase = base;
            return { html: wv.body, baseUrl: base, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ EgyDead");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".movieItem, li.movieItem, div.Block--Item, article.MovieBlock, .blockItem");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector(".BottomTitle, h1.BottomTitle, h3, .title, h2")?.textContent ||
        a?.getAttribute("title") ||
        img?.getAttribute("alt") ||
        ""
      );
      if (!title) continue;

      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"),
        baseUrl
      );
      const quality = U().cleanText(card.querySelector(".quality, .ql, .label")?.textContent || "");
      const isSeries = /\/(series|season|episode|serie)\/|مسلسل|موسم|حلقة/i.test(href + " " + title);

      items.push({
        id: href,
        sourceId: "egydead",
        type: isSeries ? "series" : "movie",
        title,
        url: href,
        poster,
        rating: "",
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
      if (!t || t.length > 44 || !href || href.startsWith("#")) return;
      let rel = href;
      try {
        const u = new URL(href, activeBase);
        rel = u.pathname + u.search;
        if (rel.startsWith("/h2/")) rel = rel.slice(3);
      } catch (_) {}
      if (/login|register|contact|dmca/i.test(rel)) return;
      const key = rel.toLowerCase();
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: t, path: rel });
    };

    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);
    for (const a of doc.querySelectorAll("nav a[href], .Menu a[href], .main-menu a[href], .sub-menu a[href]")) {
      const href = a.getAttribute("href") || "";
      if (/\/(category|episode|movies|series|season)/i.test(href)) pushSec(a.textContent, href);
    }
    return out;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.egydead = {
    id: "egydead",
    name: "إيجي ديد • EgyDead",
    shortName: "إيجي ديد",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات وأنمي ومصارعة عبر إيجي ديد مع تخطي الحماية بالريموت.",

    async getSections() {
      if (cachedSections && cachedSections.length > 10) return cachedSections;
      try {
        const res = await fetchEd("/");
        cachedSections = mergeSections(U().parseHtml(res.html));
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchEd(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchEd(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchEd(url);
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector(".singleTitle h1, h1.Title, h1")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".single-thumbnail img, .poster img, .Poster img")?.getAttribute("data-src") ||
        doc.querySelector(".single-thumbnail img, .poster img, .Poster img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".extra-content p, .story p, .Description, .singleStory")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        ""
      );

      const episodes = [];
      const seenEp = new Set();
      const pushEp = (a, prefix = "") => {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!epUrl || seenEp.has(epUrl)) return;
        seenEp.add(epUrl);
        const rawT = U().cleanText(a.textContent || a.getAttribute("title") || "");
        episodes.push({
          number: episodes.length + 1,
          title: prefix ? `${prefix} • ${rawT}` : (rawT || `الحلقة ${episodes.length + 1}`),
          url: epUrl,
          poster,
          story
        });
      };

      for (const a of doc.querySelectorAll(".extra-episodes a[href], .EpsList a[href], .episodes-list a[href]")) {
        pushEp(a);
      }

      const seasonEls = doc.querySelectorAll(".seasons-list a[href], .Seasons a[href], ul.seasonsList li a[href]");
      if (!episodes.length && seasonEls.length) {
        const sTasks = Array.from(seasonEls).slice(0, 6).map(async (sA) => {
          const sUrl = U().absUrl(sA.getAttribute("href") || "", res.baseUrl);
          const sName = U().cleanText(sA.textContent || "");
          if (!sUrl) return [];
          try {
            const sRes = await fetchEd(sUrl);
            const sDoc = U().parseHtml(sRes.html);
            return Array.from(sDoc.querySelectorAll(".extra-episodes a[href], .EpsList a[href], .episodes-list a[href]")).map((a, idx) => ({
              number: idx + 1,
              title: `${sName} • ${U().cleanText(a.textContent) || `حلقة ${idx + 1}`}`,
              url: U().absUrl(a.getAttribute("href") || "", sRes.baseUrl),
              poster,
              story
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

      return { ...item, title: title || item?.title, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];

      // Try both View=1 POST (which unlocks EgyDead serversList) and GET detail page
      const [postSettled, getSettled] = await Promise.allSettled([
        fetchEd(targetUrl, {
          method: "POST",
          body: "View=1",
          timeoutMs: 9000,
          headers: {
            "Content-Type": "application/x-www-form-urlencoded",
            Referer: targetUrl
          }
        }),
        fetchEd(targetUrl, { timeoutMs: 9500 })
      ]);

      const tasks = [];
      const seenEmbed = new Set();

      const scanDoc = (html, baseUrl) => {
        const doc = U().parseHtml(html);

        for (const el of doc.querySelectorAll(".serversList li[data-link], .WatchServers a, .servers a, li[data-link], [data-url]")) {
          const rawUrl = el.getAttribute("data-link") || el.getAttribute("data-url") || el.getAttribute("href") || "";
          const u = U().absUrl(rawUrl, baseUrl);
          if (!u || seenEmbed.has(u) || u.includes("javascript:")) continue;
          seenEmbed.add(u);
          const label = U().cleanText(el.textContent || "") || "سيرفر إيجي ديد";
          tasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(u, targetUrl, label, "HD"),
              6500,
              [{ server: label, url: u, quality: "HD", headers: { Referer: targetUrl } }]
            )
          );
        }

        for (const ifr of doc.querySelectorAll("iframe[src], iframe[data-src]")) {
          const s = U().absUrl(ifr.getAttribute("data-src") || ifr.getAttribute("src") || "", baseUrl);
          if (!s || seenEmbed.has(s) || s.includes("about:blank")) continue;
          seenEmbed.add(s);
          tasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(s, targetUrl, "EgyDead Player", "HD"),
              6500,
              [{ server: "EgyDead Player", url: s, quality: "HD", headers: { Referer: targetUrl } }]
            )
          );
        }

        for (const dl of doc.querySelectorAll(".donwload-list a[href], .DownloadLinks a[href], .downloads a[href], a.download[href]")) {
          const u = U().absUrl(dl.getAttribute("href") || "", baseUrl);
          if (!u || seenEmbed.has(u)) continue;
          seenEmbed.add(u);
          const label = U().cleanText(dl.textContent || "") || "رابط تحميل";
          tasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(u, targetUrl, `تحميل • ${label}`, "تحميل"),
              6000,
              [{ server: `تحميل • ${label}`, url: u, quality: "تحميل", isDownload: true, headers: { Referer: targetUrl } }]
            )
          );
        }
      };

      if (postSettled.status === "fulfilled") scanDoc(postSettled.value.html, postSettled.value.baseUrl);
      if (getSettled.status === "fulfilled") scanDoc(getSettled.value.html, getSettled.value.baseUrl);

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
