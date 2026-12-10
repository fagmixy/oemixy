(function () {
  const HOSTS = [
    "https://ww.topcinema.cam",
    "https://topcinemaa.here",
    "https://topcinema.cam"
  ];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><polygon points="32,14 48,26 42,48 22,48 16,26" fill="none" stroke="#ff6b35" stroke-width="3.5"/><path d="M27 25v14l12-7-12-7z" fill="#ff6b35"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "أحدث الأفلام", path: "/movies/" },
    { id: "movies-en", title: "أفلام أجنبية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a-8/" },
    { id: "movies-asian", title: "أفلام آسيوية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a/" },
    { id: "movies-anime", title: "أفلام أنمي", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%86%d9%85%d9%8a-2/" },
    { id: "movies-netflix", title: "أفلام نتفليكس", path: "/netflix-movies/" },
    { id: "movies-collections", title: "سلاسل الأفلام", path: "/movies-collections/" },
    { id: "movies-imdb", title: "أعلى أفلام IMDb", path: "/top-rating-imdb-movies/" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
    { id: "latest-episodes", title: "أحدث الحلقات", path: "/category/%D9%85%D8%B3%D9%84%D8%B3%D9%84%D8%A7%D8%AA-%D8%A7%D8%AC%D9%86%D8%A8%D9%8A/?key=episodes" },
    { id: "series-netflix", title: "مسلسلات نتفليكس", path: "/netflix-series/?cat=7" },
    { id: "series-imdb", title: "أعلى مسلسلات IMDb", path: "/top-rating-imdb-series/" },
    { id: "series-asian", title: "مسلسلات آسيوية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
    { id: "anime", title: "مسلسلات الأنمي", path: "/category/anime-series/" },
    { id: "anime-full", title: "أنمي برابط واحد", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d9%86%d9%85%d9%8a/?key=fullPack" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];
  let cachedSections = null;

  async function fetchTc(pathOrUrl, { method = "GET", body = null, headers = {}, timeoutMs = 8500 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];

    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, {
          method,
          body,
          timeoutMs,
          headers: { Referer: `${host}/`, ...headers }
        });
        if (res && res.ok && res.body) {
          try {
            activeHost = new URL(res.url || target).origin;
          } catch (_) {
            activeHost = host;
          }
          return { html: res.body, baseUrl: activeHost, url: res.url || target };
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ TopCinema");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".Small--Box, .Block--Item");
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
        img?.getAttribute("data-src") || img?.getAttribute("src"),
        baseUrl
      );
      const quality = U().extractQuality(card.querySelector(".ribbon, .quality")?.textContent || "") || U().cleanText(card.querySelector(".ribbon, .quality")?.textContent || "");
      const rating = U().cleanText(card.querySelector(".imdb, .rate")?.textContent || "");
      const year = U().extractYear(title, card.textContent || "");
      const isSeries = /\/(series|season|episode)\/|مسلسل|موسم|حلقة/i.test(href + " " + title);

      items.push({
        id: href,
        sourceId: "topcinema",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: rating ? `${rating} ★` : "",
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
      if (!t || t.length > 42 || !href || href.startsWith("#")) return;
      let rel = href;
      try {
        const u = new URL(href, activeHost);
        rel = u.pathname + u.search;
      } catch (_) {}
      const key = rel.toLowerCase();
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: t, path: rel });
    };

    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);
    for (const a of doc.querySelectorAll("nav a[href], .Header--Nav a[href], .sub-menu a[href]")) {
      const href = a.getAttribute("href") || "";
      if (/\/(category|movies|series|netflix|top-rating)/i.test(href)) {
        pushSec(a.textContent, href);
      }
    }
    return out;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.topcinema = {
    id: "topcinema",
    name: "توب سينما • TopCinema",
    shortName: "توب سينما",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات وأنمي ونتفليكس مع سيرفرات متعددة وروابط تحميل.",

    async getSections() {
      if (cachedSections && cachedSections.length > 10) return cachedSections;
      try {
        const res = await fetchTc("/");
        cachedSections = mergeSections(U().parseHtml(res.html));
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      let target = path;
      if (page > 1) {
        const [p, q] = path.split("?");
        target = `${p.replace(/\/$/, "")}/page/${page}/${q ? `?${q}` : ""}`;
      }
      const res = await fetchTc(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchTc(`/search/?query=${q}&type=all`);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        const res2 = await fetchTc(`/?s=${q}`);
        items = parseCards(U().parseHtml(res2.html), res2.baseUrl);
      }
      return items;
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchTc(url);
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1.post-title, h1")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".MainSingle .left img, .poster img")?.getAttribute("data-src") ||
        doc.querySelector(".MainSingle .left img, .poster img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".story p, .StoryMovie, .MainSingle .story")?.textContent ||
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

      for (const a of doc.querySelectorAll("section.allepcont .row > a[href], .allepcont a[href]")) {
        pushEp(a);
      }

      const seasons = doc.querySelectorAll(".allseasonss .Small--Box.Season a[href], .allseasonss a[href]");
      if (!episodes.length && seasons.length) {
        const sTasks = Array.from(seasons).slice(0, 6).map(async (sA) => {
          const sUrl = U().absUrl(sA.getAttribute("href") || "", res.baseUrl);
          const sName = U().cleanText(sA.textContent || "");
          if (!sUrl) return [];
          try {
            const sRes = await fetchTc(sUrl);
            const sDoc = U().parseHtml(sRes.html);
            return Array.from(sDoc.querySelectorAll("section.allepcont .row > a[href], .allepcont a[href]")).map((a, idx) => ({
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
      const detailUrl = typeof item === "string" ? item : item?.url;
      if (!detailUrl) return [];
      const base = detailUrl.replace(/\/+$/, "");
      const watchUrl = base.endsWith("/watch") ? `${base}/` : `${base}/watch/`;
      const dlUrl = base.endsWith("/download") ? `${base}/` : `${base}/download/`;

      const [detailRes, watchRes, dlRes] = await Promise.allSettled([
        fetchTc(detailUrl, { timeoutMs: 7500 }),
        fetchTc(watchUrl, { timeoutMs: 7500, headers: { Referer: detailUrl } }),
        fetchTc(dlUrl, { timeoutMs: 7500, headers: { Referer: detailUrl } })
      ]);

      const docs = [];
      if (watchRes.status === "fulfilled") docs.push(watchRes.value);
      if (detailRes.status === "fulfilled") docs.push(detailRes.value);

      const tasks = [];
      const seenAjax = new Set();

      for (const pageObj of docs) {
        const doc = U().parseHtml(pageObj.html);
        for (const li of doc.querySelectorAll(".watch--servers--list li.server--item, li.server--item[data-id]")) {
          const id = li.getAttribute("data-id");
          const i = li.getAttribute("data-server") ?? li.getAttribute("data-i") ?? "0";
          if (!id) continue;
          const key = `${id}:${i}`;
          if (seenAjax.has(key)) continue;
          seenAjax.add(key);

          const label = U().cleanText(li.textContent || "") || `سيرفر ${Number(i) + 1}`;
          tasks.push((async () => {
            try {
              const form = new URLSearchParams({ id, i }).toString();
              const res = await fetchTc(`${pageObj.baseUrl}/wp-content/themes/movies2023/Ajaxat/Single/Server.php`, {
                method: "POST",
                body: form,
                timeoutMs: 6500,
                headers: {
                  "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                  "X-Requested-With": "XMLHttpRequest",
                  Referer: pageObj.url
                }
              });
              const m = res.html.match(/src=['"]([^'"]+)['"]/i) || res.html.match(/https?:\/\/[^"'<>\s]+/i);
              if (!m) return [];
              const embed = U().absUrl(m[1] || m[0], pageObj.baseUrl);
              return await U().withTimeout(
                U().resolveEmbedUrl(embed, pageObj.url, label, "HD"),
                6500,
                [{ server: label, url: embed, quality: "HD", headers: { Referer: pageObj.url } }]
              );
            } catch (_) {
              return [];
            }
          })());
        }
      }

      if (dlRes.status === "fulfilled") {
        const dlDoc = U().parseHtml(dlRes.value.html);
        for (const a of Array.from(dlDoc.querySelectorAll(".downloadsList a[href], .download--list a[href], a[href*='vidtube'], a[href*='okstream'], a[href*='updown']")).slice(0, 8)) {
          const href = U().absUrl(a.getAttribute("href") || "", dlRes.value.baseUrl);
          const text = U().cleanText(a.textContent || "");
          if (!href || href.includes(new URL(dlRes.value.baseUrl).hostname)) continue;
          tasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(href, dlUrl, `تحميل • ${text || "سيرفر"}`, "تحميل"),
              6000,
              [{ server: `تحميل • ${text || "رابط"}`, url: href, quality: "تحميل", isDownload: true, headers: { Referer: dlUrl } }]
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
