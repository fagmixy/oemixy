(function () {
  const HOSTS = ["https://movizland.tv", "https://new.movizland.top", "https://movizland.pics"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M16 44V20l16 14 16-14v24" fill="none" stroke="#ef4444" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "جميع الأفلام", path: "/movies/" },
    { id: "foreign", title: "أفلام أجنبية", path: "/category/foreign-movies/" },
    { id: "arab", title: "أفلام عربية", path: "/category/arab-movies/" },
    { id: "indian", title: "أفلام هندية", path: "/category/indian-movies/" },
    { id: "series", title: "جميع المسلسلات", path: "/series/" },
    { id: "turkish", title: "مسلسلات تركية", path: "/category/turkish-series/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchMl(pathOrUrl, { forceWebView = false, timeoutMs = 13000 } = {}) {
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
    throw lastErr || new Error("تعذر الاتصال بـ Movizland");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".BlockItem, .Block--Item, article.post");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector(".BlockTitle, h3, h2, .title")?.textContent || a?.getAttribute("title") || img?.getAttribute("alt") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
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

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.movizland = {
    id: "movizland",
    name: "موفيزلاند • Movizland",
    shortName: "موفيزلاند",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات عربية وأجنبية • HD",

    async getSections() {
      try {
        const res = await fetchMl("/");
        const doc = U().parseHtml(res.html);
        const out = [];
        const seen = new Set();
        const push = (t, h) => {
          const title = U().cleanText(t);
          if (!title || title.length > 40 || !h || h.startsWith("#")) return;
          let rel = h;
          try { rel = new URL(h, activeHost).pathname + new URL(h, activeHost).search; } catch (_) {}
          const key = rel.toLowerCase();
          if (seen.has(key)) return;
          seen.add(key);
          out.push({ id: key, title, path: rel });
        };
        for (const a of doc.querySelectorAll("header nav a[href], nav a[href]")) {
          if (/\/(category|movies|series)/i.test(a.getAttribute("href") || "")) push(a.textContent, a.getAttribute("href"));
        }
        for (const d of DEFAULT_SECTIONS) push(d.title, d.path);
        return out;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchMl(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchMl(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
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
      for (const a of doc.querySelectorAll(".EpsList a[href], .Episodes a[href]")) {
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
      const res = await fetchMl(targetUrl, { forceWebView: true, timeoutMs: 15000 });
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

      for (const el of doc.querySelectorAll("[data-srcout], [data-link], [data-watch], iframe[src]")) {
        const u = el.getAttribute("data-srcout") || el.getAttribute("data-link") || el.getAttribute("data-watch") || el.getAttribute("src");
        if (u) add(u, U().cleanText(el.textContent || "") || "Movizland Server");
      }
      for (const a of doc.querySelectorAll(".DownloadBox a[href], a.download[href]")) {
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
