(function () {
  const HOSTS = [
    "https://cimanow.cc",
    "https://bs.cimanow.cc",
    "https://cimanow.club",
    "https://cimanow.lol"
  ];

  const HOST_CACHE_KEY = "oemixy_cimanow_host_v3";
  const SEC_CACHE_KEY = "oemixy_cimanow_secs_v3";
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="19" fill="none" stroke="#00d2d3" stroke-width="3.5"/><path d="M36 22a10 10 0 1 0 0 20" fill="none" stroke="#ffffff" stroke-width="4" stroke-linecap="round"/><circle cx="38" cy="32" r="4" fill="#00d2d3"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/home/" },
    { id: "new", title: "الإضافات الجديدة", path: "/category/%d8%a7%d9%84%d8%a7%d8%b6%d8%a7%d9%81%d8%a7%d8%aa-%d8%a7%d9%84%d8%ac%d8%af%d9%8a%d8%af%d8%a9/" },
    { id: "movies-en", title: "أفلام أجنبية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/" },
    { id: "movies-ar", title: "أفلام عربية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a%d8%a9/" },
    { id: "movies-in", title: "أفلام هندية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a%d8%a9/" },
    { id: "movies-tr", title: "أفلام تركية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9/" },
    { id: "movies-as", title: "أفلام آسيوية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
    { id: "movies-anime", title: "أفلام أنمي", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%86%d9%85%d9%8a/" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/" },
    { id: "series-ar", title: "مسلسلات عربية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b9%d8%b1%d8%a8%d9%8a%d8%a9/" },
    { id: "series-tr", title: "مسلسلات تركية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9/" },
    { id: "series-as", title: "مسلسلات آسيوية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
    { id: "series-anime", title: "مسلسلات أنمي", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d9%86%d9%85%d9%8a/" },
    { id: "ramadan", title: "مسلسلات رمضان", path: "/category/%d8%b1%d9%85%d8%b6%d8%a7%d9%86/" },
    { id: "shows", title: "برامج وتلفزيون", path: "/category/%d8%a8%d8%b1%d8%a7%d9%85%d8%ac-%d8%aa%d9%84%d9%81%d8%b2%d9%8a%d9%88%d9%86%d9%8a%d8%a9/" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = (() => {
    try {
      return localStorage.getItem(HOST_CACHE_KEY) || HOSTS[0];
    } catch (_) {
      return HOSTS[0];
    }
  })();
  let cachedSections = null;

  async function fetchCima(pathOrUrl, { method = "GET", body = null, headers = {}, forceWebView = false, timeoutMs = 15000, minLength = 900, waitSelector = "" } = {}) {
    const http = window.OEMixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];

    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const reqHeaders = { Referer: `${host}/`, ...headers };
        if (waitSelector) reqHeaders["X-Wait-Selector"] = waitSelector;

        const res = await http.request(target, {
          method,
          body,
          useWebView: forceWebView,
          timeoutMs,
          headers: reqHeaders
        });
        const html = U().decodeCimaNowObfuscated(res?.body || "");
        const isCf = /cf-chl|just a moment|challenges\.cloudflare|ستوب! المخرج عايز كدة|attention required/i.test(html);
        if (res && res.ok && !isCf && html.length >= minLength) {
          try {
            activeHost = new URL(res.url || target).origin;
          } catch (_) {
            activeHost = host;
          }
          try { localStorage.setItem(HOST_CACHE_KEY, activeHost); } catch (_) {}
          return { html, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && method === "GET" && (res?.status === 403 || res?.status === 503 || isCf || html.length < minLength)) {
          const wvHeaders = { Referer: `${host}/` };
          if (waitSelector) wvHeaders["X-Wait-Selector"] = waitSelector;
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 24000,
            headers: wvHeaders
          });
          const decodedWv = U().decodeCimaNowObfuscated(wv?.body || "");
          if (wv && wv.ok && decodedWv.length >= minLength && !/ستوب! المخرج عايز كدة|just a moment|cf-chl/i.test(decodedWv)) {
            try {
              activeHost = new URL(wv.url || host).origin;
            } catch (_) {
              activeHost = host;
            }
            try { localStorage.setItem(HOST_CACHE_KEY, activeHost); } catch (_) {}
            return { html: decodedWv, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر تجاوز حماية سيما ناو");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll("article[aria-label='post'], .Block--Item, .MovieBlock, article.post, .posts a[href]");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      const a = card.tagName === "A" ? card : card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/(category|tag|home|page)\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const titleEl = card.querySelector("li[aria-label='title'], h3, h2, .title");
      let title = "";
      if (titleEl) {
        const clone = titleEl.cloneNode ? titleEl.cloneNode(true) : titleEl;
        if (clone.querySelectorAll) {
          for (const em of clone.querySelectorAll("em")) em.remove();
        }
        title = U().cleanText(clone.textContent || "");
      }
      if (!title) title = U().cleanText(img?.getAttribute("alt") || a?.getAttribute("title") || "");
      if (!title) continue;

      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"),
        baseUrl
      );
      const quality = U().cleanText(card.querySelector("li[aria-label='ribbon'], .ribbon, .quality")?.textContent || "");
      const year = U().extractYear(
        card.querySelector("li[aria-label='year']")?.textContent || "",
        title
      );
      const isSeries = /\/(selary|series|season)\/|مسلسل|موسم|حلقة/i.test(href + " " + title);

      items.push({
        id: href,
        sourceId: "cimanow",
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
      if (!t || t.length > 44 || !href || href.startsWith("#") || href.startsWith("javascript")) return;
      let rel = href;
      try {
        const u = new URL(href, activeHost);
        rel = u.pathname + u.search;
      } catch (_) {}
      if (/login|register|contact|dmca|privacy/i.test(rel)) return;
      const key = rel.replace(/\/$/, "").toLowerCase() || "/";
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: t, path: rel });
    };

    for (const a of doc.querySelectorAll("header nav a[href], nav a[href], ul.menu a[href]")) {
      const href = a.getAttribute("href") || "";
      if (/\/(category|home|ramadan)/i.test(href)) pushSec(a.textContent, href);
    }
    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);
    return out;
  }

  function extractCoreSwitchUrls(html, baseUrl) {
    const candidates = [];
    const m = html.match(/(?:https?:\/\/[^"'()\s]+)?\/wp-content\/themes\/[^"'()\s]+\/core\.php/gi);
    if (m) {
      for (const hit of m) {
        const abs = U().absUrl(hit, baseUrl);
        if (abs && !candidates.includes(abs)) candidates.push(abs);
      }
    }
    const fallbacks = [
      `${baseUrl}/wp-content/themes/Cima%20Now%20New/core.php`,
      `${baseUrl}/wp-content/themes/CimaNow/core.php`,
      `${baseUrl}/core.php`
    ];
    for (const fb of fallbacks) {
      if (!candidates.includes(fb)) candidates.push(fb);
    }
    return candidates;
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.cimanow = {
    id: "cimanow",
    name: "سيما ناو • CimaNow",
    shortName: "سيما ناو",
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
        const res = await fetchCima("/home/", { forceWebView: true });
        cachedSections = mergeSections(U().parseHtml(res.html));
        try { localStorage.setItem(SEC_CACHE_KEY, JSON.stringify({ sections: cachedSections, ts: Date.now() })); } catch (_) {}
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/home/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchCima(target, { forceWebView: true });
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchCima(`/?s=${q}`, { forceWebView: true });
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchCima(url, { forceWebView: true });
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1, section[aria-label='details'] h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(
        doc.querySelector("section[aria-label='details'] img, .poster img, figure img")?.getAttribute("data-src") ||
        doc.querySelector("section[aria-label='details'] img, .poster img, figure img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector("section[aria-label='details'] li:nth-child(1) p, ul.details p, .story, p.story")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        ""
      );
      const watchPageHref = U().absUrl(
        doc.querySelector("a[href*='/watching'], a.watch[href], form[action*='/watching']")?.getAttribute("href") ||
        doc.querySelector("form[action*='/watching']")?.getAttribute("action") ||
        "",
        res.baseUrl
      );

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll("#eps > li > a[href], section[aria-label='details'] #eps a[href]")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!epUrl || seenEp.has(epUrl)) continue;
        seenEp.add(epUrl);
        const epTitle = U().cleanText(a.textContent || a.getAttribute("title") || "") || `الحلقة ${episodes.length + 1}`;
        episodes.push({ number: episodes.length + 1, title: epTitle, url: epUrl, poster, story, year });
      }

      const seasonEls = doc.querySelectorAll("section[aria-label='seasons'] ul > li > a[href]");
      if (!episodes.length && seasonEls.length) {
        const sTasks = Array.from(seasonEls).slice(0, 6).map(async (sA) => {
          const sUrl = U().absUrl(sA.getAttribute("href") || "", res.baseUrl);
          const sName = U().cleanText(sA.textContent || "");
          if (!sUrl) return [];
          try {
            const sRes = await fetchCima(sUrl, { forceWebView: true });
            const sDoc = U().parseHtml(sRes.html);
            return Array.from(sDoc.querySelectorAll("#eps > li > a[href]")).map((a, idx) => ({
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

      return {
        ...item,
        title: title || item?.title,
        year,
        poster,
        story: story || "لا تتوفر قصة إضافية.",
        watchPageHref,
        episodes
      };
    },

    async getStreams(item) {
      const detailUrl = typeof item === "string" ? item : (item?.watchPageHref || item?.url);
      if (!detailUrl) return [];
      const base = detailUrl.replace(/\/+$/, "");
      const watchUrl = base.endsWith("/watching") ? `${base}/` : `${base}/watching/`;

      let res = await fetchCima(watchUrl, {
        forceWebView: true,
        timeoutMs: 19000,
        minLength: 400,
        waitSelector: "#watch iframe, #watch li[data-id], ul#download a"
      });
      let doc = U().parseHtml(res.html);

      // If /watching/ returned detail or empty shell, check detailUrl itself
      if (!doc.querySelector("#watch iframe, #watch li[data-id], li[data-index], ul#download a")) {
        try {
          const altRes = await fetchCima(detailUrl, {
            forceWebView: true,
            timeoutMs: 16000,
            minLength: 400,
            waitSelector: "#watch iframe, #watch li[data-id], ul#download a"
          });
          const altDoc = U().parseHtml(altRes.html);
          if (altDoc.querySelector("#watch iframe, #watch li[data-id], li[data-index], ul#download a")) {
            res = altRes;
            doc = altDoc;
          }
        } catch (_) {}
      }

      const tasks = [];
      const seenEmbed = new Set();

      const addEmbed = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seenEmbed.has(u) || /about:blank|javascript:|google|facebook/i.test(u)) return;
        seenEmbed.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        tasks.push(
          U().withTimeout(
            U().resolveEmbedUrl(u, watchUrl, label, q).then((resolved) => {
              if (Array.isArray(resolved) && resolved.length) {
                return resolved.map((r) => ({ ...r, isDownload: r.isDownload || isDownload }));
              }
              return [{ server: label, url: u, quality: q, isDownload, headers: { Referer: watchUrl } }];
            }),
            7000,
            [{ server: label, url: u, quality: q, isDownload, headers: { Referer: watchUrl } }]
          )
        );
      };

      for (const ifr of doc.querySelectorAll("#watch iframe[src], #watch iframe[data-src], iframe[data-src], iframe[src]")) {
        const src = ifr.getAttribute("data-src") || ifr.getAttribute("src") || "";
        if (src) addEmbed(src, "CimaNow Player");
      }

      const coreEndpoints = extractCoreSwitchUrls(res.html, res.baseUrl);

      for (const li of doc.querySelectorAll("#watch li[data-id], ul.watch li[data-id], li[data-index], li[data-url], [data-server]")) {
        const id = li.getAttribute("data-id");
        const index = li.getAttribute("data-index");
        const directData = li.getAttribute("data-url") || li.getAttribute("data-link") || li.getAttribute("data-src");
        const label = U().cleanText(li.textContent || "") || `سيرفر ${index || ""}`;

        if (directData) {
          addEmbed(directData, label);
          continue;
        }
        const innerIframe = li.querySelector("iframe[src], iframe[data-src]");
        if (innerIframe) {
          addEmbed(innerIframe.getAttribute("data-src") || innerIframe.getAttribute("src"), label);
          continue;
        }
        if (id && index !== null) {
          tasks.push((async () => {
            for (const coreUrl of coreEndpoints) {
              try {
                const swUrl = `${coreUrl}?action=switch&index=${encodeURIComponent(index)}&id=${encodeURIComponent(id)}`;
                // IMPORTANT: AJAX switch response is ~120 bytes (<iframe src=...>), so minLength MUST be small!
                const swRes = await fetchCima(swUrl, {
                  forceWebView: false,
                  timeoutMs: 9000,
                  minLength: 20,
                  headers: { "X-Requested-With": "XMLHttpRequest", Referer: res.url || watchUrl }
                });
                const cleaned = swRes.html.replace(/\\\//g, "/");
                const m = cleaned.match(/src=['"]([^'"]+)['"]/i) || cleaned.match(/https?:\/\/[^"'<>\s]+/i);
                if (!m) continue;
                const embed = U().absUrl(m[1] || m[0], res.baseUrl);
                if (!embed) continue;
                return await U().withTimeout(
                  U().resolveEmbedUrl(embed, watchUrl, label, "HD").then((resolved) => {
                    if (Array.isArray(resolved) && resolved.length) return resolved;
                    return [{ server: label, url: embed, quality: "HD", headers: { Referer: watchUrl } }];
                  }),
                  6500,
                  [{ server: label, url: embed, quality: "HD", headers: { Referer: watchUrl } }]
                );
              } catch (_) {}
            }
            return [];
          })());
        }
      }

      for (const a of doc.querySelectorAll("ul#download a[href], #download a[href], .download a[href], a.download[href]")) {
        const href = a.getAttribute("href") || "";
        const qLabel = U().cleanText(a.textContent || "") || "تحميل";
        addEmbed(href, `تحميل مباشر • ${qLabel}`, true);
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
