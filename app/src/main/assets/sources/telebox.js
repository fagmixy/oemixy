(function () {
  const DEFAULT_HOSTS = [
    "https://www.telebox.online",
    "https://telebox.online",
    "https://api.telebox.online",
    "https://www.linkbox.to",
    "https://api.linkbox.to",
    "https://www.linkbox.cloud"
  ];
  const DEFAULT_TOKEN = "f666a9d3-a373457a-8942e43-f16cd77a%3D1797102562459";

  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><defs><linearGradient id="tbG" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#06b6d4"/><stop offset="100%" stop-color="#2563eb"/></linearGradient></defs><rect width="64" height="64" rx="14" fill="#0d1726" stroke="url(#tbG)" stroke-width="2.5"/><path d="M19 23c0-2.8 2.2-5 5-5h16c2.8 0 5 2.2 5 5v18c0 2.8-2.2 5-5 5H24c-2.8 0-5-2.2-5-5V23z" fill="url(#tbG)" opacity="0.18"/><path d="M27 23l15 9-15 9V23z" fill="#38bdf8"/><circle cx="45" cy="19" r="3.5" fill="#22d3ee"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "my-channels", title: "قنواتي • My Channels", path: "my_channels" },
    { id: "my-files", title: "ملفاتي • My Files", path: "my_files", dirId: 0 },
    { id: "movies", title: "أفلام • Movies", path: "search", kw: "movie" },
    { id: "series", title: "مسلسلات • Series", path: "search", kw: "series" },
    { id: "anime", title: "أنمي • Anime", path: "search", kw: "anime" },
    { id: "arabic", title: "محتوى عربي • Arabic", path: "search", kw: "arabic" }
  ];

  const U = () => window.OEMixyUtils;

  function getToken() {
    const custom = U()?.getSourceToken?.("telebox", "");
    let nativeTok = "";
    try {
      if (!custom && window.AndroidBridge && typeof window.AndroidBridge.getDefaultSourceToken === "function") {
        nativeTok = window.AndroidBridge.getDefaultSourceToken("telebox") || "";
      }
    } catch (_) {}
    const raw = String(custom || nativeTok || DEFAULT_TOKEN).trim();
    const encoded = raw.includes("%3D") ? raw : encodeURIComponent(raw);
    let decoded = raw;
    try { decoded = decodeURIComponent(raw); } catch (_) {}
    return { encoded, decoded };
  }

  function getApiHosts() {
    const resolved = U()?.resolveSourceHosts?.("telebox", DEFAULT_HOSTS) || DEFAULT_HOSTS;
    return resolved;
  }

  function seedTeleboxCookie() {
    try {
      const { encoded } = getToken();
      if (window.AndroidBridge && typeof window.AndroidBridge.setSiteCookie === "function") {
        for (const h of getApiHosts()) {
          window.AndroidBridge.setSiteCookie(h, `token=${encoded}`);
        }
      }
    } catch (_) {}
  }

  function extractFidFromUrl(rawUrl) {
    const str = String(rawUrl || "").trim();
    if (!str) return "";
    // Try _i query param JSON (utm_content or dl -> fid=...)
    try {
      const u = new URL(str);
      const infoRaw = u.searchParams.get("_i");
      if (infoRaw) {
        const parsed = JSON.parse(infoRaw);
        if (parsed?.utm_content) return String(parsed.utm_content).trim();
        if (parsed?.dl) {
          const dlDecoded = decodeURIComponent(decodeURIComponent(parsed.dl));
          const fm = dlDecoded.match(/fid=([A-Za-z0-9_-]+)/i);
          if (fm) return fm[1];
        }
      }
      const fidQ = u.searchParams.get("fid") || u.searchParams.get("itemId") || u.searchParams.get("id");
      if (fidQ) return fidQ;
    } catch (_) {}

    // Try /f-detail/<base64> (e.g. ZnA2aThvMDAwZGE10 -> fp6i8o000da5)
    const fMatch = str.match(/\/f-detail\/([A-Za-z0-9+/_=-]+)/i);
    if (fMatch) {
      const seg = fMatch[1];
      for (const candidate of [seg, seg.slice(0, -1), seg.slice(0, -2)]) {
        if (candidate.length < 4) continue;
        try {
          const pad = candidate + "=".repeat((4 - (candidate.length % 4)) % 4);
          const dec = atob(pad).replace(/[^A-Za-z0-9_-]/g, "");
          if (dec.length >= 6) return dec;
        } catch (_) {}
      }
      return seg;
    }

    const sMatch = str.match(/\/(?:f|s)\/([A-Za-z0-9_-]+)/i);
    return sMatch ? sMatch[1] : "";
  }

  async function apiGet(endpoint, params = {}) {
    seedTeleboxCookie();
    const http = window.OEMixyHttp;
    const { encoded, decoded } = getToken();
    const qs = new URLSearchParams({ token: decoded, platform: "web", lan: "en", ...params }).toString();
    const hosts = getApiHosts();

    for (const host of hosts) {
      try {
        const res = await http.request(`${host}${endpoint}?${qs}`, {
          timeoutMs: 9000,
          headers: {
            Accept: "application/json, text/plain, */*",
            Origin: host,
            Referer: `${hosts[0]}/`,
            Cookie: `token=${encoded}`
          }
        });
        if (res && res.body && res.body.trim().startsWith("{")) {
          const json = JSON.parse(res.body);
          if (json && (json.status === 1 || json.code === 200 || json.code === 0 || json.data !== undefined)) {
            return json;
          }
        }
      } catch (_) {}
    }
    return null;
  }

  function mapEntry(f, fallbackHost = "https://www.telebox.online") {
    if (!f) return null;
    const isChannel = Boolean(f.channelId || f.channel_id || f.followId || f.shareToken);
    const isFolder = isChannel || f.type === "dir" || f.type === "sdir" || Number(f.isDir) === 1 || Number(f.is_dir) === 1;
    const itemId = String(f.itemId || f.fid || f.id || "");
    const dirId = f.dirId !== undefined ? f.dirId : (f.pid !== undefined ? f.pid : itemId);
    const channelId = String(f.channelId || f.channel_id || "");
    const shareToken = String(f.shareToken || f.share_token || f.surl || "");
    const title = U().cleanText(f.name || f.title || f.channelName || f.fileName || "TeleBox Item");
    if (!title) return null;

    const poster = U().cleanPoster(f.cover || f.snapshot || f.avatar || f.img || f.pic || "", fallbackHost);
    const directStream = f.url || f.player_url || f.m3u8Url || f.downloadUrl || "";
    const url = directStream || (
      isChannel && shareToken ? `${fallbackHost}/s/${shareToken}`
        : isFolder ? `telebox://dir/${channelId || dirId}`
        : `${fallbackHost}/f/${itemId}`
    );

    return {
      id: String(itemId || channelId || shareToken || url),
      itemId,
      dirId,
      channelId,
      shareToken,
      isFolder,
      isChannel,
      sourceId: "telebox",
      type: isFolder ? "series" : "movie",
      title,
      year: U().extractYear(title, ""),
      url,
      streamUrl: /^https?:\/\//i.test(directStream) && /\.(mp4|m3u8|mkv)/i.test(directStream) ? directStream : "",
      poster,
      rating: "",
      quality: isChannel ? "قناة" : (isFolder ? "مجلد" : (U().extractQuality(title) || "HD")),
      genre: isChannel ? "قناة TeleBox" : (isFolder ? "مجلد TeleBox" : "فيديو TeleBox"),
      story: f.size ? `الحجم: ${(Number(f.size) / (1024 * 1024)).toFixed(1)} MB` : (f.desc || "")
    };
  }

  function extractEntriesFromApiResponse(res) {
    if (!res?.data) return [];
    const d = res.data;
    const rawList = d.list || d.records || d.channelList || d.channels || d.shareList || d.items || (Array.isArray(d) ? d : []);
    if (!Array.isArray(rawList)) return [];
    return rawList.map((e) => mapEntry(e, getApiHosts()[0])).filter(Boolean);
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.telebox = {
    id: "telebox",
    name: "تيلي بوكس • TeleBox",
    shortName: "TeleBox",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
    usesToken: true,
    tokenLabel: "TeleBox Token",
    desc: "سحابة TeleBox • قنواتي، ملفاتي، البحث الشامل، ومشاهدة الروابط مباشرة.",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      if (section?.path === "my_channels") {
        const endpoints = [
          ["/api/channel/my_channel_list", { pageNo: page, pageSize: 50 }],
          ["/api/channel/follow_list", { pageNo: page, pageSize: 50 }],
          ["/api/user/channel_list", { pageNo: page, pageSize: 50 }],
          ["/api/share/my_share_list", { pageNo: page, pageSize: 50 }],
          ["/api/file/my_file_list/web", { pid: 0, pageNo: page, pageSize: 50, sortField: "name", sortAsc: 1 }]
        ];
        const settled = await Promise.allSettled(endpoints.map(([ep, p]) => apiGet(ep, p)));
        const out = [];
        const seen = new Set();
        for (const r of settled) {
          if (r.status !== "fulfilled" || !r.value) continue;
          for (const entry of extractEntriesFromApiResponse(r.value)) {
            if (!seen.has(entry.id)) {
              seen.add(entry.id);
              out.push(entry);
            }
          }
        }
        return out;
      }

      if (section?.path === "my_files") {
        const res = await apiGet("/api/file/my_file_list/web", {
          pid: section.dirId || 0,
          pageNo: page,
          pageSize: 50,
          sortField: "name",
          sortAsc: 1
        });
        const list = extractEntriesFromApiResponse(res);
        if (list.length) return list;
      }

      return await this.search(section?.kw || "movie", page);
    },

    async search(query, page = 1) {
      const q = String(query || "").trim();
      if (!q) return [];

      // Support pasting direct telebox.online/f-detail/... URL in Search
      if (/^https?:\/\//i.test(q) && /telebox|linkbox/i.test(q)) {
        const fid = extractFidFromUrl(q);
        if (fid) {
          return [{
            id: fid,
            itemId: fid,
            sourceId: "telebox",
            type: "movie",
            title: `TeleBox Video (${fid})`,
            year: "",
            url: q,
            poster: "",
            quality: "HD",
            genre: "TeleBox"
          }];
        }
      }

      const endpoints = [
        "/api/open/search_file",
        "/api/file/search",
        "/api/open/resource/search",
        "/api/search/file",
        "/api/search/resource"
      ];
      const out = [];
      const seen = new Set();

      const settled = await Promise.allSettled(
        endpoints.map((ep) => apiGet(ep, { name: q, keyword: q, keyWord: q, pageNo: page, pageSize: 35, type: "video" }))
      );
      for (const r of settled) {
        if (r.status !== "fulfilled" || !r.value) continue;
        for (const entry of extractEntriesFromApiResponse(r.value)) {
          if (!seen.has(entry.id)) {
            seen.add(entry.id);
            out.push(entry);
          }
        }
      }

      // Also search inside user's own files & channels
      const myRes = await apiGet("/api/file/my_file_list/web", { pid: 0, pageNo: 1, pageSize: 60, name: q });
      for (const entry of extractEntriesFromApiResponse(myRes)) {
        if (!seen.has(entry.id)) {
          seen.add(entry.id);
          out.push(entry);
        }
      }

      if (out.length) return out;

      // Web fallback on telebox.online
      try {
        const baseHost = getApiHosts()[0];
        const webRes = await window.OEMixyHttp.request(`${baseHost}/search?kw=${encodeURIComponent(q)}`, {
          useWebView: true,
          timeoutMs: 14000,
          headers: { Referer: `${baseHost}/` }
        });
        if (webRes?.body) {
          const doc = U().parseHtml(webRes.body);
          for (const a of doc.querySelectorAll("a[href*='/f-detail/'], a[href*='/s/'], a[href*='/f/']")) {
            const href = U().absUrl(a.getAttribute("href") || "", baseHost);
            const fid = extractFidFromUrl(href);
            const title = U().cleanText(a.textContent || a.getAttribute("title") || fid);
            if (!href || !title || seen.has(fid || href)) continue;
            seen.add(fid || href);
            out.push({
              id: fid || href,
              itemId: fid,
              sourceId: "telebox",
              type: /\/s\//.test(href) ? "series" : "movie",
              title,
              year: U().extractYear(title, ""),
              url: href,
              poster: "",
              quality: "HD",
              genre: "TeleBox"
            });
          }
        }
      } catch (_) {}

      return out;
    },

    async getDetails(item) {
      if (item?.isFolder || item?.isChannel) {
        const out = [];
        if (item.shareToken) {
          const sRes = await apiGet("/api/open/share_list", { shareToken: item.shareToken, pageNo: 1, pageSize: 80 });
          out.push(...extractEntriesFromApiResponse(sRes));
        }
        if (!out.length && item.channelId) {
          const cRes = await apiGet("/api/channel/file_list", { channelId: item.channelId, pageNo: 1, pageSize: 80 });
          out.push(...extractEntriesFromApiResponse(cRes));
        }
        if (!out.length) {
          const pid = item.dirId !== undefined ? item.dirId : item.id;
          const fRes = await apiGet("/api/file/my_file_list/web", { pid, pageNo: 1, pageSize: 80 });
          out.push(...extractEntriesFromApiResponse(fRes));
        }
        return { ...item, episodes: out.map((f, idx) => ({ ...f, number: idx + 1 })) };
      }
      return { ...item, episodes: [] };
    },

    async getStreams(item) {
      const out = [];
      const seen = new Set();
      const pushStream = (server, url, quality = "HD") => {
        const cleanUrl = String(url || "").trim();
        if (!cleanUrl || !/^https?:\/\//i.test(cleanUrl) || seen.has(cleanUrl)) return;
        seen.add(cleanUrl);
        out.push({
          server,
          url: cleanUrl,
          quality: U().extractQuality(quality) || String(quality || "HD"),
          headers: { Referer: `${getApiHosts()[0]}/` }
        });
      };

      if (item?.streamUrl) {
        pushStream(`TeleBox مباشر • ${item.quality || "HD"}`, item.streamUrl, item.quality || "HD");
      }

      const fid = item?.itemId || extractFidFromUrl(item?.url) || item?.id || "";
      if (fid) {
        const detailEndpoints = ["/api/file/detail", "/api/open/file/detail", "/api/file/play_info"];
        for (const ep of detailEndpoints) {
          const res = await apiGet(ep, { itemId: fid, fid });
          const d = res?.data?.itemInfo || res?.data?.fileInfo || res?.data || {};
          for (const direct of [d.url, d.player_url, d.m3u8Url, d.downloadUrl, d.streamUrl]) {
            if (direct) pushStream("TeleBox Cloud HD", direct, U().extractQuality(item?.title || "") || "HD");
          }
          const resArr = d.resolutionList || d.rList || d.urls || [];
          if (Array.isArray(resArr)) {
            for (const r of resArr) {
              if (r?.url) {
                const q = r.resolution || r.quality || r.name || "HD";
                pushStream(`TeleBox • ${q}`, r.url, String(q));
              }
            }
          }
          if (out.length) break;
        }
      }

      // Fallback: inspect f-detail page via WebView/HTTP if API returned nothing
      if (!out.length && item?.url && /^https?:\/\//i.test(item.url)) {
        try {
          const pageRes = await window.OEMixyHttp.request(item.url, {
            useWebView: true,
            timeoutMs: 15000,
            headers: { Referer: `${getApiHosts()[0]}/` }
          });
          const body = String(pageRes?.body || "").replace(/\\\//g, "/").replace(/\\u0026/g, "&");
          for (const m of body.matchAll(/https?:\/\/[^"'<>\s\\]+\.(?:m3u8|mp4|mkv)(?:\?[^"'<>\s\\]*)?/gi)) {
            pushStream("TeleBox Stream", m[0], U().extractQuality(m[0]) || "HD");
          }
        } catch (_) {}
      }

      return out;
    }
  };
})();
