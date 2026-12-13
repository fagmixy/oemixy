(function () {
  const DEFAULT_HOSTS = ["https://5tv.rest", "https://www.5tv.rest", "https://5tv.pro", "https://5tv.tv"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><defs><linearGradient id="ftvG" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#34d399"/><stop offset="100%" stop-color="#059669"/></linearGradient></defs><rect width="64" height="64" rx="14" fill="#0d1b17" stroke="url(#ftvG)" stroke-width="2.5"/><rect x="13" y="16" width="38" height="32" rx="8" fill="#10b981" fill-opacity="0.14" stroke="#34d399" stroke-width="3"/><text x="32" y="39" text-anchor="middle" fill="#34d399" font-family="sans-serif" font-weight="900" font-size="19">5TV</text></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "1. الرئيسية", path: "/" },
    { id: "new", title: "2. أحدث الإضافات", path: "/new-rows/" },
    { id: "movies", title: "3. أحدث الأفلام", path: "/latest-movies/" },
    { id: "series", title: "4. أحدث المسلسلات", path: "/latest-series/" },
    { id: "episodes", title: "5. أحدث الحلقات", path: "/latest-episodes/" },
    { id: "discover", title: "6. استكشف", path: "/discover/" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = DEFAULT_HOSTS[0];

  function getHosts() {
    return U()?.resolveSourceHosts?.("fivetv", DEFAULT_HOSTS) || DEFAULT_HOSTS;
  }

  function isBlockedBody(body) {
    return /cf-chl|just a moment|challenges\.cloudflare|attention required|enable javascript|checking your browser/i.test(String(body || ""));
  }

  async function fetch5tv(pathOrUrl, { forceWebView = false, timeoutMs = 12000, waitSelector = ".ftv-card, .ftv-poster, article, .card, a[href*='/movie/'], a[href*='/series/']" } = {}) {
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
          headers: { Referer: `${host}/`, "X-Wait-Selector": waitSelector }
        });
        const body = res?.body || "";
        const isCf = isBlockedBody(body);
        if (res && res.ok && !isCf && body.length > 600) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf || body.length <= 600)) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 22000,
            headers: { Referer: `${host}/`, "X-Wait-Selector": waitSelector }
          });
          if (wv && wv.ok && wv.body && !isBlockedBody(wv.body)) {
            try { activeHost = new URL(wv.url || host).origin; } catch (_) { activeHost = host; }
            return { html: wv.body, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ 5TV");
  }

  function parseCards(doc, baseUrl) {
    const cardEls = doc.querySelectorAll(".ftv-card, .ftv-poster, .poster-card, .movie-card, .card, article.post, article, .swiper-slide, .grid > div");
    const items = [];
    const seen = new Set();

    const extractFromEl = (card, anchorOverride = null) => {
      const a = anchorOverride || (card.tagName === "A" ? card : card.querySelector("a[href]"));
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || /\/(category|genre|tag|discover|page|new-rows|latest-movies|latest-series|latest-episodes)\/?$/i.test(href)) return;
      seen.add(href);

      const img = card.querySelector("img");
      const bgStyle = card.getAttribute("style") || card.querySelector("[style*='background']")?.getAttribute("style") || "";
      const bgMatch = bgStyle.match(/url\(['"]?([^'")]+)['"]?\)/i);
      const title = U().cleanText(
        card.querySelector(".ftv-card-title, .ftv-title, h3, h2, h4, .title, strong")?.textContent
        || a?.getAttribute("title")
        || img?.getAttribute("alt")
        || a?.textContent
        || ""
      );
      if (!title || title.length < 2) return;
      const poster = U().cleanPoster(
        img?.getAttribute("data-src") || img?.getAttribute("data-lazy-src") || img?.getAttribute("src") || (bgMatch && bgMatch[1]),
        baseUrl
      );
      const year = U().extractYear(title, card.textContent || "");
      const isSeries = /\/(series|episode|season)\/|مسلسل|موسم|حلقة/i.test(href + " " + title);
      items.push({
        id: href,
        sourceId: "fivetv",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: "HD",
        genre: isSeries ? "مسلسل" : "فيلم",
        story: ""
      });
    };

    for (const card of cardEls) extractFromEl(card);

    if (!items.length) {
      for (const a of doc.querySelectorAll("a[href*='/movie/'], a[href*='/series/'], a[href*='/episode/'], a[href*='/watch/'], a[href*='/show/']")) {
        if (a.querySelector("img") || (a.textContent && a.textContent.trim().length > 2)) {
          extractFromEl(a.parentElement || a, a);
        }
      }
    }
    return items;
  }

  async function fetchSigned5tvEmbedUrl(baseUrl, pageUrl, objectId, serverId) {
    if (!objectId || !serverId) return "";
    const http = window.OEMixyHttp;
    const ajaxUrl = U().absUrl("/wp-admin/admin-ajax.php", baseUrl);
    const body = `action=ftv_71_access_url&object_id=${encodeURIComponent(objectId)}&server_id=${encodeURIComponent(serverId)}&server_type=watch`;
    try {
      const res = await http.request(ajaxUrl, {
        method: "POST",
        body,
        timeoutMs: 9000,
        headers: {
          "Content-Type": "application/x-www-form-urlencoded; charset=UTF-8",
          Referer: pageUrl,
          Origin: baseUrl
        }
      });
      if (res?.body) {
        const json = JSON.parse(res.body);
        if (json?.success && json?.data?.url) {
          return String(json.data.url).replace(/\\\//g, "/").replace(/&amp;/g, "&");
        }
      }
    } catch (_) {}
    return "";
  }

  async function resolve5tvEmbed(embedUrl, pageUrl, label) {
    if (!embedUrl) return [];
    const http = window.OEMixyHttp;
    const cleanEmbed = String(embedUrl).replace(/&amp;/g, "&");
    let embedOrigin = "";
    try { embedOrigin = new URL(cleanEmbed).origin; } catch (_) {}

    // Try 5TV's custom Inertia (71stream) and Ultra4Vid (ult4vid/ultra4vid) embed pages first
    try {
      const res = await http.request(cleanEmbed, {
        timeoutMs: 9000,
        headers: { Referer: pageUrl || `${activeHost}/` }
      });
      const body = res?.body || "";
      if (body && body.length > 200) {
        // 1. 71Stream Inertia JSON data-page="... props.url ..."
        const dp = body.match(/data-page=["']([^"']+)["']/i);
        if (dp) {
          try {
            const decoded = dp[1]
              .replace(/&quot;/g, '"')
              .replace(/&#039;/g, "'")
              .replace(/&amp;/g, "&")
              .replace(/\\\//g, "/");
            const pageJson = JSON.parse(decoded);
            const propsUrl = pageJson?.props?.url;
            if (propsUrl && /^https?:\/\//i.test(propsUrl)) {
              const q = U().extractQuality(pageJson?.props?.title || propsUrl) || "HD";
              return [{
                server: `${label} (${q})`,
                url: propsUrl,
                quality: q,
                headers: { Referer: embedOrigin ? `${embedOrigin}/` : cleanEmbed }
              }];
            }
          } catch (_) {}
        }

        // 2. Ultra4Vid / HTML5 <source src="...mp4?exp=...&amp;sig=...">
        const cleanHtml = body.replace(/\\\//g, "/").replace(/&amp;/g, "&");
        const doc = U().parseHtml(cleanHtml);
        const found = [];
        const seenSrc = new Set();
        for (const s of doc.querySelectorAll("video source[src], video[src]")) {
          const src = (s.getAttribute("src") || "").replace(/&amp;/g, "&").trim();
          if (!src || !/^https?:\/\//i.test(src) || seenSrc.has(src)) continue;
          seenSrc.add(src);
          const q = s.getAttribute("size")
            ? `${s.getAttribute("size")}p`
            : (U().extractQuality(s.getAttribute("label") || src) || "HD");
          found.push({
            server: `${label} • ${q}`,
            url: src,
            quality: q,
            headers: { Referer: embedOrigin ? `${embedOrigin}/` : cleanEmbed }
          });
        }
        if (found.length) return found;

        const m = cleanHtml.match(/https?:\/\/[^"'<>\s\\]+\.(?:mp4|m3u8|mkv)(?:\?[^"'<>\s\\]*)?/gi);
        if (m) {
          for (const candidate of m) {
            if (!/\/ads\/|sample|thumb|sprite/i.test(candidate)) {
              return [{
                server: label,
                url: candidate,
                quality: U().extractQuality(candidate) || "HD",
                headers: { Referer: embedOrigin ? `${embedOrigin}/` : cleanEmbed }
              }];
            }
          }
        }
      }
    } catch (_) {}

    // Generic fallback resolver (StreamTape, Dood, Ok.ru, Vidara, etc.)
    const generic = await U().resolveEmbedUrl(cleanEmbed, pageUrl, label, U().extractQuality(label) || "HD");
    return Array.isArray(generic) ? generic : [];
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.fivetv = {
    id: "fivetv",
    name: "فايف تيفي • 5TV",
    shortName: "5TV",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
    desc: "أفلام ومسلسلات وحلقات جديدة • HD",

    async getSections() {
      const out = [];
      const seen = new Set();
      const push = (t, h) => {
        const title = U().cleanText(t);
        if (!title || title.length < 2 || title.length > 36 || !h || h.startsWith("#")) return;
        let rel = h;
        try { rel = new URL(h, activeHost).pathname + new URL(h, activeHost).search; } catch (_) {}
        const key = rel.toLowerCase();
        if (seen.has(key)) return;
        seen.add(key);
        out.push({ id: key, title, path: rel });
      };
      for (const d of DEFAULT_SECTIONS) push(d.title, d.path);

      try {
        const res = await fetch5tv("/");
        const doc = U().parseHtml(res.html);
        for (const a of doc.querySelectorAll("header nav a[href], nav a[href]")) {
          const href = a.getAttribute("href") || "";
          if (/\/(movies|series|episodes|new-rows|discover|category|genre)/i.test(href)) {
            push(a.textContent, href);
          }
        }
      } catch (_) {}
      return out.length ? out : DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      let res = await fetch5tv(target);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetch5tv(target, { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      if (!items.length && path !== "/") {
        res = await fetch5tv("/", { forceWebView: true, timeoutMs: 22000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      let res = await fetch5tv(`/?s=${q}`);
      let items = parseCards(U().parseHtml(res.html), res.baseUrl);
      if (!items.length) {
        res = await fetch5tv(`/search?q=${q}`, { forceWebView: true, timeoutMs: 20000 });
        items = parseCards(U().parseHtml(res.html), res.baseUrl);
      }
      return items;
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetch5tv(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1, .ftv-title")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".ftv-poster img, .poster img, img")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".ftv-story, .story, .description, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll(".ftv-episodes a[href], .episodes a[href], a[href*='/episode/']")) {
        const epUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!epUrl || epUrl === url || seenEp.has(epUrl)) continue;
        seenEp.add(epUrl);
        episodes.push({ number: episodes.length + 1, title: U().cleanText(a.textContent || "") || `الحلقة ${episodes.length + 1}`, url: epUrl, poster, story, year });
      }
      return { ...item, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetch5tv(targetUrl, {
        timeoutMs: 12000,
        waitSelector: ".ftv-watch-tab, [data-server-url], iframe[src]"
      });
      const doc = U().parseHtml(res.html);

      const serversSection = doc.querySelector(".ftv-media-servers");
      const objectId = serversSection?.getAttribute("data-history-object-id") ||
        (res.html.match(/"objectId"\s*:\s*(\d+)/)?.[1] || "");

      const tasks = [];
      const seen = new Set();

      // Primary: .ftv-watch-tab buttons require signed token via POST /wp-admin/admin-ajax.php (ftv_71_access_url)
      for (const btn of doc.querySelectorAll(".ftv-watch-tab[data-server-url], [data-server-url]")) {
        const rawUrl = U().absUrl(btn.getAttribute("data-server-url") || "", res.baseUrl);
        const serverId = btn.getAttribute("data-server-id") || "";
        const isVip = btn.getAttribute("data-server-vip") === "1";
        if (!rawUrl || isVip || seen.has(`${serverId}:${rawUrl}`)) continue;
        seen.add(`${serverId}:${rawUrl}`);

        const label = U().cleanText(btn.textContent || "").replace(/^\d+\s*/, "").trim() || "5TV Server";
        tasks.push((async () => {
          let embedUrl = rawUrl;
          if (/71stream\.|ult4vid\.|ultra4vid\./i.test(rawUrl) && objectId && serverId) {
            const signed = await fetchSigned5tvEmbedUrl(res.baseUrl, targetUrl, objectId, serverId);
            if (signed) embedUrl = signed;
          }
          return resolve5tvEmbed(embedUrl, targetUrl, label);
        })());
      }

      // Secondary: direct iframe/embed/download selectors
      for (const el of doc.querySelectorAll("[data-url], [data-src], [data-embed], iframe[src]")) {
        const u = U().absUrl(
          el.getAttribute("data-url") || el.getAttribute("data-src") || el.getAttribute("data-embed") || el.getAttribute("src") || "",
          res.baseUrl
        );
        if (!u || u.includes("about:blank") || seen.has(u)) continue;
        seen.add(u);
        const label = U().cleanText(el.textContent || "") || "5TV Server";
        tasks.push(resolve5tvEmbed(u, targetUrl, label));
      }

      const settled = await Promise.allSettled(tasks);
      const out = [];
      const seenOut = new Set();
      for (const r of settled) {
        if (r.status !== "fulfilled" || !Array.isArray(r.value)) continue;
        for (const st of r.value) {
          if (!st?.url || seenOut.has(st.url)) continue;
          seenOut.add(st.url);
          out.push(st);
        }
      }
      return out;
    }
  };
})();
