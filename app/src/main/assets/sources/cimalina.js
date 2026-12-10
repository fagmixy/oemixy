(function () {
  const HOSTS = ["https://cimalina.vip", "https://www.cimalina.vip"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="18" fill="none" stroke="#ec4899" stroke-width="3.5"/><path d="M27 24v16l13-8-13-8z" fill="#ec4899"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "جميع الأفلام", path: "/movies/" },
    { id: "movies-en", title: "أفلام أجنبية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
    { id: "movies-ar", title: "أفلام عربية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a/" },
    { id: "movies-in", title: "أفلام هندية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a/" },
    { id: "series", title: "جميع المسلسلات", path: "/series/" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
    { id: "series-tr", title: "مسلسلات تركية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];
  let cachedSections = null;

  async function fetchCl(pathOrUrl, { timeoutMs = 9500 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, { timeoutMs, headers: { Referer: `${host}/` } });
        if (res && res.ok && res.body) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: res.body, baseUrl: activeHost, url: res.url || target };
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ CimaLina");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".Block--Item, .Small--Box, .movie__block, article.post");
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
        sourceId: "cimalina",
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
  window.StreamixySources.cimalina = {
    id: "cimalina",
    name: "سيما لينا • CimaLina",
    shortName: "سيما لينا",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات عربية وأجنبية وتركية بجميع السيرفرات.",

    async getSections() {
      if (cachedSections) return cachedSections;
      try {
        const res = await fetchCl("/");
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
        cachedSections = out;
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchCl(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchCl(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchCl(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1.Title, h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".poster img, .MainSingle img, img.wp-post-image")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".story, .StoryMovie, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      for (const a of doc.querySelectorAll(".allepcont a[href], .EpsList a[href], .episodes a[href]")) {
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
      const res = await fetchCl(targetUrl);
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seen = new Set();
      const addEmbed = (rawUrl, label, isDownload = false) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seen.has(u) || u.includes("about:blank")) return;
        seen.add(u);
        const q = U().extractQuality(label) || (isDownload ? "تحميل" : "HD");
        tasks.push(U().withTimeout(U().resolveEmbedUrl(u, targetUrl, label, q), 6500, [{ server: label, url: u, quality: q, isDownload, headers: { Referer: targetUrl } }]));
      };

      // CimaLina base64 formWatch servers & downloads payload!
      for (const fieldName of ["servers", "downloads"]) {
        const input = doc.querySelector(`form.formWatch input[name='${fieldName}'], input[name='${fieldName}']`);
        const b64 = input?.getAttribute("value");
        if (b64) {
          try {
            const parsed = JSON.parse(atob(b64));
            if (parsed && typeof parsed === "object") {
              for (const [k, v] of Object.entries(parsed)) {
                if (typeof v === "string" && v.startsWith("http")) {
                  addEmbed(v, fieldName === "downloads" ? `تحميل • ${k}` : k, fieldName === "downloads");
                }
              }
            }
          } catch (_) {}
        }
      }

      for (const el of doc.querySelectorAll("[data-watch], [data-url], iframe[src]")) {
        const u = el.getAttribute("data-watch") || el.getAttribute("data-url") || el.getAttribute("src");
        if (u) addEmbed(u, U().cleanText(el.textContent || "") || "سيرفر سيما لينا");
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
