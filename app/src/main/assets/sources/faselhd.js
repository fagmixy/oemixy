// app/src/main/assets/sources/faselhd.js — Streamixy Source for FaselHD (Ad-Free + Cloudflare WebView Support)
(function () {
  const HOSTS = [
    "https://www.faselhd.cc",
    "https://www.faselhd.club"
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
    if (!s || s.includes("blank.gif") || s.includes("placeholder")) return "";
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
      if (useWebView) {
        headers["X-Use-WebView"] = "1";
      }
      try {
        const res = await window.StreamixyHttp.get(target, headers);
        if (!res.ok || !res.body) {
          const err = new Error(res.error || `HTTP ${res.status || 0}`);
          if (res.cancelled || res.cfAttempted) {
            throw err;
          }
          throw err;
        }
        if (host) activeHost = host;
        return {
          html: res.body,
          baseUrl: host || new URL(res.url || target).origin,
          url: res.url || target,
          userAgent: res.userAgent || ""
        };
      } catch (e) {
        lastErr = e;
        if (String(e.message || "").includes("إلغاء") || String(e.message || "").includes("Cloudflare")) {
          break;
        }
      }
    }
    throw lastErr || new Error("تعذر الاتصال بمصدر فاصل إعلاني");
  }

  function parseArchive(doc, baseUrl) {
    const items = [];
    const seen = new Set();
    let cards = doc.querySelectorAll("#postList .postDiv, .postList .postDiv, .block-post, article.post");
    if (!cards.length) {
      cards = doc.querySelectorAll(".postDiv, .movieArticle");
    }

    cards.forEach((card) => {
      const linkEl = card.querySelector("a[href]") || card;
      const imgEl = card.querySelector("img");
      const titleEl = card.querySelector(".h1, .title, h2, h3, .post-title");

      const href = (linkEl?.getAttribute("href") || "").trim();
      const title = (
        titleEl?.textContent ||
        imgEl?.getAttribute("alt") ||
        linkEl?.getAttribute("title") ||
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
      const quality = card.querySelector(".quality, .label-quality")?.textContent?.replace(/\s+/g, " ").trim() || "";
      const genre = card.querySelector(".cat")?.textContent?.replace(/\s+/g, " ").trim() || "";
      const ratingRaw = card.querySelector(".pImdb, .rate, .rating")?.textContent?.replace(/\s+/g, " ").trim() || "";
      const rating = ratingRaw ? `${ratingRaw} ★` : "";

      const isSeries =
        href.includes("/series") ||
        href.includes("/seasons") ||
        href.includes("/anime") ||
        /مسلسل|أنمي|انمي|موسم|حلقة/i.test(title);

      items.push({
        id: fullUrl,
        source: "faselhd",
        type: isSeries ? "series" : "movie",
        title,
        poster: poster ? resolveUrl(poster, baseUrl) : "",
        rating,
        quality,
        genre,
        url: fullUrl
      });
    });

    const hasNext = Boolean(doc.querySelector(".pagination a, a.next"));
    return { items, hasNext };
  }

  function extractFullMetaLines(doc, item) {
    const metaLines = [];
    const seen = new Set();

    doc.querySelectorAll("#singleList span, #singleList div > span, .singleInfo span").forEach((el) => {
      const line = (el.textContent || "").replace(/\s+/g, " ").trim();
      if (line && line.length > 2 && !line.startsWith("#") && !seen.has(line)) {
        seen.add(line);
        metaLines.push(line);
      }
    });

    const imdb = doc.querySelector(".imdbRating .ratingValue, .pImdb, .rate")?.textContent?.replace(/\s+/g, " ").trim();
    if (imdb && !metaLines.some((m) => m.includes(imdb))) {
      metaLines.unshift(`التقييم : ★ ${imdb}`);
    } else if (item?.rating && !metaLines.some((m) => m.includes("★"))) {
      metaLines.unshift(`التقييم : ${item.rating}`);
    }

    return metaLines;
  }

  async function extractStreamsFromPlayerPage(playerUrl, baseUrl) {
    // video_player generates m3u8 / hd_btn dynamically in JS -> load in WebView so JS runs
    const { html, baseUrl: host, userAgent } = await fetchHtml(playerUrl, `${baseUrl}/`, true);
    const doc = parseDoc(html);
    const streams = [];
    const seen = new Set();

    doc.querySelectorAll("button.hd_btn[data-url], [data-url*='.m3u8'], video source[src], video[src]").forEach((el) => {
      const raw = (el.getAttribute("data-url") || el.getAttribute("src") || "").trim();
      if (!raw || !/^https?:\/\//i.test(raw) || seen.has(raw)) return;
      seen.add(raw);
      const txt = (el.textContent || el.getAttribute("label") || "").replace(/\s+/g, " ").trim();
      let label = txt || "تلقائي (HLS)";
      if (/1080/i.test(raw)) label = "1080p";
      else if (/720/i.test(raw)) label = "720p";
      else if (/480/i.test(raw)) label = "480p";
      else if (/360/i.test(raw)) label = "360p";
      else if (/master|auto/i.test(raw + txt)) label = "تلقائي (Master HLS)";
      streams.push({
        label,
        url: raw,
        referer: `${host}/`,
        userAgent
      });
    });

    const m3u8Matches = html.match(/https?:\/\/[^\s"'<>\\]+\.m3u8[^\s"'<>\\]*/gi) || [];
    for (const raw of m3u8Matches) {
      const clean = raw.replace(/\\u002F/g, "/").replace(/\\/g, "").replace(/&amp;/g, "&");
      if (seen.has(clean)) continue;
      seen.add(clean);

      let label = "تلقائي (HLS)";
      if (/1080/i.test(clean)) label = "1080p";
      else if (/720/i.test(clean)) label = "720p";
      else if (/480/i.test(clean)) label = "480p";
      else if (/360/i.test(clean)) label = "360p";
      else if (/master/i.test(clean)) label = "تلقائي (Master HLS)";

      streams.push({
        label,
        url: clean,
        referer: `${host}/`,
        userAgent
      });
    }

    const mp4Matches = html.match(/https?:\/\/[^\s"'<>\\]+\.mp4[^\s"'<>\\]*/gi) || [];
    for (const raw of mp4Matches) {
      const clean = raw.replace(/\\/g, "");
      if (seen.has(clean)) continue;
      seen.add(clean);
      streams.push({
        label: "MP4 مباشر",
        url: clean,
        referer: `${host}/`,
        userAgent
      });
    }

    streams.sort((a, b) => {
      const aMaster = a.url.includes("master") ? 10000 : parseInt(a.label, 10) || 0;
      const bMaster = b.url.includes("master") ? 10000 : parseInt(b.label, 10) || 0;
      return bMaster - aMaster;
    });

    return streams;
  }

  async function extractServersFromDetailDoc(doc, baseUrl) {
    const serverEntries = [];
    const seenUrls = new Set();

    doc.querySelectorAll(".tabs-ul li").forEach((li, idx) => {
      const onclick = li.getAttribute("onclick") || "";
      const match = onclick.match(/['"](https?:\/\/[^'"]+|\/video_player[^'"]+)['"]/);
      const rawUrl = match ? match[1] : li.getAttribute("data-url") || li.getAttribute("data-src") || "";
      if (!rawUrl) return;
      const fullUrl = resolveUrl(rawUrl, baseUrl);
      if (seenUrls.has(fullUrl)) return;
      seenUrls.add(fullUrl);
      const label = (li.textContent || "").replace(/\s+/g, " ").trim() || `سيرفر المشاهدة #${idx + 1}`;
      serverEntries.push({ name: label, playerUrl: fullUrl });
    });

    const iframe = doc.querySelector('iframe[name="player_iframe"], .signleWatch iframe');
    const iframeUrl = iframe?.getAttribute("data-src") || iframe?.getAttribute("src") || "";
    if (iframeUrl && !seenUrls.has(resolveUrl(iframeUrl, baseUrl))) {
      serverEntries.push({
        name: "السيرفر الافتراضي",
        playerUrl: resolveUrl(iframeUrl, baseUrl)
      });
    }

    const servers = [];
    for (const entry of serverEntries) {
      try {
        const streams = await extractStreamsFromPlayerPage(entry.playerUrl, baseUrl);
        if (streams.length > 0) {
          servers.push({
            name: entry.name,
            quality: streams.map((s) => s.label).slice(0, 4).join(" / "),
            streams
          });
        }
      } catch (_) {}
    }
    return servers;
  }

  function extractEpisodes(doc, baseUrl, poster) {
    const episodes = [];
    const seenEps = new Set();
    doc.querySelectorAll("#epAll a, .epAll a, .episodes-list a").forEach((a) => {
      const href = resolveUrl(a.getAttribute("href"), baseUrl);
      if (!href || seenEps.has(href)) return;
      seenEps.add(href);
      const epTitle = (a.textContent || "").replace(/\s+/g, " ").trim() || `الحلقة ${episodes.length + 1}`;
      episodes.push({
        number: episodes.length + 1,
        title: epTitle,
        url: href,
        poster
      });
    });
    return episodes;
  }

  const faselhdProvider = {
    id: "faselhd",
    order: 2,
    name: "فاصل إعلاني • FaselHD",
    shortName: "فاصل إعلاني",

    getSections() {
      return [
        { id: "recent", title: "المضاف حديثاً", path: "/most_recent" },
        { id: "all-movies", title: "جميع الأفلام", path: "/all-movies" },
        { id: "movies", title: "أفلام أجنبي", path: "/movies" },
        { id: "movies-dubbed", title: "أفلام مدبلجة", path: "/dubbed-movies" },
        { id: "movies-hindi", title: "أفلام هندي", path: "/hindi" },
        { id: "movies-asian", title: "أفلام آسيوي", path: "/asian-movies" },
        { id: "movies-anime", title: "أفلام أنمي", path: "/anime-movies" },
        { id: "movies-oscars", title: "أفلام الأوسكار", path: "/oscars-winners" },
        { id: "movies-top-votes", title: "أفلام الأعلى تصويتاً", path: "/movies_top_votes" },
        { id: "movies-top-views", title: "أفلام الأعلى مشاهدة", path: "/movies_top_views" },
        { id: "movies-collections", title: "سلاسل الأفلام", path: "/movies_collections" },
        { id: "series", title: "مسلسلات أجنبي", path: "/series" },
        { id: "episodes-recent", title: "أحدث حلقات المسلسلات", path: "/episodes" },
        { id: "series-top-views", title: "مسلسلات الأعلى مشاهدة", path: "/series_top_views" },
        { id: "series-top-imdb", title: "مسلسلات الأعلى تقييماً IMDB", path: "/series_top_imdb" },
        { id: "series-short", title: "المسلسلات القصيرة", path: "/short_series" },
        { id: "series-asian", title: "مسلسلات آسيوي", path: "/asian-series" },
        { id: "asian-episodes", title: "أحدث حلقات الآسيوي", path: "/asian-episodes" },
        { id: "asian-top-views", title: "آسيوي الأعلى مشاهدة", path: "/asian_top_views" },
        { id: "anime", title: "جميع الأنمي", path: "/anime" },
        { id: "anime-episodes", title: "أحدث حلقات الأنمي", path: "/anime-episodes" },
        { id: "anime-top-views", title: "الأنمي الأعلى مشاهدة", path: "/anime_top_views" },
        { id: "tvshows", title: "برامج تلفزيونية", path: "/tvshows" },
        { id: "tvepisodes", title: "أحدث حلقات البرامج", path: "/tvepisodes" },
        { id: "tvshows-top-views", title: "البرامج الأعلى مشاهدة", path: "/tvshows_top_views" }
      ];
    },

    async getItems(section, page = 1) {
      let path = section?.path || "/movies";
      if (page > 1) {
        const clean = path.replace(/\/+$/, "");
        path = `${clean}/page/${page}`;
      }
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async search(query, page = 1) {
      const q = encodeURIComponent(String(query || "").trim());
      const path = `/?s=${q}${page > 1 ? `&paged=${page}` : ""}`;
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async getDetails(item) {
      const { html, baseUrl } = await fetchHtml(item.url);
      const doc = parseDoc(html);

      const title = (doc.querySelector("h1.title, h1.entry-title, h1")?.textContent || item.title || "")
        .replace(/\s+/g, " ")
        .trim();
      const story = (
        doc.querySelector(".singleDesc p, .singleDesc, .story")?.textContent ||
        doc.querySelector("meta[name='description']")?.getAttribute("content") ||
        item.story ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim();

      const posterEl = doc.querySelector(".posterImg img, .poster img, .movie-poster img");
      const poster = cleanPoster(posterEl?.getAttribute("data-src") || posterEl?.getAttribute("src")) || item.poster || "";
      const metaLines = extractFullMetaLines(doc, item);

      const episodes = extractEpisodes(doc, baseUrl, poster);

      // If this page belongs to an individual episode and already has player tabs, return servers directly unless user opened a season page
      const hasPlayerTabs = Boolean(doc.querySelector(".tabs-ul li, iframe[name='player_iframe']"));
      const isSpecificEpisode = /الحلقة\s*\d+/i.test(title) || item.url.includes("/episodes/");

      if (episodes.length > 0 && !(isSpecificEpisode && hasPlayerTabs)) {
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
      extractFullMetaLines,
      extractEpisodes
    }
  };

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources[faselhdProvider.id] = faselhdProvider;
})();
