(function () {
  const HOSTS = [
    "https://old.akwam.ss",
    "https://akwam.ss"
  ];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#18120c" stroke="#d9822b" stroke-width="2"/><path d="M18 46L30 16h5l11 30h-6l-2.5-7H26.5L24 46h-6zm10-12h8l-4-11.5L28 34z" fill="#f5b942"/><circle cx="50" cy="14" r="5" fill="#e67e22"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/" },
    { id: "movies", title: "الأفلام", path: "/movies" },
    { id: "movies-ar", title: "أفلام عربية", path: "/movies?section=29" },
    { id: "movies-en", title: "أفلام أجنبية", path: "/movies?section=30" },
    { id: "movies-in", title: "أفلام هندية", path: "/movies?section=31" },
    { id: "movies-as", title: "أفلام آسيوية", path: "/movies?section=33" },
    { id: "series", title: "المسلسلات", path: "/series" },
    { id: "series-ar", title: "مسلسلات عربية", path: "/series?section=29" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/series?section=30" },
    { id: "series-tr", title: "مسلسلات تركية", path: "/series?section=32" },
    { id: "shows", title: "التلفزيون والبرامج", path: "/shows" },
    { id: "recent", title: "أضيف حديثاً", path: "/recent" },
    { id: "one", title: "الواجهة الكلاسيكية", path: "/one" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = HOSTS[0];
  let cachedSections = null;

  async function fetchOldAkwam(pathOrUrl, { forceWebView = false, timeoutMs = 10000 } = {}) {
    const http = window.OEMixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];

    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, {
          useWebView: forceWebView,
          timeoutMs,
          headers: { Referer: `${host}/` }
        });
        const body = res?.body || "";
        const isCf = /cf-chl|just a moment|challenges\.cloudflare|attention required/i.test(body);
        if (res && res.ok && !isCf && body.length > 500) {
          try {
            activeHost = new URL(res.url || target).origin;
          } catch (_) {
            activeHost = host;
          }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf || body.length < 400)) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 22000,
            headers: { Referer: `${host}/` }
          });
          if (wv && wv.ok && wv.body && wv.body.length > 500 && !/just a moment|cf-chl/i.test(wv.body)) {
            try {
              activeHost = new URL(wv.url || host).origin;
            } catch (_) {
              activeHost = host;
            }
            return { html: wv.body, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بموقع أكوام القديم");
  }

  function parseItemsFromDoc(doc, baseUrl) {
    const boxes = doc.querySelectorAll(
      ".subject_box, .box_item, .widget-body .entry-box.entry-box-1, .entry-box.entry-box-1, .entry-box, .tags_box a, .search_results .row > div"
    );
    const items = [];
    const seen = new Set();

    for (const box of boxes) {
      const linkEl = box.tagName === "A"
        ? box
        : (box.querySelector(".entry-title a, h3 a, h2 a, .subject_title a, a.box, a[href]"));
      const href = U().absUrl(linkEl?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /login|register|contactus|dmca|ad-policy|\/section\/?#$/i.test(href)) continue;
      if (/^https?:\/\/[^/]+\/?$/.test(href)) continue;
      seen.add(href);

      const imgEl = box.querySelector(".entry-image img, .subject_img img, img");
      const title = U().cleanText(
        box.querySelector(".entry-title a, .subject_title, h3, h2")?.textContent ||
        linkEl?.getAttribute("title") ||
        linkEl?.textContent ||
        imgEl?.getAttribute("alt") ||
        ""
      );
      if (!title || title.length < 2) continue;

      const poster = U().cleanPoster(
        imgEl?.getAttribute("data-src") || imgEl?.getAttribute("data-original") || imgEl?.getAttribute("src"),
        baseUrl
      );
      const rating = U().cleanText(box.querySelector(".labels .label.rating, .rate")?.textContent || "");
      const quality = U().extractQuality(
        box.querySelector(".labels .label.quality, .quality")?.textContent || title
      ) || U().cleanText(box.querySelector(".labels .label.quality")?.textContent || "");
      const epHint = U().cleanText(box.querySelector(".labels .label.series")?.textContent || "");
      const tags = Array.from(box.querySelectorAll(".entry-body .badge, .subject_tags span"))
        .map((b) => U().cleanText(b.textContent))
        .filter(Boolean);
      const year = U().extractYear(tags.join(" "), title);
      const isSeries = /\/(series|shows|episodes?|season)\//i.test(href) || Boolean(epHint) || /مسلسل|موسم|حلقة/.test(title);

      items.push({
        id: href,
        sourceId: "oldakwam",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: rating ? `${rating} ★` : "",
        quality: quality || "HD",
        genre: tags.join(" • "),
        story: ""
      });
    }
    return items;
  }

  function mergeLiveSections(doc) {
    const out = [];
    const seen = new Set();
    const pushSec = (title, path) => {
      const cleanTitle = U().cleanText(title);
      if (!cleanTitle || cleanTitle.length > 42 || !path || path.startsWith("#") || path.startsWith("javascript")) return;
      if (/login|register|contactus|dmca|ad-policy|favorite|notifications/i.test(path)) return;
      let rel = path;
      try {
        const u = new URL(path, activeHost);
        rel = u.pathname + u.search;
      } catch (_) {}
      const key = rel.toLowerCase();
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: cleanTitle, path: rel });
    };

    const anchors = doc.querySelectorAll("nav a[href], .menu-header a[href], .main-categories-list a[href], .dropdown-menu a[href], .sections_menu a[href], header a[href]");
    for (const a of anchors) {
      const href = a.getAttribute("href") || "";
      if (/\/(movies|series|shows|recent|section|category|cat)\b/i.test(href)) {
        pushSec(a.textContent, href);
      }
    }
    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);
    return out;
  }

  async function resolveWatchLink(watchPageUrl, qualityLabel) {
    try {
      const page1 = await fetchOldAkwam(watchPageUrl, { timeoutMs: 8500 });
      const doc1 = U().parseHtml(page1.html);
      const found = [];
      const seen = new Set();

      const pushMedia = (mediaUrl, label, isDl = false) => {
        const abs = U().absUrl(mediaUrl, page1.baseUrl);
        if (!abs || seen.has(abs)) return;
        seen.add(abs);
        found.push({
          server: label,
          url: abs,
          quality: qualityLabel || U().extractQuality(abs) || "HD",
          isDownload: isDl,
          headers: { Referer: page1.url || watchPageUrl }
        });
      };

      for (const el of doc1.querySelectorAll("video source[src], video[src], a[href*='.mp4'], a[href*='.mkv'], a[href*='.m3u8']")) {
        const u = el.getAttribute("src") || el.getAttribute("href") || "";
        if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(u)) {
          const sAttr = el.getAttribute("size");
          pushMedia(u, `أكوام القديم • ${sAttr ? `${sAttr}p` : (qualityLabel || "HD")}`);
        }
      }
      if (found.length) return found;

      // Old Akwam /link/ -> /watch/ or /download/ chain
      const stepLinks = [];
      for (const el of doc1.querySelectorAll("a[href*='/link/'], a.download-link[href], a[href*='/watch/']")) {
        const u = U().absUrl(el.getAttribute("href") || "", page1.baseUrl);
        if (u && u !== watchPageUrl && !stepLinks.includes(u)) stepLinks.push(u);
      }
      const m = page1.html.match(/https?:\/\/[^"'<>]+\/link\/[^"'<>]+/i);
      if (m && !stepLinks.includes(m[0])) stepLinks.push(m[0]);

      for (const stepUrl of stepLinks.slice(0, 3)) {
        const page2 = await fetchOldAkwam(stepUrl, { timeoutMs: 8000 });
        const doc2 = U().parseHtml(page2.html);
        const goEl = doc2.querySelector("a.download-link[href], a[href*='/watch/'], a[href*='/download/'], a[href*='.mp4'], a[href*='.mkv']");
        const goHref = U().absUrl(goEl?.getAttribute("href") || "", page2.baseUrl);
        if (!goHref) continue;
        if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(goHref)) {
          pushMedia(goHref, `أكوام القديم • ${qualityLabel || "HD"}`, goHref.includes("/download"));
          return found;
        }
        const page3 = await fetchOldAkwam(goHref, { timeoutMs: 8000 });
        const doc3 = U().parseHtml(page3.html);
        for (const s of doc3.querySelectorAll("video source[src], a[href*='.mp4'], a[href*='.mkv'], a[href*='.m3u8'], a.link[href]")) {
          const mediaUrl = U().absUrl(s.getAttribute("src") || s.getAttribute("href") || "", page3.baseUrl);
          if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(mediaUrl)) {
            const sizeAttr = s.getAttribute("size") || qualityLabel || "HD";
            pushMedia(mediaUrl, `أكوام القديم • ${String(sizeAttr).endsWith("p") ? sizeAttr : `${sizeAttr}p`}`);
          }
        }
        if (found.length) return found;
      }

      // Raw script URL scan fallback
      const rawMatches = [...page1.html.matchAll(/https?:\/\/[^"'<>\s\\]+\.(?:mp4|mkv|m3u8)(?:\?[^"'<>\s\\]*)?/gi)];
      for (const rm of rawMatches) {
        if (!/trailer|preview|logo/i.test(rm[0])) {
          pushMedia(rm[0], `أكوام القديم • ${qualityLabel || "مباشر"}`);
        }
      }
      return found;
    } catch (_) {
      return [];
    }
  }

  async function resolveDownloadLink(dlPageUrl, labelHint) {
    try {
      const page1 = await fetchOldAkwam(dlPageUrl, { timeoutMs: 8500 });
      const doc1 = U().parseHtml(page1.html);
      const direct = [];
      const seen = new Set();

      for (const a of doc1.querySelectorAll("a[href*='.mp4'], a[href*='.mkv'], a[href*='.m3u8'], video source[src], a.download-link[href], a.direct_link[href]")) {
        const href = U().absUrl(a.getAttribute("href") || a.getAttribute("src") || "", page1.baseUrl);
        if (!href || seen.has(href)) continue;
        seen.add(href);
        if (/\/link\/|\/download\//i.test(href) && !/\.(mp4|mkv|m3u8)/i.test(href)) {
          const nested = await resolveWatchLink(href, labelHint);
          for (const n of nested) direct.push({ ...n, isDownload: true });
          continue;
        }
        const qMatch = href.match(/\.(\d{3,4})\./) || String(labelHint || "").match(/(\d{3,4}p?)/i);
        const q = qMatch ? (String(qMatch[1]).endsWith("p") ? qMatch[1] : `${qMatch[1]}p`) : "تحميل مباشر";
        direct.push({
          server: `تحميل مباشر • ${q}${labelHint ? ` (${labelHint})` : ""}`,
          url: href,
          quality: q,
          isDownload: true,
          headers: { Referer: page1.url || dlPageUrl }
        });
      }

      if (direct.length) return direct;

      const shortLink = doc1.querySelector("a.link[href*='/link/'], a[href*='/link/']")?.getAttribute("href");
      if (shortLink) {
        const nested = await resolveWatchLink(shortLink, labelHint);
        return nested.map((n) => ({ ...n, isDownload: true }));
      }
    } catch (_) {}
    return [];
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.oldakwam = {
    id: "oldakwam",
    name: "أكوام القديم • Old Akwam",
    shortName: "أكوام القديم",
    logo: LOGO_SVG,
    desc: "الأرشيف الكلاسيكي لأكوام (old.akwam.ss) أفلام ومسلسلات وبرامج بروابط مباشرة.",

    async getSections() {
      if (cachedSections && cachedSections.length > 6) return cachedSections;
      try {
        const res = await fetchOldAkwam("/", { timeoutMs: 8500 });
        cachedSections = mergeLiveSections(U().parseHtml(res.html));
        return cachedSections.length ? cachedSections : DEFAULT_SECTIONS;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies";
      const sep = path.includes("?") ? "&" : "?";
      const target = page > 1 ? `${path}${sep}page=${page}` : path;
      const res = await fetchOldAkwam(target, { timeoutMs: 10000 });
      return parseItemsFromDoc(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchOldAkwam(`/search?q=${q}`, { timeoutMs: 10000 });
      return parseItemsFromDoc(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchOldAkwam(url, { timeoutMs: 9500 });
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1.entry-title, h1.sub_title, h1")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".movie-cover img, .subject_img img, .poster img")?.getAttribute("data-src") ||
        doc.querySelector(".movie-cover img, .subject_img img, .poster img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".widget-body h2 > div, .widget-body .text-white.font-size-18, .sub_desc, .widget-body p")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        item?.story ||
        ""
      );

      const episodes = [];
      const seenEp = new Set();
      const epRows = doc.querySelectorAll("#series-episodes .bg-primary2, .sub_episode_links a[href], .episodes-list a[href]");
      epRows.forEach((row, idx) => {
        const epLink = row.tagName === "A" ? row : (row.querySelector("h2.font-size-18 a, h2 a, a[href*='/episode/'], a[href]"));
        const href = U().absUrl(epLink?.getAttribute("href") || "", res.baseUrl);
        if (!href || seenEp.has(href)) return;
        seenEp.add(href);
        const epTitle = U().cleanText(epLink?.textContent || "") || `الحلقة ${episodes.length + 1}`;
        const thumb = U().cleanPoster(
          row.querySelector?.("img")?.getAttribute("data-src") || row.querySelector?.("img")?.getAttribute("src"),
          res.baseUrl
        ) || poster;
        episodes.push({
          number: episodes.length + 1,
          title: epTitle,
          url: href,
          poster: thumb,
          story
        });
      });

      return {
        ...item,
        title: title || item?.title,
        poster,
        story: story || "لا تتوفر قصة إضافية.",
        episodes
      };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchOldAkwam(targetUrl, { timeoutMs: 9500 });
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const directSeen = new Set();
      const buttons = doc.querySelectorAll(
        "a.link-btn[href], a[href*='/watch/'], a[href*='/download/'], a[href*='/link/'], .sub_direct_links a[href], .download_button a[href]"
      );

      for (const a of buttons) {
        const href = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!href || directSeen.has(href)) continue;
        directSeen.add(href);

        const tabPane = a.closest?.(".tab-pane");
        const tabId = tabPane?.getAttribute("id") || "";
        const qTab = tabId ? U().cleanText(doc.querySelector(`a[href="#${tabId}"]`)?.textContent || "") : "";
        const btnText = U().cleanText(a.textContent || "");
        const qualityLabel = qTab || btnText;

        if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(href)) {
          tasks.push(Promise.resolve([{
            server: `أكوام القديم • ${qualityLabel || "مباشر"}`,
            url: href,
            quality: U().extractQuality(qualityLabel || href) || "HD",
            isDownload: /download/i.test(btnText),
            headers: { Referer: targetUrl }
          }]));
        } else if (href.includes("/download/")) {
          tasks.push(resolveDownloadLink(href, qualityLabel));
        } else {
          tasks.push(resolveWatchLink(href, qualityLabel));
        }
      }

      // Direct iframe fallback inside Old Akwam pages
      for (const ifr of doc.querySelectorAll("iframe[src], iframe[data-src]")) {
        const src = U().absUrl(ifr.getAttribute("data-src") || ifr.getAttribute("src") || "", res.baseUrl);
        if (!src || directSeen.has(src) || /about:blank|google|facebook/i.test(src)) continue;
        directSeen.add(src);
        tasks.push(U().withTimeout(
          U().resolveEmbedUrl(src, targetUrl, "مشغل أكوام القديم", "HD"),
          6500,
          [{ server: "مشغل أكوام القديم", url: src, quality: "HD", headers: { Referer: targetUrl } }]
        ));
      }

      const settled = await Promise.allSettled(tasks);
      const streams = [];
      const seenUrl = new Set();
      for (const r of settled) {
        if (r.status !== "fulfilled" || !Array.isArray(r.value)) continue;
        for (const s of r.value) {
          if (!s?.url || seenUrl.has(s.url)) continue;
          seenUrl.add(s.url);
          streams.push(s);
        }
      }
      return streams;
    }
  };
})();
