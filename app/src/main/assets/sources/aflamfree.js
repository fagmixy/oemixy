// app/src/main/assets/sources/aflamfree.js — Streamixy Source for AflamFree (Ad-Free)
(function () {
  const HOSTS = [
    "https://aflamfree.one"
  ];

  let activeHost = HOSTS[0];

  function resolveUrl(href, baseUrl) {
    if (!href) return "";
    const clean = String(href).trim();
    if (clean.startsWith("//")) return "https:" + clean;
    if (/^https?:\/\//i.test(clean)) return clean;
    const root = String(baseUrl || activeHost).replace(/\/+$/, "");
    return clean.startsWith("/") ? `${root}${clean}` : `${root}/${clean}`;
  }

  function cleanPoster(src) {
    if (!src) return "";
    const s = String(src).trim();
    if (!s || s.includes("load.jpg") || s.includes("blank.gif") || s.includes("placeholder")) return "";
    return s;
  }

  function parseDoc(html) {
    return new DOMParser().parseFromString(html || "", "text/html");
  }

  async function fetchHtml(urlOrPath, customReferer, useWebView = false) {
    const isFull = /^https?:\/\//i.test(urlOrPath);
    const hostsToTry = isFull ? [null] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;

    for (const host of hostsToTry) {
      const target = isFull ? urlOrPath : resolveUrl(urlOrPath, host);
      const refOrigin = customReferer || (isFull ? new URL(target).origin + "/" : host + "/");
      const headers = {
        Referer: refOrigin,
        "Accept-Language": "ar,en-US;q=0.9,en;q=0.8"
      };
      if (useWebView) headers["X-Use-WebView"] = "1";
      try {
        const res = await window.StreamixyHttp.get(target, headers);
        if (!res.ok || !res.body) throw new Error(`HTTP ${res.status || 0}`);
        if (host) activeHost = host;
        return {
          html: res.body,
          baseUrl: host || new URL(res.url || target).origin,
          url: res.url || target,
          userAgent: res.userAgent || ""
        };
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بمصدر أفلام فري");
  }

  function parseArchive(doc, baseUrl) {
    const items = [];
    const seen = new Set();
    const cards = doc.querySelectorAll(".Small--Box, .Block--Item");

    cards.forEach((card) => {
      const a = card.querySelector("a[href]");
      if (!a) return;
      const href = (a.getAttribute("href") || "").trim();
      const imgEl = card.querySelector("img");
      const rawTitle = (
        card.querySelector("h3.title, h3, h2")?.textContent ||
        a.getAttribute("title") ||
        imgEl?.getAttribute("alt") ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim();

      if (!href || !rawTitle) return;
      const fullUrl = resolveUrl(href, baseUrl);
      if (seen.has(fullUrl)) return;
      seen.add(fullUrl);

      const poster = cleanPoster(
        imgEl?.getAttribute("data-src") || imgEl?.getAttribute("data-lazy-src") || imgEl?.getAttribute("src")
      );
      let genre = "";
      let quality = "";
      let rating = "";

      card.querySelectorAll("ul.liList li, ul.Genres li").forEach((li) => {
        const t = (li.textContent || "").replace(/\s+/g, " ").trim();
        if (!t) return;
        if (li.classList.contains("imdbRating") || /^\d+(\.\d+)?$/.test(t)) {
          rating = t.replace(/[^\d.]/g, "");
        } else if (/1080|720|480|4k|hd|bluray|web|cam|ts/i.test(t)) {
          quality = t;
        } else if (!genre) {
          genre = t;
        }
      });

      const title = rawTitle.replace(/\s+و\s*$/, "").trim();
      const isSeries = /مسلسل|حلقة|الموسم/i.test(title) || href.includes("/series");

      items.push({
        id: fullUrl,
        source: "aflamfree",
        type: isSeries ? "series" : "movie",
        title,
        poster: poster ? resolveUrl(poster, baseUrl) : "",
        rating,
        quality,
        genre,
        url: fullUrl
      });
    });

    const hasNext = Boolean(
      doc.querySelector(".pagination a.next, .pagination a.page-numbers[href*='paged='], .pagination a.page-numbers[href*='/page/']")
    );
    return { items, hasNext };
  }

  function unpackDeanEdwards(html) {
    const out = [];
    const regex = /eval\(function\(p,a,c,k,e,[dr]\)\{[\s\S]*?\}\('([\s\S]*?)',\s*(\d+),\s*(\d+),\s*'([\s\S]*?)'\.split\('\|'\)/g;
    let match;
    while ((match = regex.exec(html)) !== null) {
      try {
        const p = match[1];
        const a = parseInt(match[2], 10);
        let c = parseInt(match[3], 10);
        const k = match[4].split("|");
        const e = (num) => (num < a ? "" : e(Math.floor(num / a))) + ((num %= a) > 35 ? String.fromCharCode(num + 29) : num.toString(36));
        const dict = {};
        while (c--) dict[e(c)] = k[c] || e(c);
        out.push(p.replace(/\b\w+\b/g, (w) => dict[w] || w));
      } catch (_) {}
    }
    return out.join("\n");
  }

  function extractMediaUrlsFromText(text, refererOrigin, userAgent) {
    const streams = [];
    const seen = new Set();
    const matches = text.match(/https?:\/\/[^\s"'<>\\]+\.(?:m3u8|mp4)[^\s"'<>\\]*/gi) || [];

    for (const raw of matches) {
      const clean = raw.replace(/\\u002F/g, "/").replace(/\\/g, "");
      if (
        seen.has(clean) ||
        clean.includes(".mp4.jpg") ||
        clean.includes("/trailer") ||
        clean.includes("googleads")
      ) {
        continue;
      }
      seen.add(clean);
      let label = clean.includes(".m3u8") ? "تلقائي (HLS)" : "MP4 مباشر";
      if (/1080/i.test(clean)) label = "1080p";
      else if (/720/i.test(clean)) label = "720p";
      else if (/480/i.test(clean)) label = "480p";
      else if (/master\.m3u8/i.test(clean)) label = "تلقائي (Master HLS)";

      streams.push({
        label,
        url: clean,
        referer: refererOrigin,
        userAgent: userAgent || ""
      });
    }

    streams.sort((a, b) => {
      const aScore = a.url.includes("master") ? 10000 : parseInt(a.label, 10) || 0;
      const bScore = b.url.includes("master") ? 10000 : parseInt(b.label, 10) || 0;
      return bScore - aScore;
    });
    return streams;
  }

  async function resolveStreamFromEmbed(embedUrl, watchPageUrl) {
    const watchOrigin = new URL(watchPageUrl).origin + "/";
    const targetUrl = resolveUrl(embedUrl, watchOrigin);

    try {
      const res = await fetchHtml(targetUrl, watchPageUrl, false);
      const combined = res.html + "\n" + unpackDeanEdwards(res.html);
      const direct = extractMediaUrlsFromText(combined, new URL(res.url).origin + "/", res.userAgent);
      if (direct.length > 0) return direct;
    } catch (_) {}

    // Fallback via WebView for SPA embeds (e.g. Byse / Dood / Streamtape)
    try {
      const wvRes = await fetchHtml(targetUrl, watchPageUrl, true);
      const wvCombined = wvRes.html + "\n" + unpackDeanEdwards(wvRes.html);
      const wvStreams = extractMediaUrlsFromText(wvCombined, new URL(wvRes.url).origin + "/", wvRes.userAgent);
      if (wvStreams.length > 0) return wvStreams;
    } catch (_) {}

    return [];
  }

  function extractFullMetaLines(doc, item) {
    const metaLines = [];
    const seen = new Set();

    const ratingVal = (
      doc.querySelector('[itemprop="ratingValue"]')?.textContent ||
      doc.querySelector(".imdbS strong, .imdbRating")?.textContent ||
      item?.rating ||
      ""
    )
      .replace(/[^\d.]/g, "")
      .trim();
    if (ratingVal) {
      metaLines.push(`التقييم : ★ ${ratingVal}`);
    }

    const dir = (doc.querySelector('[itemprop="director"] [itemprop="name"], [itemprop="director"]')?.textContent || "")
      .replace(/\s+/g, " ")
      .trim();
    if (dir) metaLines.push(`المخرج : ${dir}`);

    const datePub = (doc.querySelector('[itemprop="datePublished"]')?.textContent || "").replace(/\s+/g, " ").trim();
    if (datePub) metaLines.push(`تاريخ النشر : ${datePub}`);

    doc.querySelectorAll(".RightTaxContent li, .SingleInfo li, .taxBox li").forEach((li) => {
      const label = (li.querySelector("span, strong")?.textContent || "").replace(/[:：]/g, "").replace(/\s+/g, " ").trim();
      const links = Array.from(li.querySelectorAll("a"))
        .map((a) => (a.textContent || "").replace(/\s+/g, " ").trim())
        .filter(Boolean)
        .join(" • ");
      if (label && links) {
        const line = `${label} : ${links}`;
        if (!seen.has(line)) {
          seen.add(line);
          metaLines.push(line);
        }
      }
    });

    if (item?.quality && !metaLines.some((l) => l.includes("الجودة"))) {
      metaLines.push(`الجودة : ${item.quality}`);
    }
    if (item?.genre && !metaLines.some((l) => l.includes("النوع") || l.includes("التصنيف"))) {
      metaLines.push(`التصنيف : ${item.genre}`);
    }

    return metaLines;
  }

  function extractStory(doc, item) {
    const candidates = [
      doc.querySelector('[itemprop="description"]')?.textContent,
      doc.querySelector(".story p, .StoryLine p, .post-story")?.textContent,
      doc.querySelector('meta[property="og:description"]')?.getAttribute("content"),
      doc.querySelector('meta[name="description"]')?.getAttribute("content"),
      item?.story
    ];
    for (const c of candidates) {
      const clean = (c || "").replace(/\s+/g, " ").trim();
      if (clean && clean.length > 10) return clean;
    }
    return "";
  }

  async function extractServersFromDetailDoc(doc, baseUrl, pageUrl) {
    let watchDoc = doc;
    let watchPageUrl = pageUrl;
    let serverEls = Array.from(watchDoc.querySelectorAll("#WatchList ul#watch li[data-watch], .ServersList li[data-watch]"));

    if (serverEls.length === 0) {
      const watchAnchor = doc.querySelector('a[href*="/watch"]');
      const watchHref = watchAnchor?.getAttribute("href")
        ? resolveUrl(watchAnchor.getAttribute("href"), baseUrl)
        : `${pageUrl.replace(/\/+$/, "")}/watch`;
      const wRes = await fetchHtml(watchHref, pageUrl);
      watchDoc = parseDoc(wRes.html);
      watchPageUrl = wRes.url || watchHref;
      serverEls = Array.from(watchDoc.querySelectorAll("#WatchList ul#watch li[data-watch], .ServersList li[data-watch]"));
    }

    const candidates = serverEls.slice(0, 6).map((li, idx) => ({
      name: (li.textContent || `سيرفر ${idx + 1}`).replace(/\s+/g, " ").trim(),
      embedUrl: (li.getAttribute("data-watch") || "").trim()
    })).filter((c) => Boolean(c.embedUrl));

    const resolved = await Promise.all(
      candidates.map(async (c) => {
        try {
          const streams = await resolveStreamFromEmbed(c.embedUrl, watchPageUrl);
          if (!streams.length) return null;
          return {
            name: c.name,
            quality: streams.map((s) => s.label).slice(0, 2).join(" / "),
            streams
          };
        } catch (_) {
          return null;
        }
      })
    );

    return resolved.filter(Boolean);
  }

  const aflamfreeProvider = {
    id: "aflamfree",
    order: 4,
    name: "أفلام فري • AflamFree",
    shortName: "أفلام فري",

    getSections() {
      return [
        { id: "last", title: "المضاف حديثاً", path: "/last" },
        { id: "foreign", title: "أفلام أجنبية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9" },
        { id: "action", title: "أفلام الأكشن", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d8%a3%d9%83%d8%b4%d9%86" },
        { id: "horror", title: "أفلام الرعب", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d8%b1%d8%b9%d8%a8" },
        { id: "romance", title: "أفلام الرومانسية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d8%b1%d9%88%d9%85%d8%a7%d9%86%d8%b3%d9%8a%d8%a9" },
        { id: "comedy", title: "أفلام الكوميديا", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d9%83%d9%88%d9%85%d9%8a%d8%af%d9%8a%d8%a7" },
        { id: "crime", title: "أفلام الجريمة", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d8%ac%d8%b1%d9%8a%d9%85%d8%a9" },
        { id: "thriller", title: "أفلام الإثارة", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d8%a5%d8%ab%d8%a7%d8%b1%d8%a9" },
        { id: "adventure", title: "أفلام المغامرات", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d9%85%d8%ba%d8%a7%d9%85%d8%b1%d8%a7%d8%aa" },
        { id: "drama", title: "أفلام الدراما", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%84%d8%af%d8%b1%d8%a7%d9%85%d8%a7" },
        { id: "indian", title: "أفلام هندية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a%d9%87" },
        { id: "turkish", title: "أفلام تركية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9" },
        { id: "asian", title: "أفلام آسيوية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9" },
        { id: "cartoon", title: "كارتون وانمي", path: "/category/%d9%83%d8%a7%d8%b1%d8%aa%d9%88%d9%86-%d9%88%d8%a7%d9%86%d9%85%d9%8a" },
        { id: "r-rated", title: "أفلام بتصنيف R", path: "/tag/r-rated-movies" },
        { id: "adults-cat", title: "أفلام للكبار فقط", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a%d8%a9/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%84%d9%84%d9%83%d8%a8%d8%a7%d8%b1-%d9%81%d9%82%d8%b7" }
      ];
    },

    async getItems(section, page = 1) {
      let path = section?.path || "/last";
      if (page > 1) {
        if (path === "/last") {
          path = `/last?paged=${page}`;
        } else {
          path = `${path.replace(/\/+$/, "")}/page/${page}`;
        }
      }
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async search(query, page = 1) {
      const q = encodeURIComponent(String(query || "").trim());
      const path = page > 1 ? `/?s=${q}&paged=${page}` : `/?s=${q}`;
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async getDetails(item) {
      const { html, baseUrl, url: finalUrl } = await fetchHtml(item.url);
      const doc = parseDoc(html);

      const title = (doc.querySelector("h1")?.textContent || item.title || "").replace(/\s+/g, " ").trim();
      const posterEl = doc.querySelector('.MainSingle img[itemprop="image"], .MainSingle img, .Poster img');
      const ogImg = doc.querySelector('meta[property="og:image"]')?.getAttribute("content");
      const poster = cleanPoster(posterEl?.getAttribute("data-src") || posterEl?.getAttribute("src") || ogImg) || item.poster || "";

      const story = extractStory(doc, item);
      const metaLines = extractFullMetaLines(doc, item);
      const servers = await extractServersFromDetailDoc(doc, baseUrl, finalUrl || item.url);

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
      const { html, baseUrl, url: finalUrl } = await fetchHtml(episode.url);
      return extractServersFromDetailDoc(parseDoc(html), baseUrl, finalUrl || episode.url);
    },

    __test: {
      parseArchive,
      unpackDeanEdwards,
      extractMediaUrlsFromText,
      extractFullMetaLines,
      extractStory
    }
  };

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources[aflamfreeProvider.id] = aflamfreeProvider;
})();
