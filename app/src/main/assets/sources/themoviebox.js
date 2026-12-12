(function () {
  const DEFAULT_HOSTS = [
    "https://h5-api.aoneroom.com",
    "https://moviebox.ng",
    "https://themoviebox.xyz",
    "https://moviebox.ph",
    "https://fmoviesunblocked.net"
  ];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><defs><linearGradient id="mbG" x1="0" y1="0" x2="1" y2="1"><stop offset="0%" stop-color="#38bdf8"/><stop offset="100%" stop-color="#0284c7"/></linearGradient></defs><rect width="64" height="64" rx="14" fill="#0e1726" stroke="url(#mbG)" stroke-width="2.5"/><rect x="14" y="17" width="36" height="30" rx="7" fill="url(#mbG)" fill-opacity="0.14" stroke="#38bdf8" stroke-width="3"/><path d="M27 24v16l13-8-13-8z" fill="#38bdf8"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "1. الرئيسية • الرائج الآن", path: "/wefeed-h5-bff/web/home", channelId: 0 },
    { id: "movies", title: "2. أفلام عالمية • Movies", path: "/wefeed-h5-bff/web/subject/search", subjectType: 1 },
    { id: "series", title: "3. مسلسلات عالمية • TV Shows", path: "/wefeed-h5-bff/web/subject/search", subjectType: 2 },
    { id: "arabic", title: "4. محتوى عربي • Arabic", path: "/wefeed-h5-bff/web/subject/search", subjectType: 0, keyword: "arabic" },
    { id: "anime", title: "5. أنمي وكرتون • Anime", path: "/wefeed-h5-bff/web/subject/search", subjectType: 0, keyword: "anime" },
    { id: "asian", title: "6. أفلام ومسلسلات آسيوية", path: "/wefeed-h5-bff/web/subject/search", subjectType: 0, keyword: "korean" },
    { id: "trending", title: "7. الأكثر مشاهدة وتقييماً", path: "/wefeed-h5-bff/web/subject/trending", subjectType: 0 }
  ];

  const U = () => window.OEMixyUtils;
  let activeHost = DEFAULT_HOSTS[0];

  function getHosts() {
    return U()?.resolveSourceHosts?.("themoviebox", DEFAULT_HOSTS) || DEFAULT_HOSTS;
  }

  async function apiReq(pathOrUrl, { method = "GET", body = null, timeoutMs = 10000 } = {}) {
    const hosts = /^https?:\/\//i.test(pathOrUrl)
      ? [new URL(pathOrUrl).origin]
      : [activeHost, ...getHosts().filter((h) => h !== activeHost)];

    let lastErr = null;
    for (const host of hosts) {
      const target = /^https?:\/\//i.test(pathOrUrl) ? pathOrUrl : `${host}${pathOrUrl}`;
      const hdrs = {
        Accept: "application/json, text/plain, */*",
        "Content-Type": "application/json",
        "Accept-Language": "ar,en-US;q=0.9,en;q=0.8",
        "X-Client-Info": JSON.stringify({ timezone: "Africa/Casablanca" }),
        Origin: host,
        Referer: `${host}/`
      };
      try {
        const res = await window.OEMixyHttp.request(target, {
          method,
          body: body ? (typeof body === "string" ? body : JSON.stringify(body)) : undefined,
          timeoutMs,
          headers: hdrs
        });
        const txt = String(res?.body || "").trim();
        if (txt.startsWith("{")) {
          const parsed = JSON.parse(txt);
          if (parsed && (parsed.data !== undefined || parsed.code === 0)) {
            activeHost = host;
            return parsed;
          }
        }
        if (method === "GET" && (res?.status === 403 || res?.status === 503 || /cf-chl|just a moment/i.test(txt))) {
          const wv = await window.OEMixyHttp.request(target, {
            useWebView: true,
            timeoutMs: 18000,
            headers: { Referer: `${host}/` }
          });
          const wTxt = String(wv?.body || "").trim();
          const jsonMatch = wTxt.match(/\{[\s\S]*\}/);
          if (jsonMatch) {
            const parsed = JSON.parse(jsonMatch[0]);
            if (parsed && parsed.data !== undefined) {
              activeHost = host;
              return parsed;
            }
          }
        }
      } catch (e) {
        lastErr = e;
      }
    }
    throw lastErr || new Error("تعذر الاتصال بـ MovieBox");
  }

  function mapSubject(s) {
    if (!s || !s.subjectId) return null;
    const isSeries = Number(s.subjectType) === 2;
    const year = U().extractYear(s.releaseDate || "", s.title || "");
    return {
      id: String(s.subjectId),
      subjectId: String(s.subjectId),
      detailPath: s.detailPath || "",
      subjectType: Number(s.subjectType || 1),
      sourceId: "themoviebox",
      type: isSeries ? "series" : "movie",
      title: U().cleanText(s.title || ""),
      year,
      url: `${activeHost}/detail/${s.detailPath || s.subjectId}?id=${s.subjectId}&type=/subject/detail`,
      poster: s.cover?.url || s.stills?.url || "",
      rating: s.imdbRatingValue ? `${s.imdbRatingValue} ★` : "",
      quality: "HD",
      genre: U().cleanText(s.genre || (isSeries ? "مسلسل" : "فيلم")),
      story: U().cleanText(s.description || "")
    };
  }

  window.OEMixySources = window.OEMixySources || {};
  window.OEMixySources.themoviebox = {
    id: "themoviebox",
    name: "موفي بوكس • TheMovieBox",
    shortName: "MovieBox",
    logo: LOGO_SVG,
    hosts: DEFAULT_HOSTS,
    desc: "أفلام ومسلسلات أجنبية ونتفليكس مع ترجمة عربية • HD",

    async getSections() {
      const out = [...DEFAULT_SECTIONS];
      const seenTitles = new Set(out.map((s) => s.title.toLowerCase()));
      try {
        const j = await apiReq("/wefeed-h5-bff/web/home", { timeoutMs: 8500 });
        const opList = j?.data?.operatingList || [];
        for (const op of opList) {
          const opTitle = U().cleanText(op?.title || "");
          const hasSubjects = Array.isArray(op?.subjects) && op.subjects.length > 0;
          if (!opTitle || !hasSubjects) continue;
          const lower = opTitle.toLowerCase();
          if (seenTitles.has(lower)) continue;
          seenTitles.add(lower);
          out.push({
            id: `op_${op.opId || out.length}`,
            title: opTitle,
            path: "/wefeed-h5-bff/web/home",
            opTitle
          });
          if (out.length >= 14) break;
        }
      } catch (_) {}
      return out;
    },

    async getItems(section, page = 1) {
      if (section?.opTitle) {
        const j = await apiReq("/wefeed-h5-bff/web/home");
        const opList = j?.data?.operatingList || [];
        const match = opList.find((op) => U().cleanText(op?.title || "") === section.opTitle);
        if (match && Array.isArray(match.subjects)) {
          return match.subjects.map(mapSubject).filter(Boolean);
        }
      }

      if (section?.id === "home") {
        const j = await apiReq("/wefeed-h5-bff/web/home");
        const opList = j?.data?.operatingList || [];
        const items = [];
        const seen = new Set();
        for (const op of opList) {
          for (const sub of (op.subjects || [])) {
            const mapped = mapSubject(sub);
            if (mapped && !seen.has(mapped.id)) {
              seen.add(mapped.id);
              items.push(mapped);
            }
          }
        }
        if (items.length) return items;
      }

      if (section?.id === "trending") {
        const tr = await apiReq(`/wefeed-h5-bff/web/subject/trending?page=${Math.max(0, page - 1)}&perPage=24`);
        const list = (tr?.data?.subjectList || tr?.data?.items || []).map(mapSubject).filter(Boolean);
        if (list.length) return list;
      }

      if (section?.keyword) {
        const j = await apiReq("/wefeed-h5-bff/web/subject/search", {
          method: "POST",
          body: { keyword: section.keyword, page, perPage: 24, subjectType: section.subjectType || 0 }
        });
        const list = (j?.data?.items || []).map(mapSubject).filter(Boolean);
        if (list.length) return list;
      }

      const j = await apiReq("/wefeed-h5-bff/web/subject/search", {
        method: "POST",
        body: { keyword: "", page, perPage: 24, subjectType: section?.subjectType || 1 }
      });
      const list = (j?.data?.items || []).map(mapSubject).filter(Boolean);
      if (list.length) return list;

      const tr = await apiReq(`/wefeed-h5-bff/web/subject/trending?page=${Math.max(0, page - 1)}&perPage=24`);
      return (tr?.data?.subjectList || tr?.data?.items || []).map(mapSubject).filter(Boolean);
    },

    async search(query) {
      const j = await apiReq("/wefeed-h5-bff/web/subject/search", {
        method: "POST",
        body: { keyword: String(query || "").trim(), page: 1, perPage: 28, subjectType: 0 }
      });
      return (j?.data?.items || []).map(mapSubject).filter(Boolean);
    },

    async getDetails(item) {
      const subjectId = item?.subjectId || (String(item?.url || "").match(/id=([^&]+)/)?.[1]);
      if (!subjectId) return item;
      const j = await apiReq(`/wefeed-h5-bff/web/subject/detail?subjectId=${encodeURIComponent(subjectId)}`);
      const sub = j?.data?.subject;
      const resData = j?.data?.resource;
      const year = item?.year || U().extractYear(sub?.releaseDate || "", sub?.title || "");
      const poster = sub?.cover?.url || item?.poster || "";
      const story = U().cleanText(sub?.description || item?.story || "");

      const episodes = [];
      if (Array.isArray(resData?.seasons)) {
        for (const sn of resData.seasons) {
          const sNum = sn.se || 1;
          const maxEp = Number(sn.maxEp || 0);
          for (let ep = 1; ep <= maxEp; ep++) {
            episodes.push({
              number: ep,
              season: sNum,
              episode: ep,
              subjectId,
              detailPath: sub?.detailPath || item?.detailPath || "",
              title: `S${String(sNum).padStart(2, "0")}E${String(ep).padStart(2, "0")}`,
              url: `${activeHost}/wefeed-h5-bff/web/subject/play?subjectId=${subjectId}&se=${sNum}&ep=${ep}`,
              poster,
              story,
              year
            });
          }
        }
      }

      return {
        ...item,
        subjectId,
        detailPath: sub?.detailPath || item?.detailPath || "",
        title: U().cleanText(sub?.title || item?.title || ""),
        year,
        poster,
        story: story || "لا تتوفر قصة إضافية.",
        genre: U().cleanText(sub?.genre || item?.genre || ""),
        episodes
      };
    },

    async getStreams(item) {
      const subjectId = item?.subjectId || (String(item?.url || "").match(/id=([^&]+)/)?.[1]);
      if (!subjectId) return [];
      const se = item?.season || 0;
      const ep = item?.episode || 0;
      const detailPath = item?.detailPath || "";

      const fetchPair = async (sVal, eVal) => {
        const qs = `subjectId=${encodeURIComponent(subjectId)}&se=${sVal}&ep=${eVal}${detailPath ? `&detail_path=${encodeURIComponent(detailPath)}` : ""}`;
        return Promise.allSettled([
          apiReq(`/wefeed-h5-bff/web/subject/play?${qs}`),
          apiReq(`/wefeed-h5-bff/web/subject/download?${qs}`)
        ]);
      };

      let [playRes, dlRes] = await fetchPair(se, ep);

      const streams = [];
      const seen = new Set();
      const subtitles = [];

      const collectCaps = (caps) => {
        if (!Array.isArray(caps)) return;
        for (const c of caps) {
          if (c?.url && /^https?:\/\//i.test(c.url)) {
            subtitles.push({
              lang: c.lan || c.lang || "en",
              label: c.lanName || c.label || c.lan || "Subtitle",
              url: c.url
            });
          }
        }
      };

      const pushList = (arr, isDownload = false) => {
        if (!Array.isArray(arr)) return;
        for (const s of arr) {
          const u = s?.url || s?.downloadUrl;
          if (!u || !/^https?:\/\//i.test(u) || seen.has(u)) continue;
          seen.add(u);
          const q = s?.resolution ? `${s.resolution}p` : (U().extractQuality(u) || "HD");
          streams.push({
            server: isDownload ? `MovieBox تحميل • ${q}` : `MovieBox • ${q}`,
            url: u,
            quality: q,
            isDownload,
            subtitles,
            headers: { Referer: `${activeHost}/` }
          });
        }
      };

      if (playRes.status === "fulfilled") {
        collectCaps(playRes.value?.data?.captions || playRes.value?.data?.subtitles);
        pushList(playRes.value?.data?.streams, false);
        pushList(playRes.value?.data?.hls, false);
      }
      if (dlRes.status === "fulfilled") {
        collectCaps(dlRes.value?.data?.captions);
        pushList(dlRes.value?.data?.downloads, true);
        pushList(dlRes.value?.data?.list, true);
      }

      if (!streams.length && se === 0 && ep === 0) {
        [playRes, dlRes] = await fetchPair(1, 1);
        if (playRes.status === "fulfilled") {
          collectCaps(playRes.value?.data?.captions || playRes.value?.data?.subtitles);
          pushList(playRes.value?.data?.streams, false);
          pushList(playRes.value?.data?.hls, false);
        }
        if (dlRes.status === "fulfilled") {
          pushList(dlRes.value?.data?.downloads, true);
          pushList(dlRes.value?.data?.list, true);
        }
      }

      return streams;
    }
  };
})();
