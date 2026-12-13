(function () {
  const HOSTS = [
    "https://tuktukcinema.com",
    "https://www.tuktukcinemas.com",
    "https://tuktukhd.com",
    "https://tuk.tuktukcinema.biz"
  ];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#18121e"/><circle cx="32" cy="32" r="18" fill="none" stroke="#c084fc" stroke-width="3.5"/><path d="M27 24v16l13-8-13-8z" fill="#c084fc"/></svg>`;

  const DEFAULT_SECTIONS = [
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

  const U = () => window.OEMixyUtils;
  let activeHost = HOSTS[0];

  function resolveUrl(href, baseUrl) {
    return U()?.absUrl ? U().absUrl(href, baseUrl || activeHost) : String(href || "");
  }

  function cleanPoster(src) {
    return U()?.cleanPoster ? U().cleanPoster(src) : String(src || "");
  }

  function parseDoc(html) {
    return U()?.parseHtml ? U().parseHtml(html) : new DOMParser().parseFromString(html || "", "text/html");
  }

  async function fetchTuk(urlOrPath, { customReferer = "", forceWebView = false, timeoutMs = 11000, headers = {} } = {}) {
    const http = window.OEMixyHttp;
    const isFull = /^https?:\/\//i.test(urlOrPath);
    const hostsToTry = isFull ? [null] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;

    for (const host of hostsToTry) {
      const target = isFull ? urlOrPath : resolveUrl(urlOrPath, host);
      const refOrigin = customReferer || (isFull ? new URL(target).origin + "/" : host + "/");
      try {
        const res = await http.request(target, {
          useWebView: forceWebView,
          timeoutMs: forceWebView ? 22000 : timeoutMs,
          returnCookies: true,
          headers: {
            Referer: refOrigin,
            "Accept-Language": "ar,en-US;q=0.9,en;q=0.8",
            ...headers
          }
        });
        const body = res?.body || "";
        const isCf = /cf-chl|just a moment|challenges\.cloudflare/i.test(body);
        if (res && res.ok && body && !isCf) {
          try { activeHost = host || new URL(res.url || target).origin; } catch (_) {}
          return {
            html: body,
            baseUrl: host || new URL(res.url || target).origin,
            url: res.url || target,
            userAgent: res.userAgent || "",
            cookies: res.cookies || ""
          };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 22000,
            returnCookies: true,
            headers: { Referer: refOrigin, ...headers }
          });
          if (wv && wv.ok && wv.body && !/just a moment|cf-chl/i.test(wv.body)) {
            try { activeHost = host || new URL(wv.url || target).origin; } catch (_) {}
            return {
              html: wv.body,
              baseUrl: host || new URL(wv.url || target).origin,
              url: wv.url || target,
              userAgent: wv.userAgent || "",
              cookies: wv.cookies || ""
            };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ TukTukCinema");
  }

  function parseArchive(doc, baseUrl) {
    const items = [];
    const seen = new Set();
    const cards = doc.querySelectorAll("div.Block--Item, li.Small--Box, .Small--Box, article.post, .GridItem");

    cards.forEach((card) => {
      const a = card.querySelector("a[href]") || (card.tagName === "A" ? card : null);
      if (!a) return;
      const href = (a.getAttribute("href") || "").trim();
      const imgEl = card.querySelector("img");
      const title = U().cleanText(
        card.querySelector(".title, h3, h2")?.textContent ||
        a.getAttribute("title") ||
        imgEl?.getAttribute("alt") ||
        ""
      );

      if (!href || !title) return;
      const fullUrl = resolveUrl(href, baseUrl);
      if (seen.has(fullUrl)) return;
      seen.add(fullUrl);

      const poster = cleanPoster(
        imgEl?.getAttribute("data-src") || imgEl?.getAttribute("data-lazy-src") || imgEl?.getAttribute("src")
      );
      const quality = U().cleanText(card.querySelector(".ribbon, .quality")?.textContent || "");
      const rating = (card.querySelector(".imdbRating")?.textContent || "").replace(/[^\d.]/g, "").trim();
      const isSeries = /مسلسل|حلقة|الموسم/i.test(title) || href.includes("/series");

      items.push({
        id: fullUrl,
        sourceId: "tuktukcinema",
        type: isSeries ? "series" : "movie",
        title,
        year: U().extractYear(title),
        poster: poster ? resolveUrl(poster, baseUrl) : "",
        rating,
        quality,
        url: fullUrl
      });
    });

    return items;
  }

  function extractMediaUrlsFromText(text, refererOrigin, serverLabel = "TukTuk Player") {
    const streams = [];
    const seen = new Set();
    const matches = String(text || "").match(/https?:\/\/[^\s"'<>\\]+\.(?:m3u8|mp4|txt)[^\s"'<>\\]*/gi) || [];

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
      const q = U().extractQuality(clean) || (clean.includes(".m3u8") ? "Auto HLS" : "HD");
      streams.push({
        server: serverLabel,
        url: clean,
        quality: q,
        headers: { Referer: refererOrigin }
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

    if (cleanLink.includes("#") || /api\/v1\/video/i.test(cleanLink)) {
      try {
        const u = new URL(cleanLink);
        const videoId = u.hash ? u.hash.slice(1).split("&")[0] : u.searchParams.get("id");
        if (videoId) {
          const apiRes = await window.OEMixyHttp.request(`${u.origin}/api/v1/video?id=${encodeURIComponent(videoId)}`, {
            timeoutMs: 7500,
            headers: {
              Referer: origin,
              Origin: u.origin,
              Accept: "application/json, text/plain, */*"
            }
          });
          if (apiRes?.ok && apiRes.body) {
            const m3u8 = await decryptSmartPlayerHex(apiRes.body, u.hostname, videoId);
            if (m3u8) {
              return [{
                server: displayName,
                url: m3u8,
                quality: qualityLabel || "HLS",
                headers: { Referer: origin }
              }];
            }
          }
        }
      } catch (_) {}
    }

    try {
      const resolved = await U().resolveEmbedUrl(cleanLink, origin, displayName, qualityLabel || "HD");
      if (resolved && resolved.length) return resolved;
      const res = await fetchTuk(cleanLink, { customReferer: origin, timeoutMs: 7500 });
      const combined = res.html + "\n" + U().unpackDeanEdwards(res.html);
      const streams = extractMediaUrlsFromText(combined, origin, displayName);
      if (streams.length) return streams;
    } catch (_) {}

    return [{
      server: displayName,
      url: cleanLink,
      quality: qualityLabel || "Embed",
      headers: { Referer: origin }
    }];
  }

  function extractEpisodesFromDoc(doc, baseUrl, fallbackPoster) {
    const episodes = [];
    const seen = new Set();
    doc.querySelectorAll(".allepcont a, .SeriesEpisodesGrid a.SeriesEpisodeCard").forEach((ep) => {
      const href = resolveUrl(ep.getAttribute("href"), baseUrl);
      if (!href || seen.has(href)) return;
      seen.add(href);
      const epTitle = U().cleanText(
        ep.querySelector(".ep-info h2, .SeriesEpisodeInfo h3")?.textContent ||
        ep.getAttribute("title") ||
        ""
      ) || `الحلقة ${episodes.length + 1}`;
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

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.tuktukcinema = {
    id: "tuktukcinema",
    name: "توك توك سينما • TukTukCinema",
    shortName: "توك توك سينما",
    hosts: HOSTS,
    logo: LOGO_SVG,

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      let path = section?.path || "/recent/";
      if (page > 1) {
        const clean = path.replace(/\/+$/, "");
        path = `${clean}/page/${page}/`;
      }
      const { html, baseUrl } = await fetchTuk(path);
      let items = parseArchive(parseDoc(html), baseUrl);
      if (!items.length && path !== "/") {
        const home = await fetchTuk("/");
        items = parseArchive(parseDoc(home.html), home.baseUrl);
      }
      return items;
    },

    async search(query, page = 1) {
      const q = encodeURIComponent(String(query || "").trim());
      if (!q) return [];
      const path = page > 1 ? `/?s=${q}&page=${page}` : `/?s=${q}`;
      const { html, baseUrl } = await fetchTuk(path);
      return parseArchive(parseDoc(html), baseUrl);
    },

    async getDetails(item) {
      const { html, baseUrl, url: finalUrl } = await fetchTuk(item.url);
      const doc = parseDoc(html);
      const title = U().cleanText(doc.querySelector("h1.post-title a, h1")?.textContent || item.title || "");
      const posterEl = doc.querySelector(".MainSingle .left .image img, .Poster img");
      const ogImg = doc.querySelector('meta[property="og:image"]')?.getAttribute("content");
      const poster = cleanPoster(posterEl?.getAttribute("data-src") || posterEl?.getAttribute("src") || ogImg) || item.poster || "";
      const story = U().cleanText(
        doc.querySelector(".story p, .story")?.textContent ||
        doc.querySelector('meta[property="og:description"]')?.getAttribute("content") ||
        item.story || ""
      );

      let episodes = extractEpisodesFromDoc(doc, baseUrl, poster);
      const seasonEls = Array.from(doc.querySelectorAll(".allseasonss .Block--Item a, .SeriesSeasons .Block--Item a"));
      if (episodes.length === 0 && seasonEls.length > 0) {
        const seasonDocs = await Promise.all(
          seasonEls.slice(0, 6).map(async (el) => {
            try {
              const sUrl = resolveUrl(el.getAttribute("href"), baseUrl);
              const sRes = await fetchTuk(sUrl, { customReferer: finalUrl || item.url });
              return extractEpisodesFromDoc(parseDoc(sRes.html), sRes.baseUrl, poster);
            } catch (_) {
              return [];
            }
          })
        );
        episodes = seasonDocs.flat();
      }

      const isSpecificEpisode = /الحلقة\s*\d+/i.test(title);
      return {
        ...item,
        type: episodes.length > 0 && !isSpecificEpisode ? "series" : "movie",
        title: title || item.title,
        poster,
        story,
        episodes: isSpecificEpisode ? [] : episodes
      };
    },

    async getStreams(item) {
      const { html, baseUrl, url: finalUrl } = await fetchTuk(item.url);
      const doc = parseDoc(html);
      const streams = [];
      const seen = new Set();

      const addUnique = (arr) => {
        for (const s of arr || []) {
          if (!s?.url || seen.has(s.url)) continue;
          seen.add(s.url);
          streams.push(s);
        }
      };

      const cryptAttr = doc.querySelector("iframe#main-video-frame")?.getAttribute("data-crypt") || "";
      if (cryptAttr) {
        try {
          const playerUrl = atob(cryptAttr.trim());
          const initRes = await window.OEMixyHttp.request(playerUrl, {
            timeoutMs: 9000,
            returnCookies: true,
            headers: { Referer: `${baseUrl}/` }
          });
          if (initRes?.ok && initRes.body) {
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

            const inertiaRes = await window.OEMixyHttp.request(playerUrl, {
              timeoutMs: 9000,
              headers: inertiaHeaders
            });
            let streamList = [];
            try {
              const json = JSON.parse(inertiaRes?.body || initRes.body);
              streamList = json?.props?.streams?.data || [];
            } catch (_) {
              const dataPage = parseDoc(initRes.body).querySelector("#app[data-page]")?.getAttribute("data-page");
              if (dataPage) {
                const json = JSON.parse(dataPage);
                streamList = json?.props?.streams?.data || [];
              }
            }

            if (streamList.length > 0) {
              const tasks = [];
              streamList.forEach((sItem) => {
                const qLabel = sItem.resolution || sItem.label || "HD";
                (sItem.mirrors || []).slice(0, 4).forEach((m) => {
                  if (!m?.link) return;
                  const name = m.symbol || m.driver || "TukTuk";
                  tasks.push(resolveMirrorLink(m.link, qLabel, name));
                });
              });
              const resolvedGroups = await Promise.all(tasks.slice(0, 8));
              resolvedGroups.forEach(addUnique);
            }

            if (!streams.length) {
              addUnique(extractMediaUrlsFromText(
                initRes.body + "\n" + U().unpackDeanEdwards(initRes.body),
                `${playerOrigin}/`,
                "TukTuk Player"
              ));
            }
          }
        } catch (_) {}
      }

      if (!streams.length) {
        const watchHref = doc.querySelector('a[href*="/watch/"]')?.getAttribute("href");
        if (watchHref) {
          try {
            const wRes = await fetchTuk(resolveUrl(watchHref, baseUrl), { customReferer: finalUrl || item.url });
            const wDoc = parseDoc(wRes.html);
            const mirrors = Array.from(wDoc.querySelectorAll("[data-watch], .watch--servers--list li[data-src], iframe[src]"))
              .map((el, i) => ({
                name: U().cleanText(el.textContent || `سيرفر ${i + 1}`) || `سيرفر ${i + 1}`,
                link: el.getAttribute("data-watch") || el.getAttribute("data-src") || el.getAttribute("src") || ""
              }))
              .filter((m) => m.link && /^https?:\/\//i.test(m.link))
              .slice(0, 6);
            const resolved = await Promise.all(mirrors.map((m) => resolveMirrorLink(m.link, "HD", m.name)));
            resolved.forEach(addUnique);
          } catch (_) {}
        }
      }

      doc.querySelectorAll('a[href*="download"], a[href*=".mp4"], a[href*=".mkv"]').forEach((dl, idx) => {
        const href = resolveUrl(dl.getAttribute("href"), baseUrl);
        if (href && !seen.has(href) && /\.(mp4|mkv|m3u8)(\?|$)/i.test(href)) {
          seen.add(href);
          streams.push({
            server: `تحميل مباشر ${idx + 1}`,
            url: href,
            quality: U().extractQuality(dl.textContent || href) || "HD",
            isDownload: true,
            headers: { Referer: finalUrl || item.url }
          });
        }
      });

      return streams;
    }
  };
})();
