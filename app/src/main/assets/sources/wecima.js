(function () {
  const HOSTS = ["https://wecima.tips", "https://wecima.show", "https://wecima.tube"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M16 22l8 20 8-14 8 14 8-20" fill="none" stroke="#6366f1" stroke-width="4" stroke-linecap="round" stroke-linejoin="round"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "جميع الأفلام", path: "/movies/" },
    { id: "foreign-movies", title: "أفلام أجنبي", path: "/category/%d8%a3%d9%81%d9%84%d8%a7%d9%85/%d8%a3%d9%81%d9%84%d8%a7%d9%85-%d8%a3%d8%ac%d9%86%d8%a8%d9%8a/" },
    { id: "arab-movies", title: "أفلام عربي", path: "/category/%d8%a3%d9%81%d9%84%d8%a7%d9%85/%d8%a3%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a/" },
    { id: "series", title: "جميع المسلسلات", path: "/series/" },
    { id: "foreign-series", title: "مسلسلات أجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/" },
    { id: "anime", title: "أنمي وكرتون", path: "/category/%d8%a3%d9%81%d9%84%d8%a7%d9%85-%d9%83%d8%b1%d8%aa%d9%88%d9%86/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchWc(pathOrUrl, { forceWebView = false, timeoutMs = 13000 } = {}) {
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
    throw lastErr || new Error("تعذر الاتصال بـ WeCima");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".GridItem, .Thumb--GridItem, .Grid--WecimaPosts .GridItem");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const bgEl = card.querySelector(".BG--GridItem");
      const bgStyle = bgEl?.getAttribute("data-lazy-style") || bgEl?.getAttribute("style") || "";
      const bgMatch = bgStyle.match(/url\(['"]?([^'")]+)['"]?\)/i);
      const img = card.querySelector("img");
      const poster = U().cleanPoster(
        (bgMatch && bgMatch[1]) || img?.getAttribute("data-src") || img?.getAttribute("src"),
        baseUrl
      );

      const title = U().cleanText(card.querySelector("strong.hasyear, strong, h3, h2")?.textContent || a?.getAttribute("title") || "");
      if (!title) continue;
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
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.wecima = {
    id: "wecima",
    name: "وي سيما • WeCima",
    shortName: "وي سيما",
    logo: LOGO_SVG,
    desc: "ماي سيما / وي سيما • أفلام ومسلسلات وسيرفرات تحميل مباشرة.",

    async getSections() {
      try {
        const res = await fetchWc("/");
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
        for (const a of doc.querySelectorAll("header nav a[href], .Menu a[href], nav a[href]")) {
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
      const res = await fetchWc(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchWc(`/search/${q}/`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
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
      const res = await fetchWc(targetUrl, { forceWebView: true, timeoutMs: 15000 });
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

      for (const li of doc.querySelectorAll(".WatchServersList li[data-url], btn[data-url]")) {
        const u = li.getAttribute("data-url");
        if (u) add(u, U().cleanText(li.textContent || "") || "WeCima Server");
      }
      for (const a of doc.querySelectorAll(".List--Download--Wecima--Single a[href]")) {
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
