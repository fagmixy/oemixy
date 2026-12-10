(function () {
  const HOSTS = ["https://beiinmatch.com", "https://www.beinmatch.fit", "https://beinmatch.fit"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><circle cx="32" cy="32" r="18" fill="none" stroke="#22c55e" stroke-width="3.5"/><path d="M26 23v18l16-9-16-9z" fill="#22c55e"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "live", title: "مباريات اليوم • البث المباشر", path: "/" },
    { id: "goals", title: "ملخصات وأهداف المباريات", path: "/bein/goals" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function fetchBm(pathOrUrl, { forceWebView = false, timeoutMs = 11000 } = {}) {
    const http = window.StreamixyHttp;
    const isAbs = /^https?:\/\//i.test(pathOrUrl);
    const hosts = isAbs ? [new URL(pathOrUrl).origin] : [activeHost, ...HOSTS.filter((h) => h !== activeHost)];
    let lastErr = null;
    for (const host of hosts) {
      const target = isAbs ? pathOrUrl : U().absUrl(pathOrUrl, host);
      try {
        const res = await http.request(target, { useWebView: forceWebView, timeoutMs, headers: { Referer: `${host}/` } });
        const body = res?.body || "";
        if (res && res.ok && body.length > 400 && !/AccessDenied|just a moment|cf-chl/i.test(body)) {
          try { activeHost = new URL(res.url || target).origin; } catch (_) { activeHost = host; }
          return { html: body, baseUrl: activeHost, url: res.url || target };
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ BeinMatch");
  }

  function parseCards(doc, baseUrl) {
    const cards = doc.querySelectorAll("div.card#cardMatch, .match-card, .card[onclick*='goToMatch'], a[href*='/bein/live/'], a[href*='/bein/goals/']");
    const items = [];
    const seen = new Set();

    for (const card of cards) {
      let href = "";
      const oc = card.getAttribute("onclick") || "";
      const gm = oc.match(/goToMatch\s*\(\s*['"]?([^'",)]+)['"]?\s*,\s*['"]([^'"]+)['"]/i);
      if (gm) {
        href = `${baseUrl}/bein/live/${encodeURIComponent(gm[1])}/1/${encodeURIComponent(gm[2])}`;
      } else {
        const a = card.tagName === "A" ? card : card.querySelector("a[href]");
        href = U().absUrl(a?.getAttribute("href") || "", baseUrl);
      }
      if (!href || seen.has(href)) continue;
      seen.add(href);

      const teams = Array.from(card.querySelectorAll(".team-name, .td-team, span, strong")).map((e) => U().cleanText(e.textContent)).filter(Boolean);
      const title = U().cleanText(card.querySelector("h3, h2, .match-title")?.textContent || (teams.length >= 2 ? `${teams[0]} × ${teams[1]}` : card.textContent || ""));
      if (!title) continue;

      const img = card.querySelector("img");
      const poster = U().cleanPoster(img?.getAttribute("src"), baseUrl);
      const timeStatus = U().cleanText(card.querySelector(".match-time, .status, .badge")?.textContent || "بث مباشر");

      items.push({
        id: href,
        sourceId: "beinmatch",
        type: "movie",
        title: title.slice(0, 90),
        year: "LIVE",
        url: href,
        poster,
        rating: timeStatus,
        quality: "LIVE HD",
        genre: "رياضة وبث مباشر",
        story: title
      });
    }
    return items;
  }

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.beinmatch = {
    id: "beinmatch",
    name: "بين ماتش • BeinMatch",
    shortName: "BeinMatch",
    logo: LOGO_SVG,
    desc: "بث مباشر للمباريات وأهداف اليوم بجودات متعددة.",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section) {
      const res = await fetchBm(section?.path || "/");
      return parseCards(U().parseHtml(res.html), res.baseUrl);
    },

    async search(query) {
      const q = String(query || "").trim().toLowerCase();
      const res = await fetchBm("/");
      const all = parseCards(U().parseHtml(res.html), res.baseUrl);
      return q ? all.filter((m) => m.title.toLowerCase().includes(q)) : all;
    },

    async getDetails(item) {
      return { ...item, episodes: [] };
    },

    async getStreams(item) {
      const targetUrl = typeof item === "string" ? item : item?.url;
      if (!targetUrl) return [];
      const res = await fetchBm(targetUrl, { forceWebView: true, timeoutMs: 15000 });
      const doc = U().parseHtml(res.html);

      const tasks = [];
      const seen = new Set();
      const add = (rawUrl, label) => {
        const u = U().absUrl(rawUrl, res.baseUrl);
        if (!u || seen.has(u) || u.includes("about:blank")) return;
        seen.add(u);
        tasks.push(U().withTimeout(U().resolveEmbedUrl(u, targetUrl, label, "LIVE"), 7000, [{ server: label, url: u, quality: "LIVE", headers: { Referer: targetUrl } }]));
      };

      for (const el of doc.querySelectorAll("iframe[src], video source[src], [data-src], a[onclick*='changeServer'], .servers a[href]")) {
        const u = el.getAttribute("src") || el.getAttribute("data-src") || el.getAttribute("href");
        if (u && !u.startsWith("#")) add(u, U().cleanText(el.textContent || "") || "بث مباشر");
      }
      for (const m of res.html.matchAll(/https?:\/\/[^"'<>\s\\]+\.(?:m3u8|mp4)[^"'<>\s\\]*/gi)) {
        add(m[0], "بث مباشر HLS");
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
