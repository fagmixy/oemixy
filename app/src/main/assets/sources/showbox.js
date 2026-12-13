(function () {
  const DEFAULT_HOSTS = ["https://www.showbox.media", "https://showbox.media"];
  const FEBBOX_HOSTS = ["https://www.febbox.com", "https://febbox.com"];
  const DEFAULT_FEBBOX_TOKEN =
    "eyJ0eXAiOiJKV1QiLCJhbGciOiJIUzI1NiJ9.eyJpYXQiOjE3OTY1MDgwODYsIm5iZiI6MTc5NjUwODA4NiwiZXhwIjoxODI3NjEyMTA2LCJkYXRhIjp7InVpZCI6NTYxNzYzLCJ0b2tlbiI6IjY0NzlhNWI2ZmY4NzcxZjU2MTc5Y2M3ODRmODIxYjU0In19.-hseuaePXNENEhZX2EfUwvILeOG6Etf1Tx1uHnppF7k";

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="14" fill="#141821" stroke="#eab308" stroke-width="2"/><rect x="14" y="16" width="36" height="32" rx="6" fill="#eab308" fill-opacity="0.14" stroke="#facc15" stroke-width="3"/><path d="M27 24v16l13-8-13-8z" fill="#facc15"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية • الرائج", path: "/" },
    { id: "movies", title: "جميع الأفلام • Movies", path: "/movie" },
    { id: "tv", title: "جميع المسلسلات • TV Shows", path: "/tv" },
    { id: "top-movies", title: "أعلى الأفلام تقييماً", path: "/movie?sort=rating" },
    { id: "top-tv", title: "أعلى المسلسلات مشاهدة", path: "/tv?sort=views" }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = DEFAULT_HOSTS[0];

  function getFebToken() {
    const custom = U()?.getSourceToken?.("showbox", "");
    if (custom) return String(custom).trim();
    try {
      if (window.AndroidBridge && typeof window.AndroidBridge.getDefaultSourceToken === "function") {
        const nativeTok = window.AndroidBridge.getDefaultSourceToken("showbox");
        if (nativeTok) return String(nativeTok).trim();
      }
    } catch (_) {}
    return DEFAULT_FEBBOX_TOKEN.trim();
  }

  function getHosts() {
    return U()?.resolveSourceHosts?.("showbox", DEFAULT_HOSTS) || DEFAULT_HOSTS;
  }

  function seedFebCookie() {
    try {
      const token = getFebToken();
      if (window.AndroidBridge && typeof window.AndroidBridge.setSiteCookie === "function") {
        for (const h of FEBBOX_HOSTS) {
          window.AndroidBridge.setSiteCookie(h, `ui=${token}`);
        }
      }
    } catch (_) {}
  }

  async function fetchSb(pathOrUrl, { forceWebView = false, timeoutMs = 13000, minLength = 500, headers = {} } = {}) {
    seedFebCookie();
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
          headers: { Referer: `${host}/`, ...headers }
        });
        const body = res?.body || "";
        const isCf = /cf-chl|just a moment|challenges\.cloudflare/i.test(body);
        if (res && res.ok && !isCf && body.length >= minLength) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
        if (!forceWebView && (res?.status === 403 || res?.status === 503 || isCf || (res?.ok && body.length < minLength))) {
          const wv = await http.request(target, {
            useWebView: true,
            timeoutMs: 24000,
            headers: { Referer: `${host}/`, ...headers }
          });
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

  function extractSbId(url, html = "") {
    const u = String(url || "");
    const m = u.match(/\/(?:movie|tv|detail)\/[^/]*?-(\d+)(?:[/?#]|$)/i)
      || u.match(/\/(?:movie|tv|detail)\/(\d+)(?:[/?#]|$)/i)
      || u.match(/[?&]id=(\d+)/i)
      || String(html || "").match(/data-id=['"](\d+)['"]/i)
      || String(html || "").match(/share_link\?id=(\d+)/i);
    return m ? m[1] : "";
  }

  async function resolveFebShareKey(sbId, sbType) {
    if (!sbId) return "";
    const hostList = [activeHost, ...getHosts().filter((h) => h !== activeHost)];
    for (const host of hostList) {
      const apiUrl = `${host}/index/share_link?id=${encodeURIComponent(sbId)}&type=${sbType}`;
      try {
        const res = await window.OEMixyHttp.request(apiUrl, {
          timeoutMs: 9500,
          headers: {
            Accept: "application/json, text/plain, */*",
            "X-Requested-With": "XMLHttpRequest",
            Referer: `${host}/`
          }
        });
        const txt = String(res?.body || "").trim();
        if (txt && !/cf-chl|just a moment/i.test(txt)) {
          const cleanTxt = txt.replace(/\\\//g, "/");
          const km = cleanTxt.match(/\/share\/([A-Za-z0-9_-]+)/);
          if (km) return km[1];
        }
        // Retry with WebView if CF blocked share_link
        const wvRes = await window.OEMixyHttp.request(apiUrl, {
          useWebView: true,
          timeoutMs: 18000,
          headers: { Referer: `${host}/` }
        });
        const wvTxt = String(wvRes?.body || "").replace(/\\\//g, "/");
        const wkm = wvTxt.match(/\/share\/([A-Za-z0-9_-]+)/);
        if (wkm) return wkm[1];
      } catch (_) {}
    }
    return "";
  }

  async function febShareList(shareKey, parentId = 0) {
    const token = getFebToken();
    for (const febHost of FEBBOX_HOSTS) {
      try {
        const qs = `share_key=${encodeURIComponent(shareKey)}&pwd=${parentId ? `&parent_id=${encodeURIComponent(parentId)}` : ""}`;
        const res = await window.OEMixyHttp.request(`${febHost}/file/file_share_list?${qs}`, {
          timeoutMs: 10000,
          headers: {
            Accept: "application/json, text/plain, */*",
            "X-Requested-With": "XMLHttpRequest",
            Cookie: `ui=${token}`,
            Referer: `${febHost}/share/${shareKey}`
          }
        });
        if (res?.body && res.body.trim().startsWith("{")) {
          const json = JSON.parse(res.body);
          if (Array.isArray(json?.data?.file_list)) {
            return { files: json.data.file_list, febHost };
          }
        }
      } catch (_) {}
    }
    return { files: [], febHost: FEBBOX_HOSTS[0] };
  }

  async function collectPlayableFebFiles(shareKey, startParentId = 0, depth = 0) {
    const { files, febHost } = await febShareList(shareKey, startParentId);
    const videoFiles = [];
    for (const f of files) {
      const isDir = Number(f?.is_dir) === 1 || f?.is_dir === true;
      if (!isDir) {
        const nm = String(f?.file_name || "").toLowerCase();
        if (!/\.(srt|ass|vtt|txt|nfo|jpg|png)$/i.test(nm)) {
          videoFiles.push({ ...f, febHost });
        }
      } else if (depth < 2 && f?.fid) {
        const nested = await collectPlayableFebFiles(shareKey, f.fid, depth + 1);
        videoFiles.push(...nested);
      }
    }
    return videoFiles;
  }

  function extractFebUrls(rawBody, febHost) {
    const cleaned = String(rawBody || "")
      .replace(/\\\//g, "/")
      .replace(/\\u0026/g, "&")
      .replace(/&amp;/g, "&");
    const found = [];
    const seen = new Set();
    const push = (u, qHint = "") => {
      if (!u || !/^https?:\/\//i.test(u) || seen.has(u)) return;
      if (/\/(?:logo|favicon|thumb|avatar)\./i.test(u)) return;
      seen.add(u);
      found.push({ url: u, quality: U().extractQuality(qHint || u) || "HD" });
    };

    for (const m of cleaned.matchAll(/data-url=["'](https?:\/\/[^"']+)["'](?:[^>]*data-quality=["']([^"']+)["'])?/gi)) {
      push(m[1], m[2] || "");
    }
    for (const m of cleaned.matchAll(/https?:\/\/[^"'<>\s\\]+\.(?:m3u8|mp4|mkv)(?:\?[^"'<>\s\\]*)?/gi)) {
      push(m[0], "");
    }
    for (const m of cleaned.matchAll(/["']url["']\s*:\s*["'](https?:\/\/[^"']+)["']/gi)) {
      push(m[1], "");
    }
    return found;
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

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.showbox = {
    id: "showbox",
    name: "شو بوكس • ShowBox",
    shortName: "ShowBox",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
    usesToken: true,
    tokenLabel: "FebBox UI Token (Cookie ui=...)",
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

      const sbId = extractSbId(url, res.html);
      const sbType = item?.type === "series" || /\/tv\//i.test(url) ? 2 : 1;
      const shareKey = await resolveFebShareKey(sbId, sbType);

      const episodes = [];
      if (shareKey && sbType === 2) {
        const { files } = await febShareList(shareKey, 0);
        for (const f of files) {
          const isDir = Number(f.is_dir) === 1 || f.is_dir === true;
          if (isDir) {
            const sub = await febShareList(shareKey, f.fid);
            for (const sf of sub.files) {
              episodes.push({
                number: episodes.length + 1,
                title: `${f.file_name} • ${sf.file_name || `حلقة ${episodes.length + 1}`}`,
                shareKey,
                fid: sf.fid,
                isDir: Number(sf.is_dir) === 1,
                url: `https://www.febbox.com/share/${shareKey}?fid=${sf.fid}`,
                poster,
                story,
                year
              });
            }
          } else {
            episodes.push({
              number: episodes.length + 1,
              title: f.file_name || `حلقة ${episodes.length + 1}`,
              shareKey,
              fid: f.fid,
              isDir: false,
              url: `https://www.febbox.com/share/${shareKey}?fid=${f.fid}`,
              poster,
              story,
              year
            });
          }
        }
      }

      return { ...item, sbId, sbType, shareKey, title: title || item?.title, year, poster, story: story || "لا تتوفر قصة إضافية.", episodes };
    },

    async getStreams(item) {
      seedFebCookie();
      const token = getFebToken();
      let shareKey = item?.shareKey || "";
      if (!shareKey && item?.url) {
        const km = String(item.url).match(/\/share\/([A-Za-z0-9_-]+)/);
        if (km) {
          shareKey = km[1];
        } else {
          const sbId = item?.sbId || extractSbId(item.url);
          const sbType = item?.sbType || (/\/tv\//i.test(item.url) ? 2 : 1);
          shareKey = await resolveFebShareKey(sbId, sbType);
        }
      }

      const out = [];
      const seen = new Set();
      if (!shareKey) return out;

      let targetFiles = [];
      if (item?.fid && !item?.isDir) {
        targetFiles = [{ fid: item.fid, file_name: item.title || "Episode", febHost: FEBBOX_HOSTS[0] }];
      } else {
        targetFiles = await collectPlayableFebFiles(shareKey, item?.fid || 0, 0);
      }

      for (const f of targetFiles.slice(0, 8)) {
        const febHost = f.febHost || FEBBOX_HOSTS[0];
        if (f.download_url && /^https?:\/\//i.test(f.download_url) && !seen.has(f.download_url)) {
          seen.add(f.download_url);
          const q = U().extractQuality(f.file_name || "") || "HD";
          out.push({
            server: `FebBox تحميل • ${q} (${f.file_name || "Video"})`,
            url: f.download_url,
            quality: q,
            isDownload: true,
            headers: { Referer: `${febHost}/`, Cookie: `ui=${token}` }
          });
        }

        try {
          const qRes = await window.OEMixyHttp.request(`${febHost}/console/video_quality_list`, {
            method: "POST",
            body: new URLSearchParams({ fid: String(f.fid) }).toString(),
            timeoutMs: 9000,
            headers: {
              Accept: "application/json, text/html, */*",
              "Content-Type": "application/x-www-form-urlencoded",
              "X-Requested-With": "XMLHttpRequest",
              Origin: febHost,
              Cookie: `ui=${token}`,
              Referer: `${febHost}/share/${shareKey}`
            }
          });
          for (const st of extractFebUrls(qRes?.body || "", febHost)) {
            if (seen.has(st.url)) continue;
            seen.add(st.url);
            out.push({
              server: `FebBox • ${st.quality} (${f.file_name || "Video"})`,
              url: st.url,
              quality: st.quality,
              headers: { Referer: `${febHost}/`, Cookie: `ui=${token}` }
            });
          }
        } catch (_) {}

        if (!out.length) {
          try {
            const pRes = await window.OEMixyHttp.request(`${febHost}/file/player?fid=${encodeURIComponent(f.fid)}&share_key=${encodeURIComponent(shareKey)}`, {
              timeoutMs: 9500,
              headers: {
                Cookie: `ui=${token}`,
                Referer: `${febHost}/share/${shareKey}`
              }
            });
            for (const st of extractFebUrls(pRes?.body || "", febHost)) {
              if (seen.has(st.url)) continue;
              seen.add(st.url);
              out.push({
                server: `FebBox Player • ${st.quality}`,
                url: st.url,
                quality: st.quality,
                headers: { Referer: `${febHost}/`, Cookie: `ui=${token}` }
              });
            }
          } catch (_) {}
        }
      }
      return out;
    }
  };
})();
