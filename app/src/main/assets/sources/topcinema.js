// app/src/main/assets/sources/topcinema.js — Streamixy Source for TopCinema (Ad-Free)
(function () {
  const HOSTS = [
    "https://topcinemaa.here",
    "https://topcinema.top"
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
    if (!s || s.includes("cover.jpg") || s.includes("blank.gif") || s.includes("placeholder")) return "";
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
    throw lastErr || new Error("تعذر الاتصال بمصدر توب سينما");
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
      const title = (
        card.querySelector("h3.title, h3, .Block--Info h3")?.textContent ||
        a.getAttribute("title") ||
        imgEl?.getAttribute("alt") ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim();

      if (!href || !title) return;
      const fullUrl = resolveUrl(href, baseUrl);
      if (seen.has(fullUrl)) return;
      seen.add(fullUrl);

      const poster = cleanPoster(
        imgEl?.getAttribute("data-src") || imgEl?.getAttribute("data-lazy-src") || imgEl?.getAttribute("src")
      );
      let quality = (card.querySelector(".ribbon, .quality")?.textContent || "").replace(/\s+/g, " ").trim();
      let rating = "";
      const genres = [];

      card.querySelectorAll("ul.Genres li").forEach((li) => {
        const t = (li.textContent || "").replace(/\s+/g, " ").trim();
        if (t) genres.push(t);
      });

      card.querySelectorAll("ul.liList li").forEach((li) => {
        const t = (li.textContent || "").replace(/\s+/g, " ").trim();
        if (!t) return;
        if (li.classList.contains("imdbRating")) {
          rating = t.replace(/[^\d.]/g, "");
        } else if (/1080|720|480|4k|hd|bluray|web|cam/i.test(t) && !quality) {
          quality = t;
        } else {
          genres.push(t);
        }
      });

      const isSeries = /مسلسل|حلقة|الموسم|موسم/i.test(title) || href.includes("/series/");

      items.push({
        id: fullUrl,
        source: "topcinema",
        type: isSeries ? "series" : "movie",
        title,
        poster: poster ? resolveUrl(poster, baseUrl) : "",
        rating,
        quality,
        genre: genres.slice(0, 3).join(" • "),
        url: fullUrl
      });
    });

    const hasNext = Boolean(
      doc.querySelector(".pagination a.next, a.next.page-numbers, .paginate a.next") || items.length >= 20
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
      doc.querySelector(".imdbS strong, .imdbRating")?.textContent ||
      item?.rating ||
      ""
    )
      .replace(/[^\d.]/g, "")
      .trim();
    if (ratingVal) metaLines.push(`التقييم : ★ ${ratingVal}`);

    doc.querySelectorAll("ul.RightTaxContent li").forEach((li) => {
      const label = (li.querySelector("span, strong")?.textContent || "").replace(/[:：]/g, "").replace(/\s+/g, " ").trim();
      const links = Array.from(li.querySelectorAll("a"))
        .map((a) => (a.textContent || "").replace(/\s+/g, " ").trim())
        .filter(Boolean)
        .join(" • ");
      const rawText = !links
        ? (li.textContent || "").replace(label, "").replace(/[:：]/g, "").replace(/\s+/g, " ").trim()
        : links;
      if (label && rawText) {
        const line = `${label} : ${rawText}`;
        if (!seen.has(line)) {
          seen.add(line);
          metaLines.push(line);
        }
      }
    });

    if (item?.quality && !metaLines.some((l) => l.includes("الجودة"))) {
      metaLines.push(`الجودة : ${item.quality}`);
    }
    return metaLines;
  }

  function extractStory(doc, item) {
    const candidates = [
      doc.querySelector(".story p, .story")?.textContent,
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
    let watchHtml = doc.documentElement?.innerHTML || "";
    let serverEls = Array.from(watchDoc.querySelectorAll(".watch--servers--list li.server--item"));

    if (serverEls.length === 0) {
      const watchAnchor = doc.querySelector('a[href*="/watch/"], a.watchBTN, .BTNSDownWatch a.watch');
      const watchHref = watchAnchor?.getAttribute("href")
        ? resolveUrl(watchAnchor.getAttribute("href"), baseUrl)
        : `${pageUrl.replace(/\/+$/, "")}/watch/`;
      const wRes = await fetchHtml(watchHref, pageUrl);
      watchHtml = wRes.html || "";
      watchDoc = parseDoc(watchHtml);
      watchPageUrl = wRes.url || watchHref;
      serverEls = Array.from(watchDoc.querySelectorAll(".watch--servers--list li.server--item"));
    }

    const ajaxBase =
      watchHtml.match(/MyAjaxURL\s*=\s*["']([^"']+)["']/)?.[1] ||
      `${new URL(watchPageUrl).origin}/wp-content/themes/movies2023/Ajaxat/`;
    const serverEndpoint = `${ajaxBase.replace(/\/+$/, "")}/Single/Server.php`;

    const candidates = serverEls.slice(0, 6).map((li, idx) => ({
      name: (li.querySelector("span")?.textContent || li.textContent || `سيرفر ${idx + 1}`).replace(/\s+/g, " ").trim(),
      id: li.getAttribute("data-id") || "",
      serverIdx: li.getAttribute("data-server") ?? String(idx),
      isActive: li.classList.contains("active")
    }));

    const initialIframe = watchDoc.querySelector(".player--iframe iframe[src]")?.getAttribute("src") || "";

    const resolved = await Promise.all(
      candidates.map(async (c, idx) => {
        try {
          let embedUrl = c.isActive && initialIframe ? initialIframe : "";
          if (!embedUrl && c.id) {
            const ajaxRes = await window.StreamixyHttp.post(
              serverEndpoint,
              {
                "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
                "X-Requested-With": "XMLHttpRequest",
                Referer: watchPageUrl
              },
              `id=${encodeURIComponent(c.id)}&i=${encodeURIComponent(c.serverIdx)}`
            );
            if (ajaxRes.ok && ajaxRes.body) {
              embedUrl = parseDoc(ajaxRes.body).querySelector("iframe[src]")?.getAttribute("src") || "";
            }
          }
          if (!embedUrl && idx === 0 && initialIframe) embedUrl = initialIframe;
          if (!embedUrl) return null;

          const streams = await resolveStreamFromEmbed(embedUrl, watchPageUrl);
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

  function extractEpisodesFromDoc(doc, baseUrl, fallbackPoster) {
    const episodes = [];
    const seen = new Set();
    doc.querySelectorAll("section.allepcont .row > a, .allepcont a, .Episodes--List a").forEach((a) => {
      const href = resolveUrl(a.getAttribute("href"), baseUrl);
      if (!href || seen.has(href)) return;
      seen.add(href);
      const epTitle = (
        a.querySelector(".ep-info h2, h2, h3")?.textContent ||
        a.getAttribute("title") ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim() || `الحلقة ${episodes.length + 1}`;
      const epNumText = (a.querySelector(".epnum")?.textContent || "").replace(/[^\d]/g, "");
      const img = a.querySelector("img");
      const epPoster = cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src")) || fallbackPoster || "";
      episodes.push({
        number: parseInt(epNumText, 10) || episodes.length + 1,
        title: epTitle,
        url: href,
        poster: epPoster ? resolveUrl(epPoster, baseUrl) : fallbackPoster
      });
    });
    return episodes;
  }

  const topcinemaProvider = {
    id: "topcinema",
    order: 5,
    name: "توب سينما • TopCinema",
    shortName: "توب سينما",

    getSections() {
      return [
        { id: "recent", title: "المضاف حديثاً", path: "/recent/" },
        { id: "movies", title: "جميع الأفلام", path: "/movies/" },
        { id: "movies-foreign", title: "أفلام أجنبي", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a-8/" },
        { id: "movies-anime", title: "أفلام أنمي", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%86%d9%85%d9%8a-2/" },
        { id: "movies-asian", title: "أفلام آسيوي", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a/" },
        { id: "movies-netflix", title: "أفلام نتفليكس", path: "/netflix-movies/" },
        { id: "movies-collections", title: "سلاسل الأفلام", path: "/movies-collections/" },
        { id: "movies-top-imdb", title: "الأعلى تقييماً IMDB", path: "/top-rating-imdb/" },
        { id: "series-foreign", title: "مسلسلات أجنبي", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
        { id: "series-foreign-eps", title: "أحدث الحلقات الأجنبية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/?key=episodes" },
        { id: "series-foreign-netflix", title: "أجنبي نتفليكس", path: "/netflix-series/?cat=7" },
        { id: "series-foreign-packs", title: "مسلسلات أجنبي برابط واحد", path: "/full-packs/?cat=7" },
        { id: "series-top-imdb", title: "المسلسلات الأعلى تقييماً IMDB", path: "/top-rating-imdb-series/" },
        { id: "series-asian", title: "القسم الآسيوي", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
        { id: "series-asian-eps", title: "أحدث الحلقات الآسيوية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/?key=episodes" },
        { id: "series-asian-netflix", title: "آسيوي نتفليكس", path: "/netflix-series/?cat=9" },
        { id: "series-asian-packs", title: "مسلسلات آسيوية برابط واحد", path: "/full-packs/?cat=9" },
        { id: "anime", title: "الأنمي", path: "/category/anime-series/" },
        { id: "anime-eps", title: "أحدث حلقات الأنمي", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d9%86%d9%85%d9%8a/?key=episodes" },
        { id: "anime-netflix", title: "أنمي نتفليكس", path: "/netflix-series/?cat=8" },
        { id: "anime-packs", title: "مسلسلات أنمي برابط واحد", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d9%86%d9%85%d9%8a/?key=fullPack" }
      ];
    },

    async getItems(section, page = 1) {
      let path = section?.path || "/movies/";
      if (page > 1) {
        const [pathname, query] = path.split("?");
        const clean = pathname.replace(/\/+$/, "");
        path = `${clean}/page/${page}/${query ? "?" + query : ""}`;
      }
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async search(query, page = 1) {
      const q = encodeURIComponent(String(query || "").trim());
      const path = page > 1 ? `/search/page/${page}/?query=${q}&type=all` : `/search/?query=${q}&type=all`;
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async getDetails(item) {
      const { html, baseUrl, url: finalUrl } = await fetchHtml(item.url);
      const doc = parseDoc(html);

      const title = (
        doc.querySelector("h1.post-title, h1:not(.Logo--Title)")?.textContent ||
        item.title ||
        ""
      ).replace(/\s+/g, " ").trim();
      const posterEl = doc.querySelector(".MainSingle .left .image img, .Poster--Block img, .Poster img");
      const ogImg = doc.querySelector('meta[property="og:image"]')?.getAttribute("content");
      const poster = cleanPoster(posterEl?.getAttribute("data-src") || posterEl?.getAttribute("src") || ogImg) || item.poster || "";

      const story = extractStory(doc, item);
      const metaLines = extractFullMetaLines(doc, item);

      let episodes = extractEpisodesFromDoc(doc, baseUrl, poster);

      // If this is a series root page with .allseasonss seasons, fetch all seasons' episodes
      const seasonLinks = Array.from(doc.querySelectorAll(".allseasonss .Small--Box.Season a[href], .allseasonss .Block--Item a[href]"))
        .map((a) => resolveUrl(a.getAttribute("href"), baseUrl))
        .filter(Boolean);

      if (episodes.length === 0 && seasonLinks.length > 0) {
        const seasonDocs = await Promise.all(
          seasonLinks.slice(0, 6).map(async (sUrl) => {
            try {
              const sRes = await fetchHtml(sUrl, finalUrl || item.url);
              return extractEpisodesFromDoc(parseDoc(sRes.html), sRes.baseUrl, poster);
            } catch (_) {
              return [];
            }
          })
        );
        episodes = seasonDocs.flat();
      }

      const isSpecificEpisode = /الحلقة\s*\d+/i.test(title);
      if (episodes.length > 0 && !isSpecificEpisode) {
        return {
          type: "series",
          title,
          poster,
          story,
          metaLines,
          meta: metaLines.join(" • "),
          episodes
        };
      }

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
  window.StreamixySources[topcinemaProvider.id] = topcinemaProvider;
})();
