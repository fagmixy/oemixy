(function () {
  const HOSTS = ["https://cinamana.online", "https://www.cinamana.online"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="18" fill="none" stroke="#f97316" stroke-width="3.5"/><path d="M27 24v16l13-8-13-8z" fill="#f97316"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "الأفلام", path: "/movies/" },
    { id: "series", title: "المسلسلات", path: "/series/" },
    { id: "anime", title: "الأنمي", path: "/anime/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchCm(pathOrUrl, { forceWebView = false, timeoutMs = 13000 } = {}) {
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
    throw lastErr || new Error("تعذر الاتصال بـ Cinamana");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".Block--Item, .MovieBlock, .Small--Box, article.post");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);
      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector("h3, h2, .title")?.textContent || a?.getAttribute("title") || img?.getAttribute("alt") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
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
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.cinamana = {
    id: "cinamana",
    name: "سينمانا • Cinamana",
    shortName: "سينمانا",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات • HD",

    async getSections() {
      try {
        const res = await fetchCm("/");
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
          if (/\/(category|movies|series|anime)/i.test(a.getAttribute("href") || "")) push(a.textContent, a.getAttribute("href"));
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
      const res = await fetchCm(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchCm(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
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
      for (const a of doc.querySelectorAll(".EpsList a[href], .allepcont a[href]")) {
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
      const res = await fetchCm(targetUrl, { forceWebView: true, timeoutMs: 15000 });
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

      for (const el of doc.querySelectorAll("[data-watch], [data-link], [data-url], iframe[src]")) {
        const u = el.getAttribute("data-watch") || el.getAttribute("data-link") || el.getAttribute("data-url") || el.getAttribute("src");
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
