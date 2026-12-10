(function () {
  const HOSTS = ["https://themoviebox.xyz", "https://h5-api.aoneroom.com", "https://moviebox.ng"];
  const LOGO_SVG = `<svg viewBox="0 0 64 64" width="38" height="38"><rect width="64" height="64" rx="12" fill="#131922"/><rect x="14" y="16" width="36" height="32" rx="7" fill="none" stroke="#38bdf8" stroke-width="3.5"/><path d="M27 24v16l13-8-13-8z" fill="#38bdf8"/></svg>`;

  const DEFAULT_SECTIONS = [
    { id: "home", title: "الرئيسية • الرائج الآن", path: "/wefeed-h5-bff/web/home", channelId: 0 },
    { id: "movies", title: "أفلام عالمية", path: "/wefeed-h5-bff/web/subject/trending", subjectType: 1 },
    { id: "series", title: "مسلسلات عالمية", path: "/wefeed-h5-bff/web/subject/trending", subjectType: 2 },
    { id: "anime", title: "أنمي", path: "/wefeed-h5-bff/web/subject/trending", subjectType: 0, keyword: "anime" }
  ];

  const U = () => window.StreamixyUtils;
  let activeHost = HOSTS[0];

  async function apiReq(pathOrUrl, { method = "GET", body = null, timeoutMs = 10000 } = {}) {
    const target = /^https?:\/\//i.test(pathOrUrl) ? pathOrUrl : `${activeHost}${pathOrUrl}`;
    const res = await window.StreamixyHttp.request(target, {
      method,
      body: body ? (typeof body === "string" ? body : JSON.stringify(body)) : undefined,
      timeoutMs,
      headers: {
        Accept: "application/json, text/plain, */*",
        "Content-Type": "application/json",
        Origin: activeHost,
        Referer: `${activeHost}/`
      }
    });
    if (!res || !res.body) throw new Error("تعذر الاتصال بـ MovieBox");
    try {
      return JSON.parse(res.body);
    } catch (_) {
      return { raw: res.body };
    }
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

  window.StreamixySources = window.StreamixySources || {};
  window.StreamixySources.themoviebox = {
    id: "themoviebox",
    name: "موفي بوكس • TheMovieBox",
    shortName: "MovieBox",
    logo: LOGO_SVG,
    desc: "أفلام ومسلسلات أجنبية ونتفليكس مع ترجمة عربية • HD",

    async getSections() {
      return DEFAULT_SECTIONS;
    },

    async getItems(section, page = 1) {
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
        return items;
      }

      if (section?.keyword) {
        const j = await apiReq("/wefeed-h5-bff/web/subject/search", {
          method: "POST",
          body: { keyword: section.keyword, page, perPage: 24, subjectType: section.subjectType || 0 }
        });
        return (j?.data?.items || []).map(mapSubject).filter(Boolean);
      }

      const j = await apiReq("/wefeed-h5-bff/web/subject/search", {
        method: "POST",
        body: { keyword: "", page, perPage: 24, subjectType: section?.subjectType || 1 }
      });
      const list = (j?.data?.items || []).map(mapSubject).filter(Boolean);
      if (list.length) return list;

      const tr = await apiReq(`/wefeed-h5-bff/web/subject/trending?page=${page - 1}&perPage=24`);
      return (tr?.data?.subjectList || []).map(mapSubject).filter(Boolean);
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

      const [playRes, dlRes] = await Promise.allSettled([
        apiReq(`/wefeed-h5-bff/web/subject/play?subjectId=${encodeURIComponent(subjectId)}&se=${se}&ep=${ep}&detail_path=${encodeURIComponent(detailPath)}`),
        apiReq(`/wefeed-h5-bff/web/subject/download?subjectId=${encodeURIComponent(subjectId)}&se=${se}&ep=${ep}&detail_path=${encodeURIComponent(detailPath)}`)
      ]);

      const streams = [];
      const seen = new Set();
      const pushList = (arr, isDownload = false) => {
        if (!Array.isArray(arr)) return;
        for (const s of arr) {
          const u = s?.url;
          if (!u || seen.has(u)) continue;
          seen.add(u);
          const q = s?.resolution ? `${s.resolution}p` : "HD";
          streams.push({
            server: isDownload ? `MovieBox تحميل • ${q}` : `MovieBox • ${q}`,
            url: u,
            quality: q,
            isDownload,
            headers: { Referer: `${activeHost}/` }
          });
        }
      };

      if (playRes.status === "fulfilled") pushList(playRes.value?.data?.streams, false);
      if (dlRes.status === "fulfilled") pushList(dlRes.value?.data?.downloads, true);
      return streams;
    }
  };
})();
