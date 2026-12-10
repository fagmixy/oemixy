(function () {
  const HOSTS = ["https://aflam.top", "https://www.aflam.top"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="18" fill="none" stroke="#ff7849" stroke-width="3.5"/><path d="M27 24v16l13-8-13-8z" fill="#ff7849"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "last", title: "أحدث الإضافات", path: "/last/" },
    { id: "foreign", title: "أفلام أجنبية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/" },
    { id: "arabic", title: "أفلام عربية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a%d8%a9/" },
    { id: "indian", title: "أفلام هندية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a%d8%a9/" },
    { id: "asian", title: "أفلام آسيوية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
    { id: "anime", title: "أفلام أنمي وكرتون", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%86%d9%85%d9%8a/" },
    { id: "dubbed", title: "أفلام مدبلجة", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%85%d8%af%d8%a8%d9%84%d8%ac%d8%a9/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];
  let cachedSections = null;

  async function fetchAt(pathOrUrl, { referer = `${activeHost}/`, timeoutMs = 8500 } = {}) {
    const target = U().absUrl(pathOrUrl, activeHost);
    const res = await window.StreamixyHttp.request(target, { timeoutMs, headers: { Referer: referer } });
    if (!res || !res.ok || !res.body) throw new Error("تعذر الاتصال بـ Aflam.top");
    return { html: res.body, baseUrl: activeHost, url: res.url || target };
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".Small--Box, ul.liList li, .Block--Item, article.post");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector("h3.title, .title, h3, h2")?.textContent || a?.getAttribute("title") || img?.getAttribute("alt") || "");
      if (!title) continue;

      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"), baseUrl);
      const quality = U().extractQuality(card.querySelector(".quality, .ribbon")?.textContent || "") || "HD";
      const year = U().extractYear(title, card.textContent || "");
      items.push({
        id: href,
        sourceId: "aflamtop",
        type: /مسلسل|حلقة/i.test(title) ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality,
        genre: "أفلام",
        story: ""
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.aflamtop = {
    id: "aflamtop",
    name: "أفلام توب • Aflam.top",
    shortName: "أفلام توب",
    logo: LOGO_SVG,
    desc: "أفلام عربية وأجنبية وهندية وآسيوية مع سيرفرات متعددة.",

    async getSections() {
      if (cachedSections) return cachedSections;
      try {
        const res = await fetchAt("/");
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
        for (const d of DEFAULT_SECTIONS) push(d.title, d.path);
        for (const a of doc.querySelectorAll("nav a[href*='/category/'], .Menu a[href*='/category/']")) {
          push(a.textContent, a.getAttribute("href"));
        }
        cachedSections = out;
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/last/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchAt(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchAt(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchAt(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1.Title, h1, .title")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".poster img, .movie-poster img, img.wp-post-image")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".story, .Story, .description, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");
      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes: [] };
    },

    async getStreams(item) {
      const detailUrl = typeof item === "string" ? item : item?.url;
      if (!detailUrl) return [];
      const base = detailUrl.replace(/\/+$/, "");
      const watchUrl = base.endsWith("/watch") ? base : `${base}/watch`;
      const dlUrl = base.endsWith("/download") ? base : `${base}/download`;

      const [wRes, dlRes] = await Promise.allSettled([
        fetchAt(watchUrl, { referer: detailUrl }),
        fetchAt(dlUrl, { referer: detailUrl })
      ]);

      const tasks = [];
      if (wRes.status === "fulfilled") {
        const wDoc = U().parseHtml(wRes.value.html);
        for (const el of wDoc.querySelectorAll("[data-watch], li[data-url], iframe[src]")) {
          const embed = U().absUrl(el.getAttribute("data-watch") || el.getAttribute("data-url") || el.getAttribute("src") || "", wRes.value.baseUrl);
          if (!embed || embed.includes("about:blank")) continue;
          const label = U().cleanText(el.textContent || "") || "سيرفر أفلام توب";
          tasks.push(U().withTimeout(U().resolveEmbedUrl(embed, watchUrl, label, "HD"), 6500, [{ server: label, url: embed, quality: "HD", headers: { Referer: watchUrl } }]));
        }
      }
      if (dlRes.status === "fulfilled") {
        const dDoc = U().parseHtml(dlRes.value.html);
        for (const a of dDoc.querySelectorAll("a[href]")) {
          const href = U().absUrl(a.getAttribute("href") || "", dlRes.value.baseUrl);
          const text = U().cleanText(a.textContent || "");
          if (!href || href.includes("aflam.top") || !/bysesukior|mediafire|mixdrop|dood|uqload|mp4|mkv|lplaygo|streamtape|vid/i.test(href + " " + text)) continue;
          const q = U().extractQuality(text) || "تحميل";
          tasks.push(U().withTimeout(U().resolveEmbedUrl(href, dlUrl, `تحميل • ${text || "سيرفر"}`, q), 6500, [{ server: `تحميل • ${text || "رابط"}`, url: href, quality: q, isDownload: true, headers: { Referer: dlUrl } }]));
        }
      }

      const settled = await Promise.allSettled(tasks);
      const out = [];
      const seen = new Set();
      for (const r of settled) {
        if (r.status !== "fulfilled" || !Array.isArray(r.value)) continue;
        for (const st of r.value) {
          if (!st?.url || seen.has(st.url)) continue;
          seen.add(st.url);
          out.push(st);
        }
      }
      return out;
    }
  };
})();
