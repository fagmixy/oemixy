// app/src/main/assets/sources/tuktukcinema.js — Streamixy Source for TukTukCinema (Ad-Free)
(function () {
  const HOSTS = [
    "https://www.tuktukcinemas.com",
    "https://tuktukhd.com"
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
          userAgent: res.userAgent || "",
          cookies: res.cookies || ""
        };
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بمصدر توك توك سينما");
  }

  function parseArchive(doc, baseUrl) {
    const items = [];
    const seen = new Set();
    const cards = doc.querySelectorAll("div.Block--Item, li.Small--Box, .Small--Box");

    cards.forEach((card) => {
      const a = card.querySelector("a[href]");
      if (!a) return;
      const href = (a.getAttribute("href") || "").trim();
      const imgEl = card.querySelector("img");
      const title = (
        card.querySelector(".title, h3, h2")?.textContent ||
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
      const quality = (card.querySelector(".ribbon, .quality")?.textContent || "").replace(/\s+/g, " ").trim();
      const rating = (card.querySelector(".imdbRating")?.textContent || "").replace(/[^\d.]/g, "").trim();
      const genres = Array.from(card.querySelectorAll("ul.Genres li"))
        .map((li) => (li.textContent || "").replace(/\s+/g, " ").trim())
        .filter(Boolean);

      const isSeries = /مسلسل|حلقة|الموسم/i.test(title) || href.includes("/series");

      items.push({
        id: fullUrl,
        source: "tuktukcinema",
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
      doc.querySelector(".pagination a.next, a.next.page-numbers, .paginate a.next") || items.length >= 16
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
    const matches = text.match(/https?:\/\/[^\s"'<>\\]+\.(?:m3u8|mp4|txt)[^\s"'<>\\]*/gi) || [];

    for (const raw of matches) {
      const clean = raw.replace(/\\u002F/g, "/").replace(/\\/g, "");
      if (
        seen.has(clean) ||
        clean.includes(".mp4.jpg") ||
        clean.includes("/trailer") ||
        clean.includes("googleads") ||
        (clean.includes(".txt") && !clean.includes("/hls"))
      ) {
        continue;
      }
      seen.add(clean);
      let label = clean.includes(".m3u8") || clean.includes("master") ? "تلقائي (HLS)" : "MP4 مباشر";
      if (/1080/i.test(clean)) label = "1080p";
      else if (/720/i.test(clean)) label = "720p";
      else if (/480/i.test(clean)) label = "480p";
      else if (/master\.(?:m3u8|txt)/i.test(clean)) label = "تلقائي (Master HLS)";

      streams.push({
        label,
        url: clean,
        referer: refererOrigin,
        userAgent: userAgent || ""
      });
    }
    return streams;
  }

  async function decryptSmartPlayerHex(hexStr, domain, videoId) {
    if (typeof crypto === "undefined" || !crypto.subtle) return null;
    try {
      const cleanHex = hexStr.trim().replace(/"/g, "");
      const evenHex = cleanHex.length % 2 !== 0 ? cleanHex.slice(0, -1) : cleanHex;
      const bytes = new Uint8Array(evenHex.length / 2);
      for (let i = 0; i < evenHex.length; i += 2) {
        bytes[i / 2] = parseInt(evenHex.slice(i, i + 2), 16);
      }

      const keyBytes = new TextEncoder().encode("kiemtienmua911ca");
      const key = await crypto.subtle.importKey("raw", keyBytes, { name: "AES-CBC" }, false, ["decrypt"]);

      const dOpts = new Set([48, 323]);
      if (domain) {
        dOpts.add(domain.length * (domain.length + 2));
        const parts = domain.split(".");
        if (parts.length >= 2) {
          const shortD = `${parts[parts.length - 2]}.${parts[parts.length - 1]}`;
          dOpts.add(shortD.length * (shortD.length + 2));
        }
      }
      const wOpts = new Set([0, 105, 141, 189, 63]);
      if (videoId) wOpts.add(3 * videoId.charCodeAt(0));

      for (const d of dOpts) {
        for (const w of wOpts) {
          let ivStr = "";
          for (let i = 1; i <= 9; i++) ivStr += String.fromCharCode(i + d);
          [d, 111, w, 128, 132, 97, 95].forEach((c) => {
            ivStr += String.fromCharCode(c);
          });
          const ivBytes = new TextEncoder().encode(ivStr).slice(0, 16);
          if (ivBytes.length < 16) continue;
          try {
            const dec = await crypto.subtle.decrypt({ name: "AES-CBC", iv: ivBytes }, key, bytes);
            const text = new TextDecoder().decode(dec).trim();
            if (text.startsWith("{")) {
              const obj = JSON.parse(text);
              if (obj?.source) {
                return obj.source.includes("://") && !obj.source.startsWith("http")
                  ? "https" + obj.source.slice(obj.source.indexOf("://"))
                  : obj.source;
              }
            }
          } catch (_) {}
        }
      }
    } catch (_) {}
    return null;
  }

  async function resolveMirrorLink(link, qualityLabel, displayName) {
    const cleanLink = link.startsWith("//") ? "https:" + link : link;
    const origin = new URL(cleanLink).origin + "/";

    // 1. SmartPlayer / rpmshare
    if (cleanLink.includes("#") || /api\/v1\/video/i.test(cleanLink)) {
      try {
        const u = new URL(cleanLink);
        const videoId = u.hash ? u.hash.slice(1).split("&")[0] : u.searchParams.get("id");
        if (videoId) {
          const apiRes = await window.StreamixyHttp.get(`${u.origin}/api/v1/video?id=${encodeURIComponent(videoId)}`, {
            Referer: origin,
            Origin: u.origin,
            Accept: "application/json, text/plain, */*"
          });
          if (apiRes.ok && apiRes.body) {
            const m3u8 = await decryptSmartPlayerHex(apiRes.body, u.hostname, videoId);
            if (m3u8) {
              return {
                name: qualityLabel ? `${displayName} (${qualityLabel})` : displayName,
                quality: qualityLabel || "تلقائي (HLS)",
                streams: [{ label: qualityLabel || "تلقائي (HLS)", url: m3u8, referer: origin, userAgent: apiRes.userAgent || "" }]
              };
            }
          }
        }
      } catch (_) {}
    }

    // 2. TukTukVIP / Videoland / packed HLS embeds
    try {
      const res = await fetchHtml(cleanLink, origin, false);
      const combined = res.html + "\n" + unpackDeanEdwards(res.html);
      const streams = extractMediaUrlsFromText(combined, origin, res.userAgent);
      if (streams.length > 0) {
        return {
          name: qualityLabel ? `${displayName} (${qualityLabel})` : displayName,
          quality: qualityLabel || streams[0].label,
          streams
        };
      }
    } catch (_) {}

    return null;
  }

  async function extractServersFromDetailDoc(doc, baseUrl, pageUrl) {
    // 1. Primary TukTukCinema player: iframe#main-video-frame[data-crypt]
    const cryptAttr = doc.querySelector("iframe#main-video-frame")?.getAttribute("data-crypt") || "";
    if (cryptAttr) {
      try {
        const playerUrl = atob(cryptAttr.trim());
        const initRes = await window.StreamixyHttp.get(playerUrl, {
          Referer: baseUrl + "/"
        });
        if (initRes.ok && initRes.body) {
          const version = initRes.body.match(/"version":"([^"]+)"/)?.[1];
          const xsrfRaw = (initRes.cookies || "").match(/XSRF-TOKEN=([^;]+)/i)?.[1];
          const xsrfToken = xsrfRaw ? decodeURIComponent(xsrfRaw) : "";
          const playerOrigin = new URL(playerUrl).origin;

          const inertiaHeaders = {
            "X-Inertia": "true",
            "X-Inertia-Partial-Component": "files/mirror/video",
            "X-Inertia-Partial-Data": "streams",
            "X-Requested-With": "XMLHttpRequest",
            Referer: playerUrl,
            "Content-Type": "application/json"
          };
          if (version) inertiaHeaders["X-Inertia-Version"] = version;
          if (xsrfToken) inertiaHeaders["X-XSRF-TOKEN"] = xsrfToken;

          const inertiaRes = await window.StreamixyHttp.get(playerUrl, inertiaHeaders);
          let streamList = [];
          try {
            const json = JSON.parse(inertiaRes.body || initRes.body);
            streamList = json?.props?.streams?.data || [];
          } catch (_) {
            // Fallback parse embedded data-page JSON from initial HTML
            const dataPage = parseDoc(initRes.body).querySelector("#app[data-page]")?.getAttribute("data-page");
            if (dataPage) {
              const json = JSON.parse(dataPage);
              streamList = json?.props?.streams?.data || [];
            }
          }

          if (streamList.length > 0) {
            const tasks = [];
            streamList.forEach((sItem) => {
              const qLabel = sItem.resolution || sItem.label || "";
              (sItem.mirrors || []).slice(0, 4).forEach((m) => {
                if (!m?.link) return;
                const name = m.symbol || m.driver || "TukTuk";
                tasks.push(resolveMirrorLink(m.link, qLabel, name));
              });
            });
            const resolved = (await Promise.all(tasks.slice(0, 8))).filter(Boolean);
            if (resolved.length > 0) return resolved;
          }

          // Direct check on playerUrl HTML itself
          const fallbackStreams = extractMediaUrlsFromText(
            initRes.body + "\n" + unpackDeanEdwards(initRes.body),
            playerOrigin + "/",
            initRes.userAgent
          );
          if (fallbackStreams.length > 0) {
            return [{ name: "TukTuk Player", quality: fallbackStreams[0].label, streams: fallbackStreams }];
          }
        }
      } catch (_) {}
    }

    // 2. Fallback: WP watch page / servers list
    const watchHref = doc.querySelector('a[href*="/watch/"]')?.getAttribute("href");
    if (watchHref) {
      try {
        const wRes = await fetchHtml(resolveUrl(watchHref, baseUrl), pageUrl);
        const wDoc = parseDoc(wRes.html);
        const mirrors = Array.from(wDoc.querySelectorAll("[data-watch], .watch--servers--list li[data-src], iframe[src]"))
          .map((el, i) => ({
            name: (el.textContent || `سيرفر ${i + 1}`).replace(/\s+/g, " ").trim(),
            link: el.getAttribute("data-watch") || el.getAttribute("data-src") || el.getAttribute("src") || ""
          }))
          .filter((m) => m.link && /^https?:\/\//i.test(m.link))
          .slice(0, 6);
        const resolved = (await Promise.all(mirrors.map((m) => resolveMirrorLink(m.link, "", m.name)))).filter(Boolean);
        if (resolved.length > 0) return resolved;
      } catch (_) {}
    }

    return [];
  }

  function extractFullMetaLines(doc, item) {
    const metaLines = [];
    const seen = new Set();

    const ratingVal = (doc.querySelector(".imdbS strong, .imdbRating")?.textContent || item?.rating || "")
      .replace(/[^\d.]/g, "")
      .trim();
    if (ratingVal) metaLines.push(`التقييم : ★ ${ratingVal}`);

    doc.querySelectorAll(".RightTaxContent li, .SingleInfo li").forEach((li) => {
      const label = (li.querySelector("span, strong")?.textContent || "").replace(/[:：]/g, "").replace(/\s+/g, " ").trim();
      const vals = Array.from(li.querySelectorAll("a"))
        .map((a) => (a.textContent || "").replace(/\s+/g, " ").trim())
        .filter(Boolean)
        .join(" • ");
      if (label && vals) {
        const line = `${label} : ${vals}`;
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

  function extractEpisodesFromDoc(doc, baseUrl, fallbackPoster) {
    const episodes = [];
    const seen = new Set();
    doc.querySelectorAll(".allepcont a, .SeriesEpisodesGrid a.SeriesEpisodeCard").forEach((ep) => {
      const href = resolveUrl(ep.getAttribute("href"), baseUrl);
      if (!href || seen.has(href)) return;
      seen.add(href);
      const epTitle = (
        ep.querySelector(".ep-info h2, .SeriesEpisodeInfo h3")?.textContent ||
        ep.getAttribute("title") ||
        ""
      )
        .replace(/\s+/g, " ")
        .trim() || `الحلقة ${episodes.length + 1}`;
      const epNum = (ep.querySelector(".epnum, .SeriesEpisodeNumber strong")?.textContent || "").replace(/[^\d]/g, "");
      const img = ep.querySelector("img");
      const thumb = cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src")) || fallbackPoster || "";
      episodes.push({
        number: parseInt(epNum, 10) || episodes.length + 1,
        title: epTitle,
        url: href,
        poster: thumb ? resolveUrl(thumb, baseUrl) : fallbackPoster
      });
    });
    return episodes;
  }

  const tuktukProvider = {
    id: "tuktukcinema",
    order: 6,
    name: "توك توك سينما • TukTukCinema",
    shortName: "توك توك سينما",

    getSections() {
      return [
        { id: "recent", title: "المضاف حديثاً", path: "/recent/" },
        { id: "movies", title: "جميع الأفلام", path: "/category/movies-2/" },
        { id: "movies-foreign", title: "أفلام أجنبية", path: "/category/movies-2/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
        { id: "movies-asian", title: "أفلام آسيوية", path: "/category/movies-2/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a/" },
        { id: "movies-indian", title: "أفلام هندية", path: "/category/movies-2/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%87%d9%86%d8%af%d9%8a/" },
        { id: "movies-turkish", title: "أفلام تركية", path: "/category/movies-2/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%aa%d8%b1%d9%83%d9%8a/" },
        { id: "movies-anime", title: "أفلام أنمي", path: "/category/movies-2/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d8%a7%d9%86%d9%85%d9%8a/" },
        { id: "movies-dubbed", title: "أفلام مدبلجة", path: "/category/movies-2/%d8%a7%d9%81%d9%84%d8%a7%d9%85-%d9%85%d8%af%d8%a8%d9%84%d8%ac%d8%a9/" },
        { id: "series", title: "جميع المسلسلات", path: "/category/series-1/" },
        { id: "series-foreign", title: "مسلسلات أجنبية", path: "/category/series-1/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%ac%d9%86%d8%a8%d9%8a/" },
        { id: "series-turkish", title: "مسلسلات تركية", path: "/category/series-1/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%aa%d8%b1%d9%83%d9%8a%d8%a9/" },
        { id: "series-asian", title: "مسلسلات آسيوية", path: "/category/series-1/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%a7%d8%b3%d9%8a%d9%88%d9%8a%d8%a9/" },
        { id: "series-indian", title: "مسلسلات هندية", path: "/category/series-1/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d9%87%d9%86%d8%af%d9%8a%d8%a9/" },
        { id: "series-dubbed", title: "مسلسلات مدبلجة", path: "/category/series-1/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d9%85%d8%af%d8%a8%d9%84%d8%ac%d8%a9/" },
        { id: "anime", title: "مسلسلات الأنمي", path: "/category/anime-series-1/" }
      ];
    },

    async getItems(section, page = 1) {
      let path = section?.path || "/recent/";
      if (page > 1) {
        const clean = path.replace(/\/+$/, "");
        path = `${clean}/page/${page}/`;
      }
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async search(query, page = 1) {
      const q = encodeURIComponent(String(query || "").trim());
      const path = page > 1 ? `/?s=${q}&page=${page}` : `/?s=${q}`;
      const { html, baseUrl } = await fetchHtml(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async getDetails(item) {
      const { html, baseUrl, url: finalUrl } = await fetchHtml(item.url);
      const doc = parseDoc(html);

      const title = (doc.querySelector("h1.post-title a, h1")?.textContent || item.title || "").replace(/\s+/g, " ").trim();
      const posterEl = doc.querySelector(".MainSingle .left .image img, .Poster img");
      const ogImg = doc.querySelector('meta[property="og:image"]')?.getAttribute("content");
      const poster = cleanPoster(posterEl?.getAttribute("data-src") || posterEl?.getAttribute("src") || ogImg) || item.poster || "";

      const story = extractStory(doc, item);
      const metaLines = extractFullMetaLines(doc, item);

      let episodes = extractEpisodesFromDoc(doc, baseUrl, poster);
      const seasonEls = Array.from(doc.querySelectorAll(".allseasonss .Block--Item a, .SeriesSeasons .Block--Item a"));
      if (episodes.length === 0 && seasonEls.length > 0) {
        const seasonDocs = await Promise.all(
          seasonEls.slice(0, 6).map(async (el) => {
            try {
              const sUrl = resolveUrl(el.getAttribute("href"), baseUrl);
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
  window.StreamixySources[tuktukProvider.id] = tuktukProvider;
})();
