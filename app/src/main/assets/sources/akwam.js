(function () {
  const HOSTS = [
    "https://akwam.ss",
    "https://akwam.ee",
    "https://akwam.it",
    "https://old.akwam.ss"
  ];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M18 46L30 16h5l11 30h-6l-2.5-7H26.5L24 46h-6zm10-12h8l-4-11.5L28 34z" fill="#f3951e"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية", path: "/one" },
    { id: "recent", title: "أضيف حديثاً", path: "/recent" },
    { id: "movies", title: "جميع الأفلام", path: "/movies" },
    { id: "movies-ar", title: "أفلام عربية", path: "/movies?section=29" },
    { id: "movies-en", title: "أفلام أجنبية", path: "/movies?section=30" },
    { id: "movies-in", title: "أفلام هندية", path: "/movies?section=31" },
    { id: "movies-as", title: "أفلام آسيوية", path: "/movies?section=33" },
    { id: "movies-anime", title: "أفلام أنمي", path: "/movies?section=30&category=30" },
    { id: "movies-netflix", title: "أفلام NETFLIX", path: "/movies?category=72" },
    { id: "series", title: "جميع المسلسلات", path: "/series" },
    { id: "series-ramadan", title: "مسلسلات رمضان", path: "/series?category=87" },
    { id: "series-ar", title: "مسلسلات عربية", path: "/series?section=29" },
    { id: "series-en", title: "مسلسلات أجنبية", path: "/series?section=30" },
    { id: "series-tr", title: "مسلسلات تركية", path: "/series?section=32" },
    { id: "series-as", title: "مسلسلات آسيوية", path: "/series?section=33" },
    { id: "series-anime", title: "مسلسلات أنمي", path: "/series?category=30" },
    { id: "series-netflix", title: "مسلسلات NETFLIX", path: "/series?category=72" },
    { id: "shows-tv", title: "برامج تلفزيونية", path: "/shows?section=42" },
    { id: "shows-plays", title: "مسرحيات", path: "/shows?section=45" },
    { id: "shows-wwe", title: "مصارعة حرة", path: "/shows?section=43" },
    { id: "shows-doc", title: "وثائقيات", path: "/shows?section=46" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];
  let cachedSections = null;

  async function fetchHost(pathOrUrl, timeoutMs = 8500) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];

    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, {
          timeoutMs,
          headers: { Referer: `${host}/` }
        });
        if (res && res.ok && res.body && res.body.length > 500) {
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
    throw lastErr || new Error("تعذر الاتصال بموقع أكوام");
  }

  function parseItemsFromDoc(doc, baseUrl) {
    const boxes = doc.querySelectorAll(".widget-body .entry-box.entry-box-1, .entry-box.entry-box-1");
    const items = [];
    const seen = new Set();

    for (const box of boxes) {
      const linkEl = box.querySelector(".entry-title a") || box.querySelector(".entry-image a.box") || box.querySelector("a[href]");
      const imgEl = box.querySelector(".entry-image img") || box.querySelector("img");
      const href = U().absUrl(linkEl?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href)) continue;
      seen.add(href);

      const title = U().cleanText(linkEl?.textContent || imgEl?.getAttribute("alt") || "");
      if (!title) continue;

      const poster = U().cleanPoster(
        imgEl?.getAttribute("data-src") || imgEl?.getAttribute("src"),
        baseUrl
      );
      const rating = U().cleanText(box.querySelector(".labels .label.rating")?.textContent || "");
      const quality = U().extractQuality(box.querySelector(".labels .label.quality")?.textContent || "") || U().cleanText(box.querySelector(".labels .label.quality")?.textContent || "");
      const epHint = U().cleanText(box.querySelector(".labels .label.series")?.textContent || "");
      const tags = Array.from(box.querySelectorAll(".entry-body .badge"))
        .map((b) => U().cleanText(b.textContent))
        .filter(Boolean);
      const year = U().extractYear(tags.join(" "), title);

      const isSeries = /\/(series|shows|episodes?)\//i.test(href) || Boolean(epHint);
      items.push({
        id: href,
        sourceId: "akwam",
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
      if (!cleanTitle || cleanTitle.length > 42 || !path) return;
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

    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);

    const anchors = doc.querySelectorAll("nav a[href], .menu-header a[href], .main-categories-list a[href], .dropdown-menu a[href]");
    for (const a of anchors) {
      const href = a.getAttribute("href") || "";
      if (/\/(movies|series|shows|recent)/i.test(href)) {
        pushSec(a.textContent, href);
      }
    }
    return out;
  }

  async function resolveWatchLink(watchPageUrl, refererUrl, qualityLabel) {
    try {
      const page1 = await fetchHost(watchPageUrl, 7500);
      const doc1 = U().parseHtml(page1.html);
      const stepLinks = [];

      // Direct video/source inside watch page
      const directVid = doc1.querySelectorAll("video source[src], a[href*='/link/']");
      for (const el of directVid) {
        const u = U().absUrl(el.getAttribute("src") || el.getAttribute("href") || "", page1.baseUrl);
        if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(u)) {
          return [{
            server: `أكوام مباشر (${qualityLabel || "HD"})`,
            url: u,
            quality: qualityLabel || "HD",
            headers: { Referer: `${page1.baseUrl}/` }
          }];
        }
        if (u.includes("/link/")) stepLinks.push(u);
      }

      if (!stepLinks.length) {
        const m = page1.html.match(/https?:\/\/[^"'<>]+\/link\/[^"'<>]+/i);
        if (m) stepLinks.push(m[0]);
      }

      for (const linkUrl of stepLinks.slice(0, 2)) {
        const page2 = await fetchHost(linkUrl, 7500);
        const doc2 = U().parseHtml(page2.html);
        const goEl = doc2.querySelector("a.download-link[href], a[href*='/watch/'], a[href*='/download/']");
        const goHref = U().absUrl(goEl?.getAttribute("href") || "", page2.baseUrl);
        if (!goHref) continue;

        const page3 = await fetchHost(goHref, 7500);
        const doc3 = U().parseHtml(page3.html);
        const srcs = doc3.querySelectorAll("video source[src], a[href*='.mp4'], a[href*='.mkv'], a[href*='.m3u8']");
        const found = [];
        for (const s of srcs) {
          const mediaUrl = U().absUrl(s.getAttribute("src") || s.getAttribute("href") || "", page3.baseUrl);
          if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(mediaUrl)) {
            const sizeAttr = s.getAttribute("size") || qualityLabel || "HD";
            found.push({
              server: `أكوام • ${sizeAttr}p`,
              url: mediaUrl,
              quality: `${sizeAttr}p`,
              headers: { Referer: `${page3.baseUrl}/` }
            });
          }
        }
        if (found.length) return found;
      }
    } catch (_) {}
    return [];
  }

  async function resolveDownloadLink(dlPageUrl, refererUrl, labelHint) {
    try {
      const page1 = await fetchHost(dlPageUrl, 7500);
      const doc1 = U().parseHtml(page1.html);
      const direct = [];
      const seen = new Set();

      const candidates = doc1.querySelectorAll("a[href*='.mp4'], a[href*='.mkv'], a[href*='.m3u8'], video source[src]");
      for (const a of candidates) {
        const href = U().absUrl(a.getAttribute("href") || a.getAttribute("src") || "", page1.baseUrl);
        if (!href || seen.has(href)) continue;
        seen.add(href);
        const qMatch = href.match(/\.(\d{3,4})\./) || labelHint.match(/(\d{3,4}p?)/i);
        const q = qMatch ? (String(qMatch[1]).endsWith("p") ? qMatch[1] : `${qMatch[1]}p`) : "تحميل مباشر";
        direct.push({
          server: `تحميل مباشر • ${q} ${labelHint ? `(${labelHint})` : ""}`.trim(),
          url: href,
          quality: q,
          isDownload: true,
          headers: { Referer: `${page1.baseUrl}/` }
        });
      }

      if (direct.length) return direct;

      // Fallback through /link/ redirect
      const shortLink = doc1.querySelector("a.link[href*='/link/'], a[href*='/link/']")?.getAttribute("href");
      if (shortLink) {
        return await resolveWatchLink(shortLink, dlPageUrl, labelHint);
      }
    } catch (_) {}
    return [];
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.akwam = {
    id: "akwam",
    name: "أكوام • Akwam",
    shortName: "أكوام",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات وبرامج عربية وأجنبية بدون إعلانات مع تحميل ومشاهدة مباشرة.",

    async getSections() {
      if (cachedSections && cachedSections.length > 8) return cachedSections;
      try {
        const res = await fetchHost("/one", 7500);
        const doc = U().parseHtml(res.html);
        cachedSections = mergeLiveSections(doc);
        return cachedSections;
      } catch (_) {
        return DEFAULT_SECTIONS;
      }
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movies";
      const sep = path.includes("?") ? "&" : "?";
      const target = page > 1 ? `${path}${sep}page=${page}` : path;
      const res = await fetchHost(target, 9000);
      const doc = U().parseHtml(res.html);
      return parseItemsFromDoc(doc, res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchHost(`/search?q=${q}`, 9000);
      const doc = U().parseHtml(res.html);
      return parseItemsFromDoc(doc, res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchHost(url, 8500);
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector("h1.entry-title")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".movie-cover img")?.getAttribute("data-src") ||
        doc.querySelector(".movie-cover img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector(".widget-body h2 > div, .widget-body .text-white.font-size-18, .widget-body p")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        item?.story ||
        ""
      );

      const metaParts = [];
      for (const el of doc.querySelectorAll(".movie-cover .font-size-16")) {
        const line = U().cleanText(el.textContent);
        if (line && line.length < 90) metaParts.push(line);
      }

      const episodes = [];
      const epRows = doc.querySelectorAll("#series-episodes .bg-primary2");
      epRows.forEach((row, idx) => {
        const epLink = row.querySelector("h2.font-size-18 a, h2 a, a[href*='/episode/']");
        const href = U().absUrl(epLink?.getAttribute("href") || "", res.baseUrl);
        const epTitle = U().cleanText(epLink?.textContent || "") || `الحلقة ${idx + 1}`;
        const thumb = U().cleanPoster(
          row.querySelector("img")?.getAttribute("data-src") || row.querySelector("img")?.getAttribute("src"),
          res.baseUrl
        ) || poster;
        if (href) {
          episodes.push({
            number: idx + 1,
            title: epTitle,
            url: href,
            poster: thumb,
            story
          });
        }
      });

      return {
        ...item,
        title: title || item?.title,
        poster,
        story: story || "لا تتوفر قصة إضافية.",
        genre: metaParts.slice(0, 4).join(" • ") || item?.genre || "",
        episodes
      };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchHost(targetUrl, 8500);
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const directSeen = new Set();
      const buttons = doc.querySelectorAll("a.link-btn[href], a[href*='/watch/'], a[href*='/download/']");

      for (const a of buttons) {
        const href = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!href || directSeen.has(href)) continue;
        directSeen.add(href);

        const tabPane = a.closest(".tab-pane");
        const tabId = tabPane?.getAttribute("id") || "";
        const qTab = tabId
          ? U().cleanText(doc.querySelector(`a[href="#${tabId}"]`)?.textContent || "")
          : "";
        const btnText = U().cleanText(a.textContent || "");
        const qualityLabel = qTab || btnText;

        if (href.includes("/download/")) {
          tasks.push(resolveDownloadLink(href, targetUrl, qualityLabel));
        } else if (href.includes("/watch/")) {
          tasks.push(resolveWatchLink(href, targetUrl, qualityLabel));
        }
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
