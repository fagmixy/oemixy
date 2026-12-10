(function () {
  const TOKEN = "a9d0fd11-10c24618-893b21d1-6ff4edc0%3D1796925943219";
  const RAW_TOKEN = decodeURIComponent(TOKEN);
  const API_HOSTS = ["https://www.linkbox.to", "https://api.linkbox.to", "https://www.linkbox.cloud"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><path d="M22 26l10-6 10 6v12l-10 6-10-6V26z" fill="none" stroke="#3b82f6" stroke-width="3.5"/><circle cx="32" cy="32" r="4" fill="#3b82f6"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "my-files", title: "ملفاتي • My Files", path: "my_files", dirId: 0 },
    { id: "popular", title: "الأكثر مشاهدة • فيديو", path: "search", kw: "movie" },
    { id: "series", title: "مسلسلات", path: "search", kw: "series" },
    { id: "anime", title: "أنمي", path: "search", kw: "anime" },
    { id: "arabic", title: "محتوى عربي", path: "search", kw: "arabic" }
  ];

  const U = () => window.StreamixyUtils;

  async function apiGet(endpoint, params = {}) {
    const http = window.StreamixyHttp;
    const qs = new URLSearchParams({ token: RAW_TOKEN, platform: "web", lan: "en", ...params }).toString();
    for (const host of API_HOSTS) {
      try {
        const res = await http.request(`${host}${endpoint}?${qs}`, {
          timeoutMs: 9000,
          headers: {
            Accept: "application/json, text/plain, */*",
            Referer: "https://www.linkbox.cloud/",
            Cookie: `token=${TOKEN}`
          }
        });
        if (res && res.ok && res.body && res.body.trim().startsWith("{")) {
          const json = JSON.parse(res.body);
          if (json) return json;
        }
      } catch (_) {}
    }
    return null;
  }

  function mapEntry(f) {
    if (!f) return null;
    const isFolder = f.type === "dir" || Number(f.isDir) === 1;
    const id = f.itemId || f.id || f.dirId || f.shareToken || "";
    const title = U().cleanText(f.name || f.title || "ملف LinkBox");
    if (!title) return null;
    const poster = f.cover || f.snapshot || "";
    const url = f.url || f.player_url || (isFolder ? `linkbox://dir/${id}` : `https://www.linkbox.cloud/f/${id}`);
    return {
      id: String(id || url),
      itemId: String(f.itemId || f.id || ""),
      dirId: f.dirId !== undefined ? f.dirId : id,
      isFolder,
      sourceId: "linkbox",
      type: isFolder ? "series" : "movie",
      title,
      year: U().extractYear(title, ""),
      url,
      streamUrl: f.url || f.player_url || "",
      poster,
      rating: "",
      quality: isFolder ? "مجلد" : (U().extractQuality(title) || "HD"),
      genre: isFolder ? "مجلد LinkBox" : "فيديو LinkBox",
      story: f.size ? `الحجم: ${(Number(f.size) / (1024 * 1024)).toFixed(1)} MB` : ""
    };
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.linkbox = {
    id: "linkbox",
    name: "لينك بوكس • LinkBox",
    shortName: "LinkBox",
    logo: LOGO_SVG,
    desc: "سحابة LinkBox • تصفح ملفاتك والبحث ومشاهدة الفيديو مباشرة.",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      if (section?.path === "my_files") {
        const res = await apiGet("/api/file/my_file_list/web", { pid: section.dirId || 0, pageNo: page, pageSize: 50, sortField: "name", sortAsc: 1 });
        const list = res?.data?.list || [];
        if (list.length) return list.map(mapEntry).filter(Boolean);
      }
      return await this.search(section?.kw || "4k", page);
    },

    async search(query, page = 1) {
      const q = String(query || "").trim();
      const endpoints = ["/api/open/search_file", "/api/file/search", "/api/open/resource/search"];
      for (const ep of endpoints) {
        const res = await apiGet(ep, { name: q, keyword: q, pageNo: page, pageSize: 35, type: "video" });
        const list = res?.data?.list || res?.data?.records || [];
        if (Array.isArray(list) && list.length) {
          return list.map(mapEntry).filter(Boolean);
        }
      }
      const myRes = await apiGet("/api/file/my_file_list/web", { pid: 0, pageNo: 1, pageSize: 50, name: q });
      return (myRes?.data?.list || []).map(mapEntry).filter(Boolean);
    },

    async getDetails(item) {
      if (item?.isFolder) {
        const res = await apiGet("/api/file/my_file_list/web", { pid: item.dirId || item.id, pageNo: 1, pageSize: 80 });
        const files = (res?.data?.list || []).map(mapEntry).filter(Boolean);
        return { ...item, episodes: files.map((f, idx) => ({ ...f, number: idx + 1 })) };
      }
      return { ...item, episodes: [] };
    },

    async getStreams(item) {
      const out = [];
      if (item?.streamUrl && /^https?:\/\//i.test(item.streamUrl)) {
        out.push({
          server: `LinkBox مباشر • ${item.quality || "HD"}`,
          url: item.streamUrl,
          quality: item.quality || "HD",
          headers: { Referer: "https://www.linkbox.cloud/" }
        });
      }
      const id = item?.itemId || item?.id;
      if (id) {
        const res = await apiGet("/api/file/detail", { itemId: id });
        const d = res?.data?.itemInfo || res?.data || {};
        const directUrl = d.url || d.player_url || d.downloadUrl || "";
        if (directUrl && !out.some((s) => s.url === directUrl)) {
          out.push({
            server: "LinkBox Cloud HD",
            url: directUrl,
            quality: U().extractQuality(item?.title || "") || "HD",
            headers: { Referer: "https://www.linkbox.cloud/" }
          });
        }
        if (Array.isArray(d.resolutionList)) {
          for (const r of d.resolutionList) {
            if (r?.url && !out.some((s) => s.url === r.url)) {
              out.push({
                server: `LinkBox • ${r.resolution || "HD"}`,
                url: r.url,
                quality: String(r.resolution || "HD"),
                headers: { Referer: "https://www.linkbox.cloud/" }
              });
            }
          }
        }
      }
      return out;
    }
  };
})();
