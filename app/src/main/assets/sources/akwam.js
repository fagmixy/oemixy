// app/src/main/assets/sources/akwam.js — Streamixy Source for Akwam (Ad-Free)
(function () {
  const HOSTS = [
    "https://akwam.ss",
    "https://akwam.ee",
    "https://akwam.it",
    "https://old.akwam.ss"
  ];

  let activeHost = HOSTS[0];

  function resolveUrl(href, baseUrl) {
    if (!href) return "";
    const clean = String(href).trim();
    if (/^https?:\/\//i.test(clean)) return clean;
    const root = String(baseUrl || activeHost).replace(/\/+$/, "");
    return clean.startsWith("/") ? `${root}${clean}` : `${root}/${clean}`;
  }

  function cleanPoster(src) {
    if (!src) return "";
    const s = String(src).trim();
    if (!s || s.includes("placeholder.png") || s.includes("blank.gif")) return "";
    return s;
  }

  function parseDoc(html) {
    return new DOMParser().parseFromString(html || "", "text/html");
  }

  async function fetchHtml(urlOrPath) {
    const isFull = /^https?:\/\//i.test(urlOrPath);
    const hostsToTry = isFull ? [null] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;

    for (const host of hostsToTry) {
      const target = isFull ? urlOrPath : resolveUrl(urlOrPath, host);
      const refOrigin = isFull ? new URL(target).origin + "/" : host + "/";
      try {
        const res = await window.StreamixyHttp.get(target, {
          Referer: refOrigin,
          "Accept-Language": "ar,en-US;q=0.9,en;q=0.8"
        });
        if (!res.ok || !res.body) throw new Error(`HTTP ${res.status || 0}`);
        if (host) activeHost = host;
        return {
          html: res.body,
          baseUrl: host || new URL(target).origin,
          url: res.url || target,
          userAgent: res.userAgent || ""
        };
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بمصدر أكوام");
  }

  function parseArchive(doc, baseUrl) {
    const items = [];
    const seen = new Set();
    const boxes = doc.querySelectorAll(".widget-body .entry-box.entry-box-1, .entry-box.entry-box-1");

    boxes.forEach((box) => {
      const linkEl = box.querySelector(".entry-image a.box") || box.querySelector(".entry-title a");
      const titleEl = box.querySelector(".entry-title a");
      const imgEl = box.querySelector(".entry-image img");

      const href = (linkEl?.getAttribute("href") || titleEl?.getAttribute("href") || "").trim();
      const title = (titleEl?.textContent || imgEl?.getAttribute("alt") || "").replace(/\s+/g, " ").trim();
      if (!href || !title) return;

      const fullUrl = resolveUrl(href, baseUrl);
      if (seen.has(fullUrl)) return;
      seen.add(fullUrl);

      const poster = cleanPoster(imgEl?.getAttribute("data-src") || imgEl?.getAttribute("src"));
      const rating = box.querySelector(".labels .label.rating")?.textContent?.replace(/\s+/g, " ").trim() || "";
      const quality = box.querySelector(".labels .label.quality")?.textContent?.replace(/\s+/g, " ").trim() || "";
      const tags = Array.from(box.querySelectorAll(".entry-body .badge"))
        .map((b) => (b.textContent || "").replace(/\s+/g, " ").trim())
        .filter(Boolean);

      const isSeries =
        href.includes("/series/") ||
        href.includes("/shows/") ||
        Boolean(box.querySelector(".labels .label.series"));

      items.push({
        id: fullUrl,
        source: "akwam",
        type: isSeries ? "series" : "movie",
        title,
        poster: poster ? resolveUrl(poster, baseUrl) : "",
        rating: rating ? `${rating} ★` : "",
        quality,
        genre: tags.join(" • "),
        url: fullUrl
      });
    });

    const hasNext = Boolean(
      doc.querySelector(".pagination .page-item a[rel='next'], .pagination a[href*='page=']")
    );
    return { items, hasNext };
  }

  function extractStory(doc) {
    const candidates = [
      doc.querySelector(".widget-body h2 > div")?.textContent,
      doc.querySelector(".widget-body .text-white p")?.textContent,
      doc.querySelector(".widget-body .text-white")?.textContent,
      doc.querySelector('meta[name="description"]')?.getAttribute("content")
    ];
    for (const c of candidates) {
      const clean = (c || "").replace(/\s+/g, " ").trim();
      if (clean && clean.length > 10 && !clean.includes("القصة")) return clean;
    }
    return "";
  }

  async function extractStreamsFromWatchUrl(watchUrl, baseUrl) {
    const { html, baseUrl: host, url: finalWatchUrl, userAgent } = await fetchHtml(watchUrl);
    const doc = parseDoc(html);
    const streams = [];
    const seen = new Set();

    doc.querySelectorAll("video source[src], source[src]").forEach((el) => {
      const src = (el.getAttribute("src") || "").trim();
      if (!src || seen.has(src)) return;
      seen.add(src);
      const size = (el.getAttribute("size") || el.getAttribute("data-quality") || "").trim();
      const label = size ? (size.endsWith("p") ? size : `${size}p`) : "تلقائي";
      streams.push({
        label,
        url: resolveUrl(src, host),
        referer: finalWatchUrl || `${host}/`,
        userAgent
      });
    });

    if (streams.length === 0) {
      doc.querySelectorAll('a[href*=".mp4"], a[href*=".m3u8"], a[href*=".mkv"]').forEach((el) => {
        const href = (el.getAttribute("href") || "").trim();
        if (!href || href.startsWith("vlc://") || href.startsWith("intent:") || seen.has(href)) return;
        seen.add(href);
        const txt = (el.textContent || "").replace(/\s+/g, " ").trim();
        streams.push({
          label: txt || "رابط مباشر",
          url: resolveUrl(href, host),
          referer: finalWatchUrl || `${host}/`,
          userAgent
        });
      });
    }

    streams.sort((a, b) => (parseInt(b.label, 10) || 0) - (parseInt(a.label, 10) || 0));
    return streams;
  }

  async function extractServersFromDetailDoc(doc, baseUrl) {
    const watchLinks = [];
    const seen = new Set();

    doc.querySelectorAll('a[href*="/watch/"]').forEach((a) => {
      const href = resolveUrl(a.getAttribute("href"), baseUrl);
      if (!href || seen.has(href)) return;
      seen.add(href);
      watchLinks.push(href);
    });

    // Some Akwam entries link through /link/ before /watch/
    if (watchLinks.length === 0) {
      const linkTargets = [];
      doc.querySelectorAll('a[href*="/link/"]').forEach((a) => {
        const href = resolveUrl(a.getAttribute("href"), baseUrl);
        if (href && !seen.has(href)) {
          seen.add(href);
          linkTargets.push(href);
        }
      });
      for (let i = 0; i < Math.min(linkTargets.length, 3); i++) {
        try {
          const res = await fetchHtml(linkTargets[i]);
          const lDoc = parseDoc(res.html);
          lDoc.querySelectorAll('a[href*="/watch/"]').forEach((a) => {
            const wh = resolveUrl(a.getAttribute("href"), res.baseUrl);
            if (wh && !seen.has(wh)) {
              seen.add(wh);
              watchLinks.push(wh);
            }
          });
        } catch (_) {}
      }
    }

    const servers = [];
    const allQualities = [];

    for (let i = 0; i < Math.min(watchLinks.length, 4); i++) {
      try {
        const variants = await extractStreamsFromWatchUrl(watchLinks[i], baseUrl);
        variants.forEach((v) => {
          if (!allQualities.some((x) => x.url === v.url)) {
            allQualities.push(v);
          }
        });
      } catch (_) {}
    }

    if (allQualities.length > 0) {
      allQualities.sort((a, b) => (parseInt(b.label, 10) || 0) - (parseInt(a.label, 10) || 0));
      servers.push({
        name: "سيرفر أكوام المباشر (متعدد الجودات)",
        quality: allQualities.map((q) => q.label).join(" / "),
        streams: allQualities
      });

      allQualities.forEach((q) => {
        servers.push({
          name: `أكوام • جودة ${q.label}`,
          quality: q.label,
          streams: [q, ...allQualities.filter((x) => x.url !== q.url)]
        });
      });
    }

    return servers;
  }

  function extractFullMetaLines(doc) {
    const metaLines = [];
    const seen = new Set();

    doc.querySelectorAll(".movie-cover .font-size-16, .movie-cover .font-size-14").forEach((el) => {
      const line = (el.textContent || "").replace(/\s+/g, " ").trim();
      if (line && !line.includes("http") && !seen.has(line)) {
        seen.add(line);
        metaLines.push(line);
      }
    });

    const badges = Array.from(doc.querySelectorAll(".movie-cover .badge, .widget-body .badge"))
      .map((b) => (b.textContent || "").replace(/\s+/g, " ").trim())
      .filter((t) => t && !seen.has(t));
    if (badges.length) {
      metaLines.push(`التصنيف : ${badges.join(" • ")}`);
    }

    const trailer = doc.querySelector('a[href*="youtube.com"], a[href*="youtu.be"]')?.getAttribute("href");
    if (trailer && !seen.has("trailer")) {
      seen.add("trailer");
    }

    return metaLines;
  }

  const akwamProvider = {
    id: "akwam",
    order: 1,
    name: "أكوام • Akwam",
    shortName: "أكوام",

    getSections() {
      return [
        { id: "recent", title: "أضيف حديثاً", path: "/recent" },
        { id: "movies", title: "جميع الأفلام", path: "/movies" },
        { id: "movies-ar", title: "أفلام عربية", path: "/movies?section=29" },
        { id: "movies-en", title: "أفلام أجنبية", path: "/movies?section=30" },
        { id: "movies-in", title: "أفلام هندية", path: "/movies?section=31&category=0&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "movies-as", title: "أفلام آسيوية", path: "/movies?section=33&category=0&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "movies-anime", title: "أفلام الأنمي", path: "/movies?section=30&category=30" },
        { id: "movies-netflix", title: "أفلام NETFLIX", path: "/movies?section=0&category=72&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "movies-2026", title: "أفلام 2026", path: "/movies?section=0&category=0&rating=0&year=2026&language=0&formats=0&quality=0" },
        { id: "movies-comedy", title: "أفلام كوميدي", path: "/movies?section=0&category=20&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "movies-war", title: "أفلام حربية", path: "/movies?section=29&category=25&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "movies-scifi", title: "أفلام خيال علمي", path: "/movies?section=0&category=24&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "movies-crime", title: "أفلام جريمة", path: "/movies?section=0&category=21&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series", title: "جميع المسلسلات", path: "/series" },
        { id: "series-ramadan", title: "مسلسلات رمضان", path: "/series?section=0&category=87&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-ar", title: "المسلسلات العربية", path: "/series?section=29" },
        { id: "series-en", title: "المسلسلات الأجنبية", path: "/series?section=30&category=0&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-tr", title: "المسلسلات التركية", path: "/series?section=32&category=0&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-netflix", title: "مسلسلات NETFLIX", path: "/series?section=0&category=72&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-comedy", title: "مسلسلات كوميدية", path: "/series?section=32&category=20&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-anime", title: "مسلسلات الأنمي", path: "/series?section=0&category=30&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-dubbed", title: "مسلسلات مدبلجة", path: "/series?section=0&category=71&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-family", title: "مسلسلات عائلية", path: "/series?section=0&category=33&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "series-history", title: "مسلسلات تاريخية", path: "/series?section=0&category=26&rating=0&year=0&language=0&formats=0&quality=0" },
        { id: "shows-plays", title: "المسرحيات", path: "/shows?section=45&category=0&rating=0&year=0&formats=0&quality=0" },
        { id: "shows-wwe", title: "المصارعة الحرة", path: "/shows?section=43&category=0&rating=0&year=0&formats=0&quality=0" },
        { id: "shows-docs", title: "البرامج الوثائقية", path: "/shows?section=46&category=0&rating=0&year=0&formats=0&quality=0" },
        { id: "shows-tv", title: "البرامج التلفزيونية", path: "/shows?section=42&category=0&rating=0&year=0&formats=0&quality=0" }
      ];
    },

    async getItems(section, page = 1) {
      let path = section?.path || "/movies";
      if (page > 1) {
        path += (path.includes("?") ? "&" : "?") + `page=${page}`;
      }
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async search(query, page = 1) {
      const q = encodeURIComponent(String(query || "").trim());
      const path = `/search?q=${q}${page > 1 ? `&page=${page}` : ""}`;
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async getDetails(item) {
      const { html, baseUrl } = await fetchHtml(item.url);
      const doc = parseDoc(html);

      const title = (doc.querySelector("h1.entry-title")?.textContent || item.title || "").replace(/\s+/g, " ").trim();
      const story = extractStory(doc) || item.story || "";
      const coverImg = doc.querySelector(".movie-cover img");
      const poster = cleanPoster(coverImg?.getAttribute("data-src") || coverImg?.getAttribute("src")) || item.poster || "";
      const metaLines = extractFullMetaLines(doc);

      const episodes = [];
      const seenEps = new Set();
      doc.querySelectorAll('#series-episodes .bg-primary2, a[href*="/episode/"]').forEach((node) => {
        const a = node.tagName === "A" ? node : node.querySelector("h2 a, a[href*='/episode/']");
        const href = resolveUrl(a?.getAttribute("href"), baseUrl);
        if (!href || !href.includes("/episode/") || seenEps.has(href)) return;
        seenEps.add(href);
        const epTitle = (a?.textContent || "").replace(/\s+/g, " ").trim() || `الحلقة ${episodes.length + 1}`;
        episodes.push({
          number: episodes.length + 1,
          title: epTitle,
          url: href,
          poster
        });
      });

      if (episodes.length > 0) {
        const ordered = episodes.reverse();
        return {
          type: "series",
          title,
          poster,
          story,
          metaLines,
          meta: metaLines.join(" • "),
          episodes: ordered
        };
      }

      const servers = await extractServersFromDetailDoc(doc, baseUrl);
      return {
        type: "movie",
        title,
        poster,
        story,
        metaLines,
        meta: metaLines.join(" • "),
        servers
      };
    },

    async getEpisodeServers(episode) {
      const { html, baseUrl } = await fetchHtml(episode.url);
      const doc = parseDoc(html);
      return extractServersFromDetailDoc(doc, baseUrl);
    },

    __test: {
      parseArchive,
      extractStory,
      extractFullMetaLines
    }
  };

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources[akwamProvider.id] = akwamProvider;
})();
