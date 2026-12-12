(function () {
  const DEFAULT_HOSTS = [
    "https://movizland.tv",
    "https://new.movizland.top",
    "https://movizland.pics",
    "https://movizland.cfd",
    "https://movizland.lol"
  ];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><defs><linearGradient id="mlG" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#f87171"/><stop offset="100%" stop-color="#dc2626"/></linearGradient></defs><rect width="64" height="64" rx="14" fill="#180e12" stroke="url(#mlG)" stroke-width="2.5"/><path d="M16 44V20l16 14 16-14v24" fill="none" stroke="#ef4444" stroke-width="4.5" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "1. الرئيسية", path: "/" },
    { id: "movies", title: "2. جميع الأفلام", path: "/movies/" },
    { id: "foreign", title: "3. أفلام أجنبية", path: "/category/foreign-movies/" },
    { id: "arab", title: "4. أفلام عربية", path: "/category/arab-movies/" },
    { id: "indian", title: "5. أفلام هندية", path: "/category/indian-movies/" },
    { id: "anime-movies", title: "6. أفلام أنمي", path: "/category/anime-movies/" },
    { id: "series", title: "7. جميع المسلسلات", path: "/series/" },
    { id: "foreign-series", title: "8. مسلسلات أجنبية", path: "/category/foreign-series/" },
    { id: "arab-series", title: "9. مسلسلات عربية", path: "/category/arab-series/" },
    { id: "turkish", title: "10. مسلسلات تركية", path: "/category/turkish-series/" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = DEFAULT_HOSTS[0];

  function getHosts() {
    return U()?.resolveSourceHosts?.("movizland", DEFAULT_HOSTS) || DEFAULT_HOSTS;
  }

  function isBlockedBody(body) {
    return /cf-chl|just a moment|challenges\.cloudflare|attention required|enable javascript|checking your browser/i.test(String(body || ""));
  }

  async function fetchMl(pathOrUrl, { forceWebView = false, timeoutMs = 13000, waitSelector = ".BlockItem, .Block--Item, .MovieItem, article.post, iframe[src], [data-srcout]" } = {}) {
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
    throw lastErr || new Error("تعذر الاتصال بـ Movizland");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".BlockItem, .Block--Item, .BlocksUI .BlockItem, .MovieItem, .GridItem, article.post");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/(category|tag|author|page)\//i.test(href)) continue;
      seen.add(href);

      const bgStyle = card.querySelector("[style*='background']")?.getAttribute("style") || "";
      const bgMatch = bgStyle.match(/url\(['"]?([^'")]+)['"]?\)/i);
      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector(".BlockTitle, .Title, h3, h2, .title")?.textContent || a?.getAttribute("title") || img?.getAttribute("alt") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src") || (bgMatch && bgMatch[1]), baseUrl);
      const year = U().extractYear(title, card.textContent || "");
      const quality = U().extractQuality(card.querySelector(".Quality, .quality, .ribbon")?.textContent || "") || "HD";
      const isSeries = /\/(series|season|episode)\/|مسلسل|موسم|حلقة/i.test(href + " " + title);
      items.push({
        id: href,
        sourceId: "movizland",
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
    }
    return items;
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.movizland = {
    id: "movizland",
    name: "موفيزلاند • Movizland",
    shortName: "موفيزلاند",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
    desc: "أفلام ومسلسلات عربية وأجنبية • HD",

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

      // Put clean, ordered core sections FIRST
      for (const d of DEFAULT_SECTIONS) push(d.title, d.path);

      try {
        const res = await fetchMl("/");
        const doc = U().parseHtml(res.html);
        for (const a of doc.querySelectorAll("header nav > ul > li > a[href], nav.MainMenu a[href], .Menu a[href]")) {
          const href = a.getAttribute("href") || "";
          if (/\/(category|movies|series)/i.test(href) && !/\/(tag|author|page|episode)\//i.test(href)) {
            push(a.textContent, href);
            if (out.length >= 16) break;
          }
        }
      } catch (_) {}
      return out.length ? out : DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      let res = await fetchMl(target);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetchMl(target, { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      let res = await fetchMl(`/?s=${q}`);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetchMl(`/?s=${q}`, { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchMl(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".Poster img, img.wp-post-image")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".StoryMovie, .story, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      for (const a of doc.querySelectorAll(".EpsList a[href], .Episodes a[href], .SeasonsList a[href]")) {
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

      const collectFromDoc = async (doc, pageUrl, baseUrl) => {
        const tasks = [];
        const seen = new Set();
        const add = (rawUrl, label, isDownload = false) => {
          const u = U().absUrl(rawUrl, baseUrl);
          if (!u || seen.has(u) || u.includes("about:blank") || /facebook\.com|twitter\.com|instagram\.com|t\.me/i.test(u)) return;
          seen.add(u);
          const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
          const fallback = [{ server: label, url: u, quality: q, isDownload, headers: { Referer: pageUrl } }];
          tasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(u, pageUrl, label, q).then((arr) => (Array.isArray(arr) && arr.length ? arr : fallback)),
              6500,
              fallback
            )
          );
        };

        for (const el of doc.querySelectorAll("[data-srcout], [data-link], [data-watch], [data-src], [data-embed], [data-url], .ServersList li, .ServerItem, ul.servers li, iframe[src]")) {
          const u = el.getAttribute("data-srcout") || el.getAttribute("data-link") || el.getAttribute("data-watch")
            || el.getAttribute("data-src") || el.getAttribute("data-embed") || el.getAttribute("data-url") || el.getAttribute("src");
          if (u) add(u, U().cleanText(el.textContent || "") || "Movizland Server");
        }
        for (const a of doc.querySelectorAll(".DownloadBox a[href], .DownloadLinks a[href], a.download[href], a.dl-link[href]")) {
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
      };

      const res = await fetchMl(targetUrl, {
        forceWebView: true,
        timeoutMs: 16000,
        waitSelector: "[data-srcout], [data-link], [data-watch], .ServersList li, iframe[src], a[href*='/watch']"
      });
      const doc = U().parseHtml(res.html);
      let streams = await collectFromDoc(doc, targetUrl, res.baseUrl);

      if (!streams.length) {
        const watchAnchor = doc.querySelector("a[href*='/watch'], a.WatchBtn[href], .WatchNow a[href], a.watch[href]");
        const watchHref = U().absUrl(watchAnchor?.getAttribute("href") || "", res.baseUrl);
        if (watchHref && watchHref !== targetUrl) {
          const wRes = await fetchMl(watchHref, { forceWebView: true, timeoutMs: 16000 });
          streams = await collectFromDoc(U().parseHtml(wRes.html), watchHref, wRes.baseUrl);
        }
      }

      if (!streams.length) {
        const cleaned = String(res.html || "").replace(/\\\//g, "/");
        const seenUrls = new Set();
        for (const m of cleaned.matchAll(/https?:\/\/[^"'<>\s]+\.(?:m3u8|mp4|mkv)(?:\?[^"'<>\s]*)?/gi)) {
          if (!seenUrls.has(m[0]) && !/logo|thumb|trailer/i.test(m[0])) {
            seenUrls.add(m[0]);
            streams.push({ server: "Movizland Stream", url: m[0], quality: U().extractQuality(m[0]) || "HD", headers: { Referer: targetUrl } });
          }
        }
      }

      return streams;
    }
  };
})();
