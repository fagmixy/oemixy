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
      const quality = card.querySelector(".quality, .qu, .badge")?.textContent?.replace(/\s+/g, " ").trim() || "";
      const genre = card.querySelector(".category, .cat")?.textContent?.replace(/\s+/g, " ").trim() || "";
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

  function decodeEmbedLink(link) {
    try {
      const u = new URL(link);
      const idParam = u.searchParams.get("id");
      if (idParam) return atob(idParam);
      const lMatch = u.pathname.match(/\/l\/([A-Za-z0-9+/=_-]+)/);
      if (lMatch) {
        const b64 = lMatch[1].replace(/-/g, "+").replace(/_/g, "/");
        return atob(b64);
      }
    } catch (_) {}
    return link;
  }

  function unpackDeanEdwards(html) {
    const out = [];
    const regex = /eval\(function\(p,a,c,k,e,[dr]\)\{[\s\S]*?\}\('([\s\S]*?)',\s*(\d+),\s*(\d+),\s*'([\s\S]*?)'\.split\('\|'\)/g;
    let match;
    while ((match = regex.exec(html)) !== null) {
      try {
        let p = match[1];
        const a = parseInt(match[2], 10);
        let c = parseInt(match[3], 10);
        const k = match[4].split("|");
        const e = (num) => (num < a ? "" : e(Math.floor(num / a))) + ((num %= a) > 35 ? String.fromCharCode(num + 29) : num.toString(36));
        const dict = {};
        while (c--) {
          dict[e(c)] = k[c] || e(c);
        }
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
      else if (/360/i.test(clean)) label = "360p";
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

  async function resolveVidaraApi(targetUrl) {
    const u = new URL(targetUrl);
    const parts = u.pathname.split("/").filter(Boolean);
    const filecode = parts[parts.length - 1];
    if (!filecode) return [];
    const apiUrl = `${u.origin}/api/stream`;
    const res = await window.StreamixyHttp.post(
      apiUrl,
      {
        "Content-Type": "application/json",
        Referer: targetUrl,
        Origin: u.origin
      },
      JSON.stringify({ filecode, device: "android", codecs: [] })
    );
    if (!res.ok || !res.body) return [];
    const data = JSON.parse(res.body);
    const streamUrl = data?.streaming_url || data?.url || "";
    if (!streamUrl || !/^https?:\/\//i.test(streamUrl)) return [];
    return [
      {
        label: "تلقائي (HLS)",
        url: streamUrl,
        referer: `${u.origin}/`,
        userAgent: res.userAgent || ""
      }
    ];
  }

  async function resolveStreamFromEmbed(embedUrl, watchPageUrl) {
    const decoded = decodeEmbedLink(embedUrl);
    const watchOrigin = new URL(watchPageUrl).origin + "/";
    const targetUrl = resolveUrl(decoded, watchOrigin);

    // 1. Vidara / Vabiou JSON API
    if (/vidara\.|vabiou\./i.test(targetUrl)) {
      try {
        const apiStreams = await resolveVidaraApi(targetUrl);
        if (apiStreams.length > 0) return apiStreams;
      } catch (_) {}
    }

    // 2. Fetch embed HTML directly (and follow one iframe hop for /vids.php?t=...)
    let { html, url: finalUrl, userAgent } = await fetchHtml(targetUrl, watchPageUrl);
    const combinedText = html + "\n" + unpackDeanEdwards(html);
    let streams = extractMediaUrlsFromText(combinedText, new URL(finalUrl).origin + "/", userAgent);
    if (streams.length > 0) return streams;

    // 3. Follow nested iframe if present (e.g. /vids.php -> d.myseed.tv/player-gateway.php)
    const doc = parseDoc(html);
    const nestedSrc = doc.querySelector("iframe[src]")?.getAttribute("src") || "";
    if (nestedSrc) {
      const nestedUrl = resolveUrl(nestedSrc.replace(/&amp;/g, "&"), finalUrl);
      try {
        const nestedRes = await fetchHtml(nestedUrl, finalUrl, true);
        const nestedCombined = nestedRes.html + "\n" + unpackDeanEdwards(nestedRes.html);
        streams = extractMediaUrlsFromText(
          nestedCombined,
          new URL(nestedRes.url).origin + "/",
          nestedRes.userAgent
        );
        if (streams.length > 0) return streams;
      } catch (_) {}
    }

    // 4. Last fallback: load protected embed (e.g. Voe DDoS-Guard / Byse SPA) via WebView
    if (!targetUrl.includes("vids.php")) {
      try {
        const wvRes = await fetchHtml(targetUrl, watchPageUrl, true);
        const wvCombined = wvRes.html + "\n" + unpackDeanEdwards(wvRes.html);
        streams = extractMediaUrlsFromText(
          wvCombined,
          new URL(wvRes.url).origin + "/",
          wvRes.userAgent
        );
        if (streams.length > 0) return streams;
      } catch (_) {}
    }

    return [];
  }

  async function fetchQualityServerNodes(watchDoc, watchPageUrl, baseOrigin, postId, csrfToken, quality) {
    const existing = Array.from(watchDoc.querySelectorAll(`.servers__list li[data-qu="${quality}"]`));
    if (existing.length > 0 && existing.some((li) => li.getAttribute("data-link"))) {
      return existing.map((li, idx) => ({
        postId: li.getAttribute("data-post") || postId,
        serverIdx: li.getAttribute("data-server") ?? String(idx),
        quality: li.getAttribute("data-qu") || quality,
        serverName: (li.getAttribute("data-server-name") || li.textContent || `سيرفر ${idx + 1}`).replace(/\s+/g, " ").trim(),
        rawLink: (li.getAttribute("data-link") || "").trim()
      }));
    }

    if (!postId || !csrfToken) return [];
    try {
      const formBody = `post_id=${encodeURIComponent(postId)}&quality=${encodeURIComponent(quality)}&csrf_token=${encodeURIComponent(csrfToken)}`;
      const qRes = await window.StreamixyHttp.post(
        `${baseOrigin}/get__quality__servers/`,
        {
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
          "X-Requested-With": "XMLHttpRequest",
          Origin: baseOrigin,
          Referer: watchPageUrl
        },
        formBody
      );
      if (!qRes.ok || !qRes.body) return [];
      const parsed = JSON.parse(qRes.body);
      if (parsed?.type !== "success" || !parsed?.html) return [];
      const fragDoc = parseDoc(`<ul>${parsed.html}</ul>`);
      return Array.from(fragDoc.querySelectorAll("li[data-server]")).map((li, idx) => ({
        postId: li.getAttribute("data-post") || postId,
        serverIdx: li.getAttribute("data-server") ?? String(idx),
        quality: li.getAttribute("data-qu") || quality,
        serverName: (li.getAttribute("data-server-name") || li.textContent || `سيرفر ${idx + 1}`).replace(/\s+/g, " ").trim(),
        rawLink: (li.getAttribute("data-link") || "").trim()
      }));
    } catch (_) {
      return [];
    }
  }

  async function resolveAjaxServerLink(entry, baseOrigin, watchPageUrl, csrfToken) {
    if (entry.rawLink) return entry.rawLink;
    if (!entry.postId || !csrfToken) return "";
    try {
      const formBody = `post_id=${encodeURIComponent(entry.postId)}&quality=${encodeURIComponent(entry.quality)}&server=${encodeURIComponent(entry.serverIdx)}&csrf_token=${encodeURIComponent(csrfToken)}`;
      const sRes = await window.StreamixyHttp.post(
        `${baseOrigin}/get__watch__server/`,
        {
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
          "X-Requested-With": "XMLHttpRequest",
          Origin: baseOrigin,
          Referer: watchPageUrl
        },
        formBody
      );
      if (!sRes.ok || !sRes.body) return "";
      const parsed = JSON.parse(sRes.body);
      return parsed?.type === "success" && parsed?.server ? String(parsed.server).trim() : "";
    } catch (_) {
      return "";
    }
  }

  async function extractServersFromDetailDoc(doc, baseUrl, pageUrl) {
    let watchDoc = doc;
    let watchPageUrl = pageUrl;
    let watchHtml = "";

    let serverNodes = Array.from(watchDoc.querySelectorAll(".servers__list li[data-link], .servers__list li[data-server]"));

    // On m.myseed.tv, movie & episode detail pages link to /watch/ where .servers__list lives
    if (serverNodes.length === 0) {
      const watchAnchor = doc.querySelector('a.watch__btn[href], a[href*="/watch/"]');
      const watchHref = watchAnchor?.getAttribute("href")
        ? resolveUrl(watchAnchor.getAttribute("href"), baseUrl)
        : `${pageUrl.replace(/\/+$/, "")}/watch/`;
      if (watchHref) {
        const wRes = await fetchHtml(watchHref, pageUrl);
        watchHtml = wRes.html || "";
        watchDoc = parseDoc(watchHtml);
        watchPageUrl = wRes.url || watchHref;
        serverNodes = Array.from(watchDoc.querySelectorAll(".servers__list li[data-link], .servers__list li[data-server]"));
      }
    } else {
      watchHtml = watchDoc.documentElement?.innerHTML || "";
    }

    const watchOrigin = new URL(watchPageUrl).origin;
    const csrfToken =
      watchHtml.match(/csrf__token['"]\s*:\s*['"]([^'"]+)['"]/)?.[1] ||
      "";
    const postId =
      watchHtml.match(/psot_id['"]\s*:\s*['"](\d+)['"]/)?.[1] ||
      watchHtml.match(/post_id['"]\s*:\s*['"](\d+)['"]/)?.[1] ||
      serverNodes[0]?.getAttribute("data-post") ||
      "";

    // Discover available qualities from .qualities__list (1080, 720, 480)
    const discoveredQualities = Array.from(watchDoc.querySelectorAll(".qualities__list li[data-quality]"))
      .map((li) => (li.getAttribute("data-quality") || "").trim())
      .filter((q) => /^\d+$/.test(q));

    const qualityOrder = Array.from(
      new Set([...discoveredQualities, "1080", "720", "480"])
    ).sort((a, b) => parseInt(b, 10) - parseInt(a, 10));

    const servers = [];
    const seenStreamKeys = new Set();

    // Fetch quality lists (1080 -> 720 -> 480) and resolve top 4 reliable servers per quality
    for (const qu of qualityOrder) {
      if (discoveredQualities.length > 0 && !discoveredQualities.includes(qu)) continue;
      const entries = await fetchQualityServerNodes(watchDoc, watchPageUrl, watchOrigin, postId, csrfToken, qu);
      if (!entries.length) continue;

      const candidateEntries = entries.slice(0, 4);
      const resolvedBatch = await Promise.all(
        candidateEntries.map(async (entry) => {
          try {
            const rawLink = await resolveAjaxServerLink(entry, watchOrigin, watchPageUrl, csrfToken);
            if (!rawLink) return null;
            const streams = await resolveStreamFromEmbed(rawLink, watchPageUrl);
            if (!streams.length) return null;
            return { entry, streams };
          } catch (_) {
            return null;
          }
        })
      );

      for (const item of resolvedBatch) {
        if (!item) continue;
        const { entry, streams } = item;
        const key = `${qu}:${streams[0].url}`;
        if (seenStreamKeys.has(key)) continue;
        seenStreamKeys.add(key);
        const quLabel = `${qu}p`;
        servers.push({
          name: `${entry.serverName} (${quLabel})`,
          quality: quLabel,
          streams
        });
      }
    }

    // Fallback: direct DOM server nodes if quality loop produced nothing
    if (servers.length === 0 && serverNodes.length > 0) {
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
          const streams = await resolveStreamFromEmbed(rawLink, watchPageUrl);
          if (streams.length > 0) {
            servers.push({
              name: quLabel ? `${serverName} (${quLabel})` : serverName,
              quality: quLabel || streams.map((s) => s.label).slice(0, 3).join(" / "),
              streams
            });
          }
        } catch (_) {}
      }
    }

    // Last fallback iframe#video_frame if servers list produced nothing
    if (servers.length === 0) {
      const iframeSrc = watchDoc.querySelector("#video_frame")?.getAttribute("src") || "";
      if (iframeSrc) {
        try {
          const streams = await resolveStreamFromEmbed(iframeSrc, watchPageUrl);
          if (streams.length > 0) {
            servers.push({
              name: "سيرفر ماي سيد المباشر",
              quality: streams.map((s) => s.label).slice(0, 3).join(" / "),
              streams
            });
          }
        } catch (_) {}
      }
    }

    return servers;
  }

  function extractFullMetaLines(doc, item) {
    const metaLines = [];
    const seen = new Set();

    doc.querySelectorAll(".info__area__ul > li").forEach((li) => {
      const label = (li.querySelector(".title__kit")?.textContent || "").replace(/\s+/g, " ").trim();
      const directVal = (li.querySelector(".as-info-value")?.textContent || "").replace(/\s+/g, " ").trim();
      const listVals = Array.from(li.querySelectorAll(".tags__list li a"))
        .map((a) => (a.textContent || "").replace(/\s+/g, " ").trim())
        .filter(Boolean)
        .join(" • ");
      const val = directVal || listVals;
      if (label && val) {
        const line = `${label.replace(/:$/, "").trim()} : ${val}`;
        if (!seen.has(line)) {
          seen.add(line);
          metaLines.push(line);
        }
      }
    });

    const ratingText = (
      doc.querySelector(".rating__box .num, .rating__box span")?.textContent ||
      item?.rating ||
      ""
    )
      .replace(/\s+/g, " ")
      .trim();
    if (ratingText && !metaLines.some((l) => l.includes("التقييم"))) {
      metaLines.unshift(`التقييم : ★ ${ratingText}`);
    }

    // Extract director / actors from JSON-LD if available
    try {
      const ldNodes = doc.querySelectorAll('script[type="application/ld+json"]');
      for (const node of ldNodes) {
        const parsed = JSON.parse(node.textContent || "{}");
        const graph = Array.isArray(parsed["@graph"]) ? parsed["@graph"] : [parsed];
        for (const obj of graph) {
          if (Array.isArray(obj.director) && obj.director.length) {
            const dirs = obj.director.map((d) => d?.name).filter(Boolean).join("، ");
            if (dirs && !metaLines.some((l) => l.includes("المخرج"))) {
              metaLines.push(`المخرج : ${dirs}`);
            }
          }
          if (Array.isArray(obj.actor) && obj.actor.length) {
            const cast = obj.actor.slice(0, 6).map((a) => a?.name).filter(Boolean).join("، ");
            if (cast && !metaLines.some((l) => l.includes("بطولة"))) {
              metaLines.push(`بطولة : ${cast}`);
            }
          }
        }
      }
    } catch (_) {}

    return metaLines;
  }

  function extractStory(doc, item) {
    const candidates = [
      doc.querySelector(".post__story p")?.textContent,
      doc.querySelector(".post__story")?.textContent,
      doc.querySelector(".mobile__story")?.textContent,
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

  const arabseedProvider = {
    id: "arabseed",
    order: 3,
    name: "عرب سيد • ArabSeed",
    shortName: "عرب سيد",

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
        { id: "ramadan-2024", title: "رمضان 2024", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b1%d9%85%d8%b6%d8%a7%d9%86/ramadan-series-2024/" },
        { id: "ramadan-2023", title: "رمضان 2023", path: "/category/%d9%85%d8%b3%d9%84%d8%b3%d9%84%d8%a7%d8%aa-%d8%b1%d9%85%d8%b6%d8%a7%d9%86/ramadan-series-2023/" },
        { id: "wwe", title: "مصارعة WWE", path: "/category/wwe-shows/" },
        { id: "tv-programs", title: "برامج تلفزيونية", path: "/category/%d8%a8%d8%b1%d8%a7%d9%85%d8%ac-%d8%aa%d9%84%d9%81%d8%b2%d9%8a%d9%88%d9%86%d9%8a%d8%a9/" },
        { id: "plays", title: "مسرحيات عربية", path: "/category/%d9%85%d8%b3%d8%b1%d8%ad%d9%8a%d8%a7%d8%aa-%d8%b9%d8%b1%d8%a8%d9%8a/" },
        { id: "songs", title: "أغاني عربية", path: "/category/arabic-songs/" }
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
      const { html, baseUrl, url: finalUrl } = await fetchHtml(item.url);
      const doc = parseDoc(html);

      const title = (doc.querySelector("h1.post__name, h1")?.textContent || item.title || "").replace(/\s+/g, " ").trim();
      const story = extractStory(doc, item);

      const posterEl = doc.querySelector(".post__poster img, .poster img");
      const ogImg = doc.querySelector('meta[property="og:image"]')?.getAttribute("content");
      const poster = cleanPoster(posterEl?.getAttribute("data-src") || posterEl?.getAttribute("src") || ogImg) || item.poster || "";
      const metaLines = extractFullMetaLines(doc, item);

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

      const isSpecificEpisode =
        Boolean(item._isEpisode) ||
        /الحلقة\s*\d+/i.test(title) ||
        /-eps\d+/i.test(finalUrl);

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
      if (servers.length > 0 || episodes.length === 0) {
        return {
          type: "movie",
          title,
          poster,
          story,
          metaLines,
          meta: metaLines.join(" • "),
          servers
        };
      }

      return {
        type: "series",
        title,
        poster,
        story,
        metaLines,
        meta: metaLines.join(" • "),
        episodes
      };
    },

    async getEpisodeServers(episode) {
      const { html, baseUrl, url: finalUrl } = await fetchHtml(episode.url);
      const doc = parseDoc(html);
      return extractServersFromDetailDoc(doc, baseUrl, finalUrl || episode.url);
    },

    __test: {
      parseArchive,
      decodeEmbedLink,
      unpackDeanEdwards,
      extractMediaUrlsFromText,
      extractFullMetaLines,
      extractStory
    }
  };

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources[arabseedProvider.id] = arabseedProvider;
})();
