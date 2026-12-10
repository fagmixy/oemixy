(function () {
  const HOSTS = ["https://www.showbox.media", "https://showbox.media"];
  const FEBBOX_HOSTS = ["https://www.febbox.com", "https://febbox.com"];
  const FEBBOX_UI_TOKEN = "eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9.eyJpYXQiOjE3OTY1MDgwODYsIm5iZiI6MTc5NjUwODA4NiwiZXhwIjoxODI3NjEyMTA2LCJkYXRhIjp7InVpZCI6NTYxNzYzLCJ0b2tlbiI6IjY0NzlhNWI2ZmY4NzcxZjU2MTc5Y2M3ODRmODIxYjU0In19.-hseuaePXNENEhZX2EfUwvILeOG6Etf1Tx1uHnppF7k";

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><rect x="14" y="16" width="36" height="32" rx="6" fill="none" stroke="#eab308" stroke-width="3.5"/><path d="M27 24v16l13-8-13-8z" fill="#eab308"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية • الرائج", path: "/" },
    { id: "movies", title: "جميع الأفلام • Movies", path: "/movie" },
    { id: "tv", title: "جميع المسلسلات • TV Shows", path: "/tv" },
    { id: "top-movies", title: "أعلى الأفلام تقييماً", path: "/movie?sort=rating" },
    { id: "top-tv", title: "أعلى المسلسلات مشاهدة", path: "/tv?sort=views" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  function seedFebCookie() {
    try {
      if (window.AndroidBridge && typeof window.AndroidBridge.setSiteCookie === "function") {
        for (const h of FEBBOX_HOSTS) {
          window.AndroidBridge.setSiteCookie(h, `ui=${FEBBOX_UI_TOKEN}`);
        }
      }
    } catch (_) {}
  }

  async function fetchSb(pathOrUrl, { forceWebView = false, timeoutMs = 13000 } = {}) {
    seedFebCookie();
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, { useWebView: forceWebView, timeoutMs, headers: { Referer: `${host}/` } });
        const body = res?.body || "";
        const isCf = /cf-chl|just a moment|challenges\.cloudflare/i.test(body);
        if (res && res.ok && !isCf && body.length > 600) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf)) {
          const wv = await http.request(target, { useWebView: true, timeoutMs: 24000, headers: { Referer: `${host}/` } });
          if (wv && wv.ok && wv.body && !/just a moment|cf-chl/i.test(wv.body)) {
            try { activeHost = new URL(wv.url || host).origin; } catch (_) { activeHost = host; }
            return { html: wv.body, baseUrl: activeHost, url: wv.url || target };
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ ShowBox");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".flw-item, .film-item, article.movie-item, .grid .item");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.querySelector("a.film-poster-ahref[href], h2.film-name a[href], a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href) || !/\/(movie|tv)\//i.test(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector(".film-name, h2, h3, .title")?.textContent || a?.getAttribute("title") || img?.getAttribute("alt") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
      const year = U().extractYear(card.querySelector(".fdi-item, .year")?.textContent || "", title);
      const isSeries = /\/tv\//i.test(href);
      items.push({
        id: href,
        sourceId: "showbox",
        type: isSeries ? "series" : "movie",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: "4K / HD",
        genre: isSeries ? "TV Show" : "Movie",
        story: ""
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.showbox = {
    id: "showbox",
    name: "شو بوكس • ShowBox",
    shortName: "ShowBox",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات 4K & HD عبر ShowBox & FebBox.",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/movie";
      const sep = path.includes("?") ? "&" : "?";
      const target = page > 1 ? `${path}${sep}page=${page}` : path;
      const res = await fetchSb(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchSb(`/search?keyword=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchSb(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h2.heading-name, h1")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".film-poster img, img.film-poster-img")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".description, .story")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const idMatch = url.match(/\/(?:movie|tv)\/[^/]*?-(\d+)/i) || res.html.match(/data-id=['"](\d+)['"]/);
      const sbId = idMatch ? idMatch[1] : "";
      const sbType = item?.type === "series" || /\/tv\//i.test(url) ? 2 : 1;

      // Try FebBox share_link lookup
      let shareKey = "";
      if (sbId) {
        try {
          const shareRes = await fetchSb(`${activeHost}/index/share_link?id=${sbId}&type=${sbType}`, { timeoutMs: 8500 });
          const j = JSON.parse(shareRes.html);
          const link = j?.data?.link || "";
          const km = link.match(/\/share\/([A-Za-z0-9_-]+)/);
          if (km) shareKey = km[1];
        } catch (_) {}
      }

      const episodes = [];
      if (shareKey && sbType === 2) {
        try {
          const fbRes = await window.StreamixyHttp.request(`https://www.febbox.com/file/file_share_list?share_key=${encodeURIComponent(shareKey)}&pwd=`, {
            timeoutMs: 9000,
            headers: { Cookie: `ui=${FEBBOX_UI_TOKEN}`, Referer: `https://www.febbox.com/share/${shareKey}` }
          });
          const fj = JSON.parse(fbRes.body || "{}");
          for (const f of (fj?.data?.file_list || [])) {
            episodes.push({
              number: episodes.length + 1,
              title: f.file_name || `حلقة ${episodes.length + 1}`,
              shareKey,
              fid: f.fid,
              isDir: f.is_dir,
              url: `https://www.febbox.com/share/${shareKey}?fid=${f.fid}`,
              poster,
              story,
              year
            });
          }
        } catch (_) {}
      }

      return { ...item, sbId, sbType, shareKey, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      seedFebCookie();
      let shareKey = item?.shareKey || "";
      if (!shareKey && item?.url) {
        const m = String(item.url).match(/\/(?:movie|tv)\/[^/]*?-(\d+)/i);
        const sbId = item?.sbId || (m ? m[1] : "");
        const sbType = item?.sbType || (/\/tv\//i.test(item.url) ? 2 : 1);
        if (sbId) {
          try {
            const shareRes = await fetchSb(`${activeHost}/index/share_link?id=${sbId}&type=${sbType}`, { timeoutMs: 9000 });
            const j = JSON.parse(shareRes.html);
            const km = String(j?.data?.link || "").match(/\/share\/([A-Za-z0-9_-]+)/);
            if (km) shareKey = km[1];
          } catch (_) {}
        }
      }

      const out = [];
      if (!shareKey) return out;
      try {
        const fbRes = await window.StreamixyHttp.request(`https://www.febbox.com/file/file_share_list?share_key=${encodeURIComponent(shareKey)}&pwd=${item?.fid ? `&parent_id=${item.fid}` : ""}`, {
          timeoutMs: 9500,
          headers: { Cookie: `ui=${FEBBOX_UI_TOKEN}`, Referer: `https://www.febbox.com/share/${shareKey}` }
        });
        const fj = JSON.parse(fbRes.body || "{}");
        const files = fj?.data?.file_list || [];
        for (const f of files.slice(0, 8)) {
          if (f.is_dir) continue;
          const qRes = await window.StreamixyHttp.request("https://www.febbox.com/console/video_quality_list", {
            method: "POST",
            body: new URLSearchParams({ fid: String(f.fid) }).toString(),
            timeoutMs: 7500,
            headers: {
              "Content-Type": "application/x-www-form-urlencoded",
              Cookie: `ui=${FEBBOX_UI_TOKEN}`,
              Referer: `https://www.febbox.com/share/${shareKey}`
            }
          });
          const qHtml = qRes?.body || "";
          for (const m of qHtml.matchAll(/https?:\/\/[^"'<>\s\\]+\.(?:mp4|m3u8|mkv)[^"'<>\s\\]*/gi)) {
            const q = U().extractQuality(m[0]) || U().extractQuality(f.file_name || "") || "HD";
            out.push({
              server: `FebBox • ${q} (${f.file_name || "Video"})`,
              url: m[0],
              quality: q,
              headers: { Referer: "https://www.febbox.com/", Cookie: `ui=${FEBBOX_UI_TOKEN}` }
            });
          }
        }
      } catch (_) {}
      return out;
    }
  };
})();
