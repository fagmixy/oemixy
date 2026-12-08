// app/src/main/assets/sources/arabseed.js — Streamixy Source for ArabSeed / MySeed (Ad-Free)
(function () {
  const HOSTS = [
    "https://m.myseed.tv",
    "https://arabseed.show",
    "https://asd.homes"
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

  async function fetchHtml(urlOrPath, customReferer) {
    const isFull = /^https?:\/\//i.test(urlOrPath);
    const hostsToTry = isFull ? [null] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;

    for (const host of hostsToTry) {
      const target = isFull ? urlOrPath : resolveUrl(urlOrPath, host);
      const refOrigin = customReferer || (isFull ? new URL(target).origin + "/" : host + "/");
      try {
        const res = await window.StreamixyHttp.get(target, {
          Referer: refOrigin,
          "Accept-Language": "ar,en-US;q=0.9,en;q=0.8"
        });
        if (!res.ok || !res.body) throw new Error(`HTTP ${res.status || 0}`);
        if (host) activeHost = host;
        return { html: res.body, baseUrl: host || new URL(target).origin, url: res.url || target };
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بمصدر عرب سيد");
  }

  function parseArchive(doc, baseUrl) {
    const items = [];
    const seen = new Set();
    const cards = doc.querySelectorAll("a.movie__block, .MovieBlock a, .box__xs__2 a.movie__block");

    cards.forEach((card) => {
      const href = (card.getAttribute("href") || "").trim();
      const imgEl = card.querySelector("img");
      const title = (
        card.getAttribute("title") ||
        card.querySelector(".movie__title, h2, h3")?.textContent ||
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
      const quality = card.querySelector(".quality, .qu")?.textContent?.replace(/\s+/g, " ").trim() || "";
      const genre = card.querySelector(".category, .cat")?.textContent?.replace(/\s+/g, " ").trim() || "عرب سيد";
      const isSeries = /مسلسل|حلقة|الموسم|رمضان/i.test(title) || href.includes("series");

      items.push({
        id: fullUrl,
        source: "arabseed",
        type: isSeries ? "series" : "movie",
        title,
        poster: poster ? resolveUrl(poster, baseUrl) : "",
        rating: "",
        quality,
        genre,
        url: fullUrl
      });
    });

    const hasNext = Boolean(doc.querySelector(".pagination a.next, .paginate a.next, a[href*='/page/']"));
    return { items, hasNext };
  }

  function decodeBase64Param(link) {
    try {
      const u = new URL(link);
      const idParam = u.searchParams.get("id");
      if (idParam) {
        return atob(idParam);
      }
    } catch (_) {
      // Ignore invalid base64
    }
    return link;
  }

  async function resolveStreamFromEmbed(embedUrl, baseUrl) {
    const decoded = decodeBase64Param(embedUrl);
    const targetUrl = resolveUrl(decoded, baseUrl);
    const { html, url: finalUrl } = await fetchHtml(targetUrl, `${baseUrl}/`);
    const streams = [];
    const seen = new Set();

    const matches = html.match(/https?:\/\/[^\s"'<>\\]+\.(?:m3u8|mp4)[^\s"'<>\\]*/gi) || [];
    for (const raw of matches) {
      const clean = raw.replace(/\\/g, "");
      if (seen.has(clean)) continue;
      seen.add(clean);
      let label = "مباشر";
      if (/1080/i.test(clean)) label = "1080p";
      else if (/720/i.test(clean)) label = "720p";
      else if (/480/i.test(clean)) label = "480p";
      else if (/360/i.test(clean)) label = "360p";
      else if (/master\.m3u8/i.test(clean)) label = "تلقائي (HLS)";
      streams.push({
        label,
        url: clean,
        referer: new URL(finalUrl).origin + "/"
      });
    }

    streams.sort((a, b) => (parseInt(b.label, 10) || 0) - (parseInt(a.label, 10) || 0));
    return streams;
  }

  async function extractServersFromDetailDoc(doc, baseUrl) {
    const serverNodes = Array.from(doc.querySelectorAll(".servers__list li[data-link]"));
    const servers = [];

    for (let i = 0; i < Math.min(serverNodes.length, 6); i++) {
      const li = serverNodes[i];
      const rawLink = (li.getAttribute("data-link") || "").trim();
      if (!rawLink) continue;
      const serverName = (li.getAttribute("data-server-name") || li.textContent || `سيرفر ${i + 1}`)
        .replace(/\s+/g, " ")
        .trim();
      const qu = (li.getAttribute("data-qu") || "").trim();
      const quLabel = qu ? `${qu}p` : "";

      try {
        const streams = await resolveStreamFromEmbed(rawLink, baseUrl);
        if (streams.length > 0) {
          servers.push({
            name: quLabel ? `${serverName} (${quLabel})` : serverName,
            quality: quLabel || streams.map((s) => s.label).join(" / "),
            streams
          });
        }
      } catch (_) {
        // Ignore broken server
      }
    }

    // Fallback iframe#video_frame if servers list failed
    if (servers.length === 0) {
      const iframeSrc = doc.querySelector("#video_frame")?.getAttribute("src") || "";
      if (iframeSrc) {
        try {
          const streams = await resolveStreamFromEmbed(iframeSrc, baseUrl);
          if (streams.length > 0) {
            servers.push({
              name: "سيرفر ماي سيد المباشر",
              quality: streams.map((s) => s.label).join(" / "),
              streams
            });
          }
        } catch (_) {
          // Ignore
        }
      }
    }

    return servers;
  }

  const arabseedProvider = {
    id: "arabseed",
    order: 3,
    name: "عرب سيد • ArabSeed",
    shortName: "عرب سيد • ArabSeed",
    status: "متصل • سريع",
    content: "أفلام، مسلسلات، رمضان، أنيميشن، مصارعة",
    speed: "عالية • بدون إعلانات",
    desc: "مصدر عرب سيد (MySeed) يضم جميع أقسام الأفلام والمسلسلات العربية والأجنبية ورمضان بدون إعلانات.",

    getSections() {
      return [
        { id: "recently", title: "مضاف حديثاً", path: "/recently/" },
        { id: "trend", title: "الأكثر مشاهدة (تريند)", path: "/trend/" },
        { id: "movies", title: "جميع الأفلام", path: "/movies/" },
        { id: "movies-netflix", title: "أفلام نتفليكس", path: "/category/netflix/netflix-movies/" },
        { id: "movies-foreign", title: "أفلام أجنبية", path: "/category/foreign-movies/" },
        { id: "movies-arabic", title: "أفلام عربية", path: "/category/arabic-movies/" },
        { id: "movies-asian", title: "أفلام آسيوية", path: "/category/asian-movies/" },
        { id: "movies-turkish", title: "أفلام تركية", path: "/category/turkish-movies/" },
        { id: "movies-indian", title: "أفلام هندية", path: "/category/indian-movies/" },
        { id: "movies-animation", title: "أفلام أنيميشن", path: "/category/animation-movies/" },
        { id: "movies-dubbed", title: "أفلام مدبلجة", path: "/category/dubbed-movies/" },
        { id: "movies-classic", title: "أفلام كلاسيكية", path: "/category/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%83%d9%84%d8%a7%d8%b3%d9%8a%d9%83%d9%8a%d9%87/" },
        { id: "series", title: "جميع المسلسلات", path: "/series/" },
        { id: "series-netflix", title: "مسلسلات نتفليكس", path: "/category/netflix/netflix-series/" },
        { id: "series-foreign", title: "مسلسلات أجنبية", path: "/category/foreign-series/" },
        { id: "series-arabic", title: "مسلسلات عربية", path: "/category/arabic-series/" },
        { id: "series-egyptian", title: "مسلسلات مصرية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d9%85%d8%b5%d8%b1%d9%8a%d9%87/" },
        { id: "series-turkish", title: "مسلسلات تركية", path: "/category/turkish-series/" },
        { id: "series-korean", title: "مسلسلات كورية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d9%83%d9%88%d8%b1%d9%8a%d9%87/" },
        { id: "series-indian", title: "مسلسلات هندية", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d9%87%d9%86%d8%af%d9%8a%d8%a9/" },
        { id: "series-cartoon", title: "مسلسلات كرتون", path: "/category/cartoon-series/" },
        { id: "series-dubbed", title: "مسلسلات مدبلجة", path: "/category/dubbed-series/" },
        { id: "ramadan", title: "مسلسلات رمضان", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b1%d9%85%d8%b6%d8%a7%d9%86/" },
        { id: "ramadan-2026", title: "رمضان 2026", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b1%d9%85%d8%b6%d8%a7%d9%86/ramadan-series-2026/" },
        { id: "ramadan-2025", title: "رمضان 2025", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b1%d9%85%d8%b6%d8%a7%d9%86/ramadan-series-2025/" },
        { id: "wwe", title: "مصارعة WWE", path: "/category/wwe-shows/" },
        { id: "tv-programs", title: "برامج تلفزيونية", path: "/category/%d8%a8%d8%b1%d8%a7%d9%85%d8%ac-%d8%aa%d9%84%d9%81%d8%b2%d9%8a%d9%88%d9%86%d9%8a%d8%a9/" },
        { id: "plays", title: "مسرحيات عربية", path: "/category/%d9%85%d8%b3%d8%b1%d8%ad%d9%8a%d8%a7%d8%aa-%d8%b9%d8%b1%d8%a8%d9%8a/" }
      ];
    },

    async getItems(section, page = 1) {
      let path = section?.path || "/movies/";
      if (page > 1) {
        const clean = path.replace(/\/+$/, "");
        path = `${clean}/page/${page}/`;
      }
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async search(query, page = 1) {
      const q = encodeURIComponent(String(query || "").trim());
      const path = page > 1 ? `/find/page/${page}/?word=${q}&type=` : `/find/?word=${q}&type=`;
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async getDetails(item) {
      const { html, baseUrl } = await fetchHtml(item.url);
      const doc = parseDoc(html);

      const title = (doc.querySelector("h1")?.textContent || item.title || "").replace(/\s+/g, " ").trim();
      const story = (
        doc.querySelector(".mobile__story")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        item.story ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim();

      const posterEl = doc.querySelector(".post__poster img, .poster img");
      const ogImg = doc.querySelector('meta[property="og:image"]')?.getAttribute("content");
      const poster = cleanPoster(posterEl?.getAttribute("data-src") || posterEl?.getAttribute("src") || ogImg) || item.poster || "";

      const episodes = [];
      const seenEps = new Set();
      doc.querySelectorAll(".episodes__list a").forEach((a) => {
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

      // If this page has multiple episodes AND no active watch servers or user picked a series card
      if (episodes.length > 1 && !item._isEpisode) {
        return {
          type: "series",
          title,
          poster,
          story,
          meta: item.genre || "عرب سيد",
          episodes
        };
      }

      const servers = await extractServersFromDetailDoc(doc, baseUrl);
      if (servers.length > 0) {
        return {
          type: "movie",
          title,
          poster,
          story,
          meta: item.genre || "عرب سيد",
          servers
        };
      }

      return {
        type: "series",
        title,
        poster,
        story,
        meta: item.genre || "عرب سيد",
        episodes
      };
    },

    async getEpisodeServers(episode) {
      const { html, baseUrl } = await fetchHtml(episode.url);
      const doc = parseDoc(html);
      return extractServersFromDetailDoc(doc, baseUrl);
    }
  };

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources[arabseedProvider.id] = arabseedProvider;
})();
