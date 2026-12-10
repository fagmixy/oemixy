(function () {
  const HOSTS = ["https://animezid.org", "https://animezid.net"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M18 20h28L18 44h28" fill="none" stroke="#a855f7" stroke-width="4.5" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "new-movies", title: "أفلام حديثة", path: "/category.php?cat=new-movies" },
    { id: "movies", title: "جميع الأفلام", path: "/category.php?cat=movies" },
    { id: "disney-masr", title: "أفلام ديزني بالمصري", path: "/category.php?cat=disney-masr" },
    { id: "dubbed-animation", title: "كرتون مدبلج", path: "/category.php?cat=dubbed-animation" },
    { id: "subbed-animation", title: "أنيميشن مترجم", path: "/category.php?cat=subbed-animation" },
    { id: "disney-arabic", title: "ديزني بالعربي", path: "/category.php?cat=disney-arabic" },
    { id: "english-movies", title: "أفلام أجنبية", path: "/category.php?cat=english-movies" },
    { id: "dubbed-movies", title: "أفلام مدبلجة", path: "/category.php?cat=dubbed-movies" },
    { id: "series", title: "مسلسلات", path: "/category.php?cat=series" },
    { id: "spacetoon", title: "ذكريات سبيستون", path: "/category.php?cat=spacetoon" },
    { id: "dubbed-anime", title: "أنمي مدبلج", path: "/category.php?cat=dubbed-anime" },
    { id: "translated-anime", title: "أنمي مترجم", path: "/category.php?cat=translated-anime" },
    { id: "cartoon", title: "كرتون", path: "/category.php?cat=cartoon" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchAz(pathOrUrl, { forceWebView = false, timeoutMs = 10000 } = {}) {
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
    throw lastErr || new Error("تعذر الاتصال بـ AnimeZid");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".az-card, .pm-video-thumb, .card, article");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.tagName === "A" ? card : card.querySelector("a[href*='watch.php'], a[href*='category.php'], a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector(".az-card-title, h3, h2, .title")?.textContent || img?.getAttribute("alt") || a?.getAttribute("title") || "");
      if (!title) continue;

      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
      const year = U().extractYear(title, card.textContent || "");
      items.push({
        id: href,
        sourceId: "animezid",
        type: /مسلسل|حلقة|موسم|كرتون/i.test(title) ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: "HD",
        genre: "أنمي وديزني",
        story: ""
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.animezid = {
    id: "animezid",
    name: "أنمي زد • AnimeZid",
    shortName: "AnimeZid",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات ديزني وسبيستون والأنمي المدبلج والمترجم.",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/";
      const sep = path.includes("?") ? "&" : "?";
      const target = page > 1 ? `${path}${sep}page=${page}` : path;
      const res = await fetchAz(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchAz(`/search.php?keywords=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchAz(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1, .az-watch-title")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".az-poster img, img")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".az-desc, .story, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll("a[href*='watch.php?vid=']")) {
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
      const vidMatch = targetUrl.match(/vid=([^&]+)/i);
      const playUrl = vidMatch ? `${activeHost}/play.php?vid=${vidMatch[1]}` : targetUrl;
      const [playRes, watchRes] = await Promise.allSettled([
        fetchAz(playUrl, { forceWebView: true, timeoutMs: 15000 }),
        fetchAz(targetUrl, { forceWebView: false, timeoutMs: 9000 })
      ]);

      const tasks = [];
      const seen = new Set();
      const add = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, activeHost);
        if (!u || seen.has(u) || u.includes("about:blank")) return;
        seen.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        tasks.push(U().withTimeout(U().resolveEmbedUrl(u, targetUrl, label, q), 7000, [{ server: label, url: u, quality: q, isDownload, headers: { Referer: targetUrl } }]));
      };

      for (const r of [playRes, watchRes]) {
        if (r.status !== "fulfilled") continue;
        const doc = U().parseHtml(r.value.html);
        for (const el of doc.querySelectorAll("[data-embed], [data-url], iframe[src], video source[src]")) {
          const u = el.getAttribute("data-embed") || el.getAttribute("data-url") || el.getAttribute("src");
          if (u) add(u, U().cleanText(el.textContent || "") || "AnimeZid Server");
        }
        for (const m of r.value.html.matchAll(/https?:\/\/[^"'<>\s\\]+\.(?:m3u8|mp4)[^"'<>\s\\]*/gi)) {
          add(m[0], "AnimeZid مباشر");
        }
        for (const a of doc.querySelectorAll("a[href*='download'], .download a[href]")) {
          add(a.getAttribute("href"), `تحميل • ${U().cleanText(a.textContent) || "مباشر"}`, true);
        }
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
