(function () {
  const HOSTS = [
    "https://m.myseed.tv",
    "https://a.asd.homes",
    "https://arabseed.show"
  ];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M16 46l11-28h10l11 28h-6.5l-2.3-6.5H24.8L22.5 46H16zm10.6-12h10.8L32 22.8 26.6 34z" fill="#2ea8ff"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "أحدث الإضافات", path: "/" },
    { id: "movies", title: "جميع الأفلام", path: "/movies/" },
    { id: "movies-en", title: "أفلام أجنبية", path: "/category/foreign-movies/" },
    { id: "movies-ar", title: "أفلام عربية", path: "/category/arabic-movies-6/" },
    { id: "movies-in", title: "أفلام هندية", path: "/category/indian-movies/" },
    { id: "movies-as", title: "أفلام آسيوية", path: "/category/asian-movies/" },
    { id: "movies-anime", title: "أفلام أنمي", path: "/category/anime-movies/" },
    { id: "series", title: "جميع المسلسلات", path: "/series/" },
    { id: "series-ramadan", title: "مسلسلات رمضان", path: "/category/ramadan-series-2026/" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/category/foreign-series-3/" },
    { id: "series-ar", title: "مسلسلات عربية", path: "/category/arabic-series-4/" },
    { id: "series-tr", title: "مسلسلات تركية", path: "/category/turkish-series-2/" },
    { id: "series-as", title: "مسلسلات آسيوية", path: "/category/asian-series-2/" },
    { id: "anime", title: "مسلسلات أنمي", path: "/category/anime-series-3/" },
    { id: "shows", title: "برامج وتلفزيون", path: "/category/tv-shows/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];
  let cachedSections = null;

  async function fetchAs(pathOrUrl, { method = "GET", body = null, headers = {}, timeoutMs = 7000 } = {}) {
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
    throw lastErr || new Error("تعذر الاتصال بعرب سيد");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll("a.movie__block, .MovieBlock, ul.Blocks-List li, article.post");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      const a = card.tagName === "A" ? card : card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/category\/|\/tag\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector("h3, h2, .title, .movie__title")?.textContent ||
        a?.getAttribute("title") ||
        img?.getAttribute("alt") ||
        ""
      );
      if (!title) continue;

      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src"),
        baseUrl
      );
      const quality = U().extractQuality(card.querySelector(".quality, .ql, .ribbon")?.textContent || "") || U().cleanText(card.querySelector(".quality, .ql, .ribbon")?.textContent || "");
      const genre = U().cleanText(card.querySelector(".genre, .category")?.textContent || "");
      const year = U().extractYear(title, card.textContent || "");
      const isSeries = /\/(series|selary|episode|show)\/|مسلسل|حلقة/i.test(href + " " + title);

      items.push({
        id: href,
        sourceId: "arabseed",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: quality || "HD",
        genre: genre || (isSeries ? "مسلسل" : "فيلم"),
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
      if (/login|register|contact|privacy|dmca/i.test(rel)) return;
      const key = rel.toLowerCase();
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: t, path: rel });
    };

    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);

    for (const a of doc.querySelectorAll("nav a[href], .header__menu a[href], .sub-menu a[href], .categories a[href]")) {
      const href = a.getAttribute("href") || "";
      if (/\/(category|movies|series|main)\//i.test(href)) {
        pushSec(a.textContent, href);
      }
    }
    return out;
  }

  function extractAjaxConfig(html) {
    const csrfMatch =
      html.match(/csrf__token['"]?\s*[:=]\s*['"]([^'"]+)['"]/i) ||
      html.match(/name=['"]csrf_token['"]\s+value=['"]([^'"]+)['"]/i);
    const idMatch =
      html.match(/psot_id['"]?\s*[:=]\s*['"]?(\d+)['"]?/i) ||
      html.match(/post_id['"]?\s*[:=]\s*['"]?(\d+)['"]?/i) ||
      html.match(/data-post=['"](\d+)['"]/i);
    return {
      csrf: csrfMatch ? csrfMatch[1] : "",
      postId: idMatch ? idMatch[1] : ""
    };
  }

  async function resolveServerForQuality(baseUrl, watchUrl, postId, csrf, quality, serverId, serverName) {
    try {
      const form = new URLSearchParams({
        post_id: postId,
        quality,
        server: serverId,
        csrf_token: csrf
      }).toString();

      const res = await fetchAs(`${baseUrl}/get__watch__server/`, {
        method: "POST",
        body: form,
        timeoutMs: 6000,
        headers: {
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
          "X-Requested-With": "XMLHttpRequest",
          Referer: watchUrl
        }
      });

      let embedUrl = "";
      try {
        const json = JSON.parse(res.html);
        embedUrl = json?.server || json?.url || "";
      } catch (_) {
        const m = res.html.match(/https?:\/\/[^"'<>\s\\]+/i);
        if (m) embedUrl = m[0];
      }
      if (!embedUrl) return [];

      // Fast direct resolve only (no WebView stalling)
      const label = `${serverName || `سيرفر ${serverId}`} • ${quality}p`;
      return await U().withTimeout(
        U().resolveEmbedUrl(embedUrl, watchUrl, label, `${quality}p`),
        6500,
        [{ server: label, url: embedUrl, quality: `${quality}p`, headers: { Referer: watchUrl } }]
      );
    } catch (_) {
      return [];
    }
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.arabseed = {
    id: "arabseed",
    name: "عرب سيد • ArabSeed",
    shortName: "عرب سيد",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات عربية وأجنبية بجودات 1080p و 720p و 480p وسيرفرات سريعة.",

    async getSections() {
      if (cachedSections && cachedSections.length > 8) return cachedSections;
      try {
        const res = await fetchAs("/", { timeoutMs: 7500 });
        const doc = U().parseHtml(res.html);
        cachedSections = mergeSections(doc);
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchAs(target, { timeoutMs: 8500 });
      const doc = U().parseHtml(res.html);
      return parseCards(doc, res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchAs(`/find/?word=${q}`, { timeoutMs: 8500 });
      const doc = U().parseHtml(res.html);
      let items = parseCards(doc, res.baseUrl);
      if (!items.length) {
        const res2 = await fetchAs(`/?s=${q}`, { timeoutMs: 8500 });
        items = parseCards(U().parseHtml(res2.html), res2.baseUrl);
      }
      return items;
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchAs(url, { timeoutMs: 8000 });
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1.post__name, h1.Title, h1")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".poster__single img, .poster img, .movie__poster img")?.getAttribute("data-src") ||
        doc.querySelector(".poster__single img, .poster img, .movie__poster img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".post__story p, .post__story, .story, .description")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        item?.story ||
        ""
      );

      const infoLines = [];
      for (const li of doc.querySelectorAll(".info__area__ul > li, .post__info li")) {
        const line = U().cleanText(li.textContent);
        if (line && line.length < 90) infoLines.push(line);
      }

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll(".episodes__list a[href], .EpsList a[href], ul.episodes__list li a[href]")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!epUrl || seenEp.has(epUrl)) continue;
        seenEp.add(epUrl);
        const epTitle = U().cleanText(a.textContent || a.getAttribute("title") || "") || `الحلقة ${episodes.length + 1}`;
        episodes.push({ number: episodes.length + 1, title: epTitle, url: epUrl, poster, story });
      }

      // Check seasons dropdown/list if series
      const seasonEls = doc.querySelectorAll(".seasons__list li a[href], .Seasons a[href]");
      if (seasonEls.length && !episodes.length) {
        const sTasks = Array.from(seasonEls).slice(0, 6).map(async (sA) => {
          const sUrl = U().absUrl(sA.getAttribute("href") || "", res.baseUrl);
          const sName = U().cleanText(sA.textContent || "");
          if (!sUrl || sUrl === url) return [];
          try {
            const sRes = await fetchAs(sUrl, { timeoutMs: 7000 });
            const sDoc = U().parseHtml(sRes.html);
            return Array.from(sDoc.querySelectorAll(".episodes__list a[href], .EpsList a[href]")).map((a, idx) => ({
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
        for (const s of settled) {
          if (s.status === "fulfilled") episodes.push(...s.value);
        }
      }

      return {
        ...item,
        title: title || item?.title,
        poster,
        story: story || "لا تتوفر قصة إضافية.",
        genre: infoLines.slice(0, 3).join(" • ") || item?.genre || "",
        episodes
      };
    },

    async getStreams(item) {
      const detailUrl = typeof item === "string" ? item : item?.url;
      if (!detailUrl) return [];

      // Fetch detail + find /watch/ & /download/ URLs
      const detailRes = await fetchAs(detailUrl, { timeoutMs: 7000 });
      const detailDoc = U().parseHtml(detailRes.html);

      const watchHref = U().absUrl(
        detailDoc.querySelector("a[href*='/watch']")?.getAttribute("href") ||
        `${detailUrl.replace(/\/$/, "")}/watch/`,
        detailRes.baseUrl
      );
      const dlHref = U().absUrl(
        detailDoc.querySelector("a[href*='/download']")?.getAttribute("href") ||
        `${detailUrl.replace(/\/$/, "")}/download/`,
        detailRes.baseUrl
      );

      // Fetch Watch page and Download page concurrently (no hang!)
      const [watchSettled, dlSettled] = await Promise.allSettled([
        fetchAs(watchHref, { timeoutMs: 7000, headers: { Referer: detailUrl } }),
        fetchAs(dlHref, { timeoutMs: 6500, headers: { Referer: detailUrl } })
      ]);

      const streamTasks = [];

      if (watchSettled.status === "fulfilled") {
        const wHtml = watchSettled.value.html;
        const wDoc = U().parseHtml(wHtml);
        const wBase = watchSettled.value.baseUrl;
        const { csrf, postId } = extractAjaxConfig(wHtml);

        // Grab qualities (1080, 720, 480) cleanly
        const foundQualities = Array.from(wDoc.querySelectorAll(".qualities__list li[data-quality], [data-quality]"))
          .map((el) => el.getAttribute("data-quality"))
          .filter(Boolean);
        const targetQualities = Array.from(new Set(["1080", "720", "480", ...foundQualities]));

        // Grab direct initial servers from DOM first
        const initialServers = [];
        for (const li of wDoc.querySelectorAll("li[data-server], .servers__list li")) {
          const sid = li.getAttribute("data-server") || "";
          const sname = U().cleanText(li.getAttribute("data-server-name") || li.textContent || "");
          if (sid) initialServers.push({ sid, sname });
        }

        if (postId && csrf) {
          // Query ALL qualities (1080, 720, 480) concurrently for their server lists!
          const qualityTasks = targetQualities.map(async (q) => {
            try {
              const form = new URLSearchParams({ post_id: postId, quality: q, csrf_token: csrf }).toString();
              const qRes = await fetchAs(`${wBase}/get__quality__servers/`, {
                method: "POST",
                body: form,
                timeoutMs: 6000,
                headers: {
                  "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                  "X-Requested-With": "XMLHttpRequest",
                  Referer: watchHref
                }
              });
              const qDoc = U().parseHtml(qRes.html);
              const qServers = [];
              for (const li of qDoc.querySelectorAll("li[data-server]")) {
                const sid = li.getAttribute("data-server") || "";
                const sname = U().cleanText(li.getAttribute("data-server-name") || li.textContent || "");
                if (sid) qServers.push({ sid, sname });
              }
              return { q, servers: qServers.length ? qServers : initialServers };
            } catch (_) {
              return { q, servers: initialServers };
            }
          });

          const qResults = await Promise.allSettled(qualityTasks);
          for (const qr of qResults) {
            if (qr.status !== "fulfilled") continue;
            const { q, servers } = qr.value;
            // Limit per-quality fanout to top 5 fast servers so total latency stays ~2-4s!
            for (const sv of servers.slice(0, 5)) {
              streamTasks.push(resolveServerForQuality(wBase, watchHref, postId, csrf, q, sv.sid, sv.sname));
            }
          }
        }

        // Also grab any direct iframe already rendered
        for (const ifr of wDoc.querySelectorAll("iframe[src], .player iframe[data-src]")) {
          const src = ifr.getAttribute("data-src") || ifr.getAttribute("src") || "";
          if (src && !src.includes("about:blank")) {
            streamTasks.push(U().withTimeout(U().resolveEmbedUrl(src, watchHref, "سيرفر عرب سيد", "HD"), 5500, []));
          }
        }
      }

      // Parse Download page concurrently for 1080p/720p/480p download servers
      if (dlSettled.status === "fulfilled") {
        const dlDoc = U().parseHtml(dlSettled.value.html);
        const dlAnchors = dlDoc.querySelectorAll(".downloads__list a[href], .download__btns a[href], a.download__btn[href], a[href*='arabseed'], a[href*='vid'], a[href*='mixdrop'], a[href*='dood']");
        for (const a of Array.from(dlAnchors).slice(0, 8)) {
          const href = U().absUrl(a.getAttribute("href") || "", dlSettled.value.baseUrl);
          if (!href || href.includes("m.myseed.tv") || href.includes("#")) continue;
          const label = U().cleanText(a.textContent || "") || "رابط تحميل";
          const q = /1080/.test(label) ? "1080p" : /720/.test(label) ? "720p" : /480/.test(label) ? "480p" : "تحميل";
          streamTasks.push(
            U().withTimeout(
              U().resolveEmbedUrl(href, dlHref, `تحميل • ${label}`, q),
              5500,
              [{ server: `تحميل • ${label}`, url: href, quality: q, isDownload: true, headers: { Referer: dlHref } }]
            )
          );
        }
      }

      const settled = await Promise.allSettled(streamTasks);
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

      // Sort highest quality first (1080p -> 720p -> 480p -> rest)
      const qRank = (q) => (/1080/.test(q) ? 3 : /720/.test(q) ? 2 : /480/.test(q) ? 1 : 0);
      out.sort((a, b) => qRank(b.quality || "") - qRank(a.quality || ""));
      return out;
    }
  };
})();
