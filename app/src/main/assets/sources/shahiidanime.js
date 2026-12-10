(function () {
  const HOSTS = ["https://shahiid-anime.net", "https://shahiid-anime.org"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="18" fill="none" stroke="#f59e0b" stroke-width="3.5"/><path d="M26 24v16l14-8-14-8z" fill="#f59e0b"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "episodes", title: "أحدث الحلقات", path: "/episodes/" },
    { id: "series", title: "مسلسلات الأنمي", path: "/series/" },
    { id: "dubbed", title: "أنمي مدبلج", path: "/seriesDubbed/" },
    { id: "anime", title: "قائمة الأنمي", path: "/anime/" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchSa(pathOrUrl, { method = "GET", body = null, headers = {}, timeoutMs = 9000 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, { method, body, timeoutMs, headers: { Referer: `${host}/`, ...headers } });
        if (res && res.ok && res.body) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: res.body, baseUrl: activeHost, url: res.url || target };
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ Shahiid Anime");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll(".one-poster, .anime-card, article.post, .movies-list .movie-item");
    const items = [];
    const seen = new Set();
    for (const card of cards) {
      const a = card.tagName === "A" ? card : card.querySelector("a[href]");
      const href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      if (!href || seen.has(href)) continue;
      seen.add(href);

      const img = card.querySelector("img");
      const title = U().cleanText(card.querySelector("h2, h3, .title, .name")?.textContent || img?.getAttribute("alt") || a?.getAttribute("title") || "");
      if (!title) continue;
      const poster = U().cleanPoster(img?.getAttribute("data-src") || img?.getAttribute("src"), baseUrl);
      const year = U().extractYear(title, card.textContent || "");
      items.push({
        id: href,
        sourceId: "shahiidanime",
        type: "series",
        title,
        year,
        url: href,
        poster,
        rating: "",
        quality: "HD",
        genre: "أنمي",
        story: ""
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.shahiidanime = {
    id: "shahiidanime",
    name: "شهيد أنمي • Shahiid Anime",
    shortName: "شهيد أنمي",
    logo: LOGO_SVG,
    desc: "أنمي مترجم ومدبلج مع سيرفرات المشاهدة والتحميل.",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
      const path = section?.path || "/episodes/";
      const target = page > 1 ? `${path.replace(/\/$/, "")}/page/${page}/` : path;
      const res = await fetchSa(target);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = encodeURIComponent(String(query || "").trim());
      const res = await fetchSa(`/?s=${q}`);
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async getDetails(item) {
      const url = typeof item === "string" ? item : item?.url;
      if (!url) return null;
      const res = await fetchSa(url);
      const doc = U().parseHtml(res.html);
      const title = U().cleanText(doc.querySelector("h1, .title")?.textContent || item?.title || "");
      const year = item?.year || U().extractYear(title, doc.body?.textContent || "");
      const poster = U().cleanPoster(doc.querySelector(".poster img, .anime-poster img, img")?.getAttribute("src") || item?.poster, res.baseUrl);
      const story = U().cleanText(doc.querySelector(".story, .description, p")?.textContent || doc.querySelector('meta[name="description"]')?.getAttribute("content") || "");

      const episodes = [];
      const seenEp = new Set();
      for (const a of doc.querySelectorAll("a[href*='/episodes/'], .episodes-list a[href]")) {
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
      const res = await fetchSa(targetUrl);
      const doc = U().parseHtml(res.html);

      const tasks = [];
      for (const btn of doc.querySelectorAll("a.buttosn[data-serv], [data-serv][data-post]")) {
        const serv = btn.getAttribute("data-serv");
        const sid = btn.getAttribute("data-server-id") || "";
        const post = btn.getAttribute("data-post");
        const label = U().cleanText(btn.textContent || "") || "شهيد أنمي";
        if (serv && post) {
          tasks.push((async () => {
            try {
              const ajaxUrl = `${res.baseUrl}/wp-admin/admin-ajax.php?action=codecanal_ajax_request&post=${encodeURIComponent(post)}&server_id=${encodeURIComponent(sid)}&serv=${encodeURIComponent(serv)}`;
              const aRes = await fetchSa(ajaxUrl, { headers: { Referer: targetUrl } });
              const m = aRes.html.match(/src=['"]([^'"]+)['"]/i) || aRes.html.match(/https?:\/\/[^"'<>\s]+/i);
              if (!m) return [];
              const embed = U().absUrl(m[1] || m[0], res.baseUrl);
              return await U().withTimeout(U().resolveEmbedUrl(embed, targetUrl, label, "HD"), 6500, [{ server: label, url: embed, quality: "HD", headers: { Referer: targetUrl } }]);
            } catch (_) {
              return [];
            }
          })());
        }
      }

      for (const a of doc.querySelectorAll("a[href*='?download='], .download a[href]")) {
        const dlUrl = U().absUrl(a.getAttribute("href") || "", res.baseUrl);
        if (!dlUrl) continue;
        tasks.push((async () => {
          try {
            const dRes = await fetchSa(dlUrl, { headers: { Referer: targetUrl } });
            const dDoc = U().parseHtml(dRes.html);
            const list = [];
            for (const link of dDoc.querySelectorAll("a[href]")) {
              const h = U().absUrl(link.getAttribute("href") || "", dRes.baseUrl);
              const t = U().cleanText(link.textContent || "");
              if (/mega|mediafire|drive|mp4|mkv|uqload|ok\.ru|mixdrop|vid/i.test(h)) {
                list.push({ server: `تحميل • ${t || "مباشر"}`, url: h, quality: U().extractQuality(t) || "تحميل", isDownload: true, headers: { Referer: dlUrl } });
              }
            }
            return list;
          } catch (_) {
            return [];
          }
        })());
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
