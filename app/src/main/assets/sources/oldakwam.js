(function () {
  const DEFAULT_HOSTS = [
    "https://old.akwam.ss",
    "https://old.akwam.to"
  ];

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#18120c" stroke="#d9822b" stroke-width="2"/><path d="M18 46L30 16h5l11 30h-6l-2.5-7H26.5L24 46h-6zm10-12h8l-4-11.5L28 34z" fill="#f5b942"/><circle cx="50" cy="14" r="5" fill="#e67e22"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "movies-en", title: "1. الأفلام الأجنبية", path: "/cat/156/الأفلام-الاجنبية" },
    { id: "movies-ar", title: "2. الأفلام العربية", path: "/cat/155/الأفلام-العربية" },
    { id: "movies-in", title: "3. الأفلام الهندية", path: "/cat/168/الافلام-الهندية" },
    { id: "movies-bluray", title: "4. أفلام فائقة الدقة", path: "/cat/183/الافلام-فائقة-الدقة-Blu-ray" },
    { id: "series-en", title: "5. المسلسلات الأجنبية", path: "/cat/166/المسلسلات-الاجنبية" },
    { id: "series-ar", title: "6. المسلسلات العربية", path: "/cat/80/المسلسلات-العربية" },
    { id: "series-as", title: "7. المسلسلات الآسيوية", path: "/cat/185/المسلسلات-الاسيوية" },
    { id: "series-dub", title: "8. المسلسلات المدبلجة", path: "/cat/190/المسلسلات-المدبلجة" },
    { id: "anime", title: "9. الأنمي", path: "/cat/83/الانمي" },
    { id: "shows", title: "10. البرامج التلفزيونية", path: "/cat/81/البرامج-التلفزيونية" },
    { id: "wwe", title: "11. المصارعة الحرة", path: "/cat/88/المصارعة-الحرة" },
    { id: "plays", title: "12. مسرحيات", path: "/cat/149/مسرحيات" },
    { id: "docs", title: "13. أفلام وثائقية", path: "/cat/94/افلام-وثائقية" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = DEFAULT_HOSTS[0];
  let cachedSections = null;

  function getHosts() {
    return U()?.resolveSourceHosts?.("oldakwam", DEFAULT_HOSTS) || DEFAULT_HOSTS;
  }

  function isBlocked(body) {
    return /cf-chl|just a moment|challenges\.cloudflare|attention required/i.test(String(body || ""));
  }

  async function fetchOldAkwam(pathOrUrl, { forceWebView = false, timeoutMs = 11000 } = {}) {
    const http = window.OEMixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const allHosts = getHosts();
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...allHosts.filter((h) => h !== activeHost)];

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
        const isCf = isBlocked(body);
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
          if (wv && wv.ok && wv.body && wv.body.length > 500 && !isBlocked(wv.body)) {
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

  function parseItemsFromDoc(doc, baseUrl, sectionPath = "") {
    const boxes = doc.querySelectorAll(
      ".subject_box, .tags_box, .box_item, .widget-body .entry-box.entry-box-1, .entry-box"
    );
    const items = [];
    const seen = new Set();

    for (const box of boxes) {
      const linkEl = box.tagName === "A"
        ? box
        : (box.querySelector("a[href]"));
      const href = U().absUrl(linkEl?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /login|register|contactus|dmca|ad-policy|\/cat\/|\/news|\/tv|\/live|\/radio/i.test(href)) continue;
      if (/^https?:\/\/[^/]+\/?$/.test(href)) continue;
      seen.add(href);

      const imgEl = box.querySelector("img");
      const bgStyle = box.querySelector(".tag_box_image")?.getAttribute("style") || "";
      const bgMatch = bgStyle.match(/url\(['"]?([^'")]+)['"]?\)/i);

      const titleEl = box.querySelector(".subject_title h3, .entry-title a, h1, h3, h2");
      const title = U().cleanText(
        titleEl?.textContent ||
        linkEl?.getAttribute("title") ||
        imgEl?.getAttribute("alt") ||
        linkEl?.textContent ||
        ""
      );
      if (!title || title.length < 2) continue;

      const poster = U().cleanPoster(
        imgEl?.getAttribute("data-src") || imgEl?.getAttribute("data-original") || imgEl?.getAttribute("src") || (bgMatch && bgMatch[1]),
        baseUrl
      );
      const desc = U().cleanText(box.querySelector(".subject_title .desc")?.textContent || "");
      const quality = U().extractQuality(`${title} ${desc}`) || "HD";
      const year = U().extractYear(title, desc);
      const isSeriesCat = /\/cat\/(?:80|166|185|190|83)\//.test(sectionPath);
      const isSeries = isSeriesCat || /\/(series|shows|episodes?|season)\//i.test(href) || /مسلسل|موسم|حلقة|انمي|أنمي/.test(title);

      items.push({
        id: href,
        sourceId: "oldakwam",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality,
        genre: "",
        story: desc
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
      if (/login|register|contactus|dmca|ad-policy|favorite|notifications|news|live|tv|radio/i.test(path)) return;
      let rel = path;
      try {
        const u = new URL(path, activeHost);
        rel = decodeURIComponent(u.pathname) + u.search;
      } catch (_) {}
      const key = rel.toLowerCase();
      if (seen.has(key)) return;
      seen.add(key);
      out.push({ id: key, title: cleanTitle, path: rel });
    };

    for (const def of DEFAULT_SECTIONS) pushSec(def.title, def.path);
    const anchors = doc.querySelectorAll(".main_menu a[href*='/cat/'], nav a[href*='/cat/']");
    for (const a of anchors) {
      const href = a.getAttribute("href") || "";
      if (/\/cat\//i.test(href)) {
        pushSec(a.textContent, href);
      }
    }
    return out;
  }

  async function resolveDownloadOrWatch(dlPageUrl, labelHint) {
    const out = [];
    const seen = new Set();
    const cleanHint = U().cleanText(labelHint || "");
    const qHint = U().extractQuality(cleanHint || dlPageUrl) || "HD";

    const pushStream = (rawUrl, serverLabel, isDownload = false, referer = dlPageUrl) => {
      let abs = U().absUrl(rawUrl, activeHost);
      if (!abs) return;
      if (abs.startsWith("http://") && !/localhost|127\.0\.0\.1/.test(abs)) {
        abs = abs.replace(/^http:\/\//i, "https://");
      }
      if (seen.has(abs)) return;
      seen.add(abs);
      const q = U().extractQuality(abs) || qHint;
      out.push({
        server: serverLabel,
        url: abs,
        quality: q,
        isDownload,
        headers: { Referer: referer || dlPageUrl }
      });
    };

    try {
      // 1. Seed session cookies with GET if needed, then POST to old.akwam.ss/download/... JSON API
      let pageRes = null;
      try {
        pageRes = await fetchOldAkwam(dlPageUrl, { timeoutMs: 8500 });
      } catch (_) {}

      const http = window.OEMixyHttp;
      const postRes = await http.request(dlPageUrl, {
        method: "POST",
        body: "",
        timeoutMs: 9500,
        headers: {
          Referer: dlPageUrl,
          Origin: new URL(dlPageUrl).origin,
          "X-Requested-With": "XMLHttpRequest"
        }
      });

      if (postRes?.body) {
        try {
          const json = JSON.parse(postRes.body);
          if (json?.direct_link && /^https?:\/\//i.test(json.direct_link)) {
            pushStream(
              json.direct_link,
              `أكوام القديم • مباشر (${qHint})`,
              false,
              dlPageUrl
            );
          }
          if (json?.hash_data) {
            const slug = dlPageUrl.split("/").filter(Boolean).pop() || "watch";
            const origin = new URL(dlPageUrl).origin;
            const watchUrl = `${origin}/watching/${json.hash_data}/${slug}`;
            try {
              const wPage = await fetchOldAkwam(watchUrl, { timeoutMs: 8500 });
              const wDoc = U().parseHtml(wPage.html);
              for (const s of wDoc.querySelectorAll("video source[src], video[src]")) {
                const src = s.getAttribute("src") || "";
                if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(src)) {
                  pushStream(src, `أكوام القديم • مشاهدة (${qHint})`, false, watchUrl);
                }
              }
              if (!out.length) {
                const rawWatch = wPage.html.match(/https?:\/\/[^"'<>\s\\]+\.(?:mp4|mkv|m3u8)(?:\?[^"'<>\s\\]*)?/i);
                if (rawWatch) {
                  pushStream(rawWatch[0], `أكوام القديم • مشاهدة (${qHint})`, false, watchUrl);
                }
              }
            } catch (_) {}
          }
        } catch (_) {}
      }

      // 2. Fallback HTML scan from GET page if POST JSON didn't yield links
      if (!out.length && pageRes?.html) {
        const doc = U().parseHtml(pageRes.html);
        for (const a of doc.querySelectorAll("video source[src], video[src], a.download_button[href], a[href*='.mp4'], a[href*='.mkv'], a[href*='.m3u8']")) {
          const u = a.getAttribute("src") || a.getAttribute("href") || "";
          if (/\.(mp4|mkv|m3u8)(\?|$)/i.test(u)) {
            pushStream(u, `أكوام القديم • ${qHint}`);
          }
        }
      }
    } catch (_) {}

    return out;
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.oldakwam = {
    id: "oldakwam",
    name: "أكوام القديم • Old Akwam",
    shortName: "أكوام القديم",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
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
      const path = section?.path || DEFAULT_SECTIONS[0].path;
      const cleanPath = path.replace(/\/+$/, "");
      const target = page > 1 ? `${cleanPath}/page/${page}` : path;
      const res = await fetchOldAkwam(target, { timeoutMs: 10500 });
      return parseItemsFromDoc(U().parseHtml(res.html), res.baseUrl, path);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      if (!q) return [];
      const res = await fetchOldAkwam(`/search/${q}`, { timeoutMs: 10500 });
      return parseItemsFromDoc(U().parseHtml(res.html), res.baseUrl, "/search");
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchOldAkwam(url, { timeoutMs: 9500 });
      const doc = U().parseHtml(res.html);

      const title = U().cleanText(doc.querySelector(".sub_title h1, h1.entry-title, h1")?.textContent || item?.title || "");
      const poster = U().cleanPoster(
        doc.querySelector(".sub_img img, .movie-cover img, .subject_img img, .poster img")?.getAttribute("data-src") ||
        doc.querySelector(".sub_img img, .movie-cover img, .subject_img img, .poster img")?.getAttribute("src") ||
        item?.poster,
        res.baseUrl
      );
      const story = U().cleanText(
        doc.querySelector("#sub-description, .sub_desc, .widget-body h2 > div, .widget-body p")?.textContent ||
        doc.querySelector('meta[name="description"]')?.getAttribute("content") ||
        item?.story ||
        ""
      );

      const episodes = [];
      const seenEp = new Set();

      // Old Akwam lists series episodes as .sub_episode_links .direct_link_box with /download/<hash>/<slug>
      const epBoxes = doc.querySelectorAll(".sub_episode_links .direct_link_box");
      for (const box of epBoxes) {
        const dlAnchor = box.querySelector("a.download_btn[href], a[href*='/download/']");
        const href = U().absUrl(dlAnchor?.getAttribute("href") || "", res.baseUrl);
        if (!href || seenEp.has(href)) continue;
        seenEp.add(href);

        const epHeading = U().cleanText(box.querySelector(".sub_epsiode_title, h2")?.textContent || "");
        const fileTitle = U().cleanText(box.querySelector(".sub_file_title")?.textContent || "");
        const epTitle = epHeading || fileTitle || `الحلقة ${episodes.length + 1}`;
        episodes.push({
          number: episodes.length + 1,
          title: epTitle,
          url: href,
          poster,
          story
        });
      }

      // Secondary check for classic episode page anchors if any
      if (!episodes.length) {
        const epRows = doc.querySelectorAll("#series-episodes .bg-primary2 a[href], .episodes-list a[href]");
        for (const a of epRows) {
          const href = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
          if (!href || seenEp.has(href)) continue;
          seenEp.add(href);
          episodes.push({
            number: episodes.length + 1,
            title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`,
            url: href,
            poster,
            story
          });
        }
      }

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

      // Episode entries on Old Akwam pass /download/<hash>/<slug> directly
      if (/\/download\//i.test(targetUrl)) {
        return resolveDownloadOrWatch(targetUrl, item?.title || "");
      }

      const res = await fetchOldAkwam(targetUrl, { timeoutMs: 9500 });
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seenHref = new Set();

      const directBoxes = doc.querySelectorAll(".sub_direct_links .direct_link_box, .sub_episode_links .direct_link_box");
      for (const box of directBoxes) {
        const fileHint = U().cleanText(box.querySelector(".sub_file_title")?.textContent || "");
        const dlEl = box.querySelector("a.download_btn[href], a[href*='/download/'], a[href*='/watch/']");
        const href = U().absUrl(dlEl?.getAttribute("href") || "", res.baseUrl);
        if (!href || seenHref.has(href)) continue;
        seenHref.add(href);
        tasks.push(resolveDownloadOrWatch(href, fileHint || dlEl?.textContent || item?.title));
      }

      if (!tasks.length) {
        const buttons = doc.querySelectorAll("a.download_btn[href], a[href*='/download/'], a[href*='/watch/']");
        for (const a of buttons) {
          const href = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
          if (!href || seenHref.has(href)) continue;
          seenHref.add(href);
          tasks.push(resolveDownloadOrWatch(href, a.textContent || item?.title));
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
