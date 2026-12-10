(function () {
  const HOSTS = ["https://aflamfree.one"];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="14" fill="#133829" stroke="#36d399" stroke-width="2"/><rect x="18" y="18" width="28" height="28" fill="none" stroke="#36d399" stroke-width="3" rx="5"/><path d="M27 24v16l13-8-13-8z" fill="#36d399"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "last", title: "أحدث الإضافات", path: "/last" },
    { id: "foreign", title: "أفلام أجنبية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a" },
    { id: "arabic", title: "أفلام عربية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%b9%d8%b1%d8%a8%d9%8a" },
    { id: "indian", title: "أفلام هندية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a" },
    { id: "asian", title: "أفلام آسيوية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a" },
    { id: "anime", title: "أفلام أنمي وكرتون", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%86%d9%85%d9%8a" },
    { id: "series", title: "مسلسلات", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a" },
    { id: "series-tr", title: "مسلسلات تركية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%aa%d8%b1%d9%83%d9%8a" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];
  let cachedSections = null;

  async function fetchAf(pathOrUrl, { referer = `${activeHost}/`, timeoutMs = 7500 } = {}) {
    const target = U().absUrl(pathOrUrl, activeHost);
    const res = await window.StreamixyHttp.request(target, {
      timeoutMs,
      headers: { Referer: referer }
    });
    if (!res || !res.ok || !res.body) throw new Error("تعذر الاتصال بـ AflamFree");
    return { html: res.body, baseUrl: activeHost, url: res.url || target };
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".Small--Box, ul.liList li, .Block--Item");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      const a = card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector("h3.title, .title, h3, h2")?.textContent ||
        a?.getAttribute("title") ||
        img?.getAttribute("alt") ||
        ""
      );
      if (!title) continue;

      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"),
        baseUrl
      );
      const quality = U().extractQuality(card.querySelector(".quality, .ribbon")?.textContent || "") || U().cleanText(card.querySelector(".quality, .ribbon")?.textContent || "");
      const year = U().extractYear(title, card.textContent || "");
      const isSeries = /مسلسل|حلقة|موسم/i.test(title) || /\/series\//i.test(href);

      items.push({
        id: href,
        sourceId: "aflamfree",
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
      if (!t || t.length > 42 || !href || href.startsWith("#")) return;
      let rel = href;
      try {
        rel = new URL(href, activeHost).pathname + new URL(href, activeHost).search;
      } catch (_) {}
      const key = rel.toLowerCase();
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: t, path: rel });
    };

    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);
    for (const a of doc.querySelectorAll("nav a[href*='/category/'], .Menu a[href*='/category/'], .categories a[href]")) {
      pushSec(a.textContent, a.getAttribute("href"));
    }
    return out;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.aflamfree = {
    id: "aflamfree",
    name: "أفلام فري • AflamFree",
    shortName: "أفلام فري",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات • HD",

    async getSections() {
      if (cachedSections && cachedSections.length > 6) return cachedSections;
      try {
        const res = await fetchAf("/");
        cachedSections = mergeSections(U().parseHtml(res.html));
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/last";
      const target = page > 1
        ? (path.includes("?") ? `${path}&paged=${page}` : `${path.replace(/\/$/, "")}/page/${page}`)
        : path;
      const res = await fetchAf(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchAf(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchAf(url);
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1.Title, h1, .title")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".poster img, .movie-poster img, img.wp-post-image")?.getAttribute("data-src") ||
        doc.querySelector(".poster img, .movie-poster img, img.wp-post-image")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".story, .Story, .description, p")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        ""
      );

      const episodes = [];
      for (const a of doc.querySelectorAll(".EpsList a[href], .episodes a[href]")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (epUrl) {
          episodes.push({
            number: episodes.length + 1,
            title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`,
            url: epUrl,
            poster,
            story
          });
        }
      }

      return { ...item, title: title || item?.title, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const detailUrl = typeof item === "string" ? item : item?.url;
      if (!detailUrl) return [];
      const base = detailUrl.replace(/\/+$/, "");
      const watchUrl = base.endsWith("/watch") ? base : `${base}/watch`;
      const dlUrl = base.endsWith("/download") ? base : `${base}/download`;

      const [wRes, dlRes] = await Promise.allSettled([
        fetchAf(watchUrl, { referer: detailUrl }),
        fetchAf(dlUrl, { referer: detailUrl })
      ]);

      const tasks = [];

      if (wRes.status === "fulfilled") {
        const wDoc = U().parseHtml(wRes.value.html);
        for (const el of wDoc.querySelectorAll("#WatchList ul#watch li[data-watch], ul#watch li[data-watch], [data-watch], iframe[src]")) {
          const embed = U().absUrl(
            el.getAttribute("data-watch") || el.getAttribute("src") || "",
            wRes.value.baseUrl
          );
          if (!embed || embed.includes("about:blank")) continue;
          const label = U().cleanText(el.textContent || "") || "سيرفر مشاهدة";
          tasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(embed, watchUrl, label, "HD"),
              6000,
              []
            )
          );
        }
      }

      if (dlRes.status === "fulfilled") {
        const dDoc = U().parseHtml(dlRes.value.html);
        for (const a of dDoc.querySelectorAll("a[href]")) {
          const href = U().absUrl(a.getAttribute("href") || "", dlRes.value.baseUrl);
          const text = U().cleanText(a.textContent || "");
          if (!href || href.includes("aflamfree.one") || !/bysesukior|mediafire|mixdrop|dood|uqload|mp4|mkv|lplaygo|streamtape|vid/i.test(href + " " + text)) continue;
          tasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(href, dlUrl, `تحميل • ${text || "سيرفر"}`, "تحميل"),
              6000,
              []
            )
          );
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
