(() => {
  const state = {
    view: "search",
    sources: [],
    settings: { sources: [], search_size_per_source: 5, close_action: "ask", theme: "dark" },
    searchTracks: [],
    searchSourceFilter: "ALL",
    importPlatform: "",
    playlistTracks: [],
    playlistMeta: null,
    favorites: [],
    collections: [],
    activeCollectionId: null,
    downloads: [],
    history: [],
    queue: [],
    queueIndex: -1,
    currentTrack: null,
    playMode: "loop", // loop | single | shuffle
    parsedLyrics: [],
    activeLyricIdx: -1,
    isSeeking: false,
    downloadingIds: new Set(),
    activeSearchES: null,
    cloudConfig: {
      apps_script_url: "",
      secret_token: "",
      last_sync_at: 0,
      last_sync_summary: "",
    },
    cloudStats: { favorites_count: 0, collections_count: 0 },
  };

  const audio = document.getElementById("audioPlayer");
  audio.volume = 0.85;

  const $ = (id) => document.getElementById(id);
  const esc = (s) =>
    String(s ?? "")
      .replace(/&/g, "&amp;")
      .replace(/</g, "&lt;")
      .replace(/>/g, "&gt;")
      .replace(/"/g, "&quot;");

  function toast(msg, type = "info") {
    const el = document.createElement("div");
    el.className = `toast ${type}`;
    el.textContent = msg;
    $("toastContainer").appendChild(el);
    setTimeout(() => {
      el.style.opacity = "0";
      el.style.transform = "translateY(-6px)";
      el.style.transition = "all 0.25s ease";
      setTimeout(() => el.remove(), 260);
    }, 2800);
  }

  function formatTime(sec) {
    if (!Number.isFinite(sec) || sec < 0) return "00:00";
    const m = Math.floor(sec / 60);
    const s = Math.floor(sec % 60);
    return `${String(m).padStart(2, "0")}:${String(s).padStart(2, "0")}`;
  }

  let _favIdSetRef = null;
  let _favIdSet = new Set();
  function isLiked(trackId) {
    if (_favIdSetRef !== state.favorites) {
      _favIdSetRef = state.favorites;
      _favIdSet = new Set(state.favorites.map((t) => t.id));
    }
    return _favIdSet.has(trackId);
  }

  async function api(url, opts = {}) {
    const resp = await fetch(url, opts);
    if (!resp.ok) {
      let detail = `HTTP ${resp.status}`;
      try {
        const j = await resp.json();
        detail = j.detail || j.message || detail;
      } catch {}
      throw new Error(detail);
    }
    return resp.json();
  }

  // Modal helpers
  function openModal(title, bodyHtml, onReady) {
    $("modalTitle").textContent = title;
    $("modalBody").innerHTML = bodyHtml;
    $("modalBackdrop").classList.add("open");
    if (onReady) onReady($("modalBody"));
  }

  function closeModal() {
    $("modalBackdrop").classList.remove("open");
  }

  $("modalCloseBtn").addEventListener("click", closeModal);
  $("modalBackdrop").addEventListener("click", (e) => {
    if (e.target === $("modalBackdrop")) closeModal();
  });

  // Navigation with directional silky spring page transitions
  const VIEW_ORDER = ["search", "playlist", "favorites", "collection", "downloads", "history", "cloud", "sources"];

  function switchView(viewName, colId = null) {
    const prevView = state.view;
    const prevIdx = VIEW_ORDER.indexOf(prevView);
    const nextIdx = VIEW_ORDER.indexOf(viewName);
    const dirClass = nextIdx >= prevIdx ? "view-enter-down" : "view-enter-up";

    state.view = viewName;
    if (viewName === "collection" && colId) {
      state.activeCollectionId = colId;
    } else if (viewName !== "collection") {
      state.activeCollectionId = null;
    }

    document.querySelectorAll(".nav-item[data-view]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.view === viewName);
    });
    document.querySelectorAll(".nav-item[data-col-id]").forEach((btn) => {
      btn.classList.toggle(
        "active",
        viewName === "collection" && btn.dataset.colId === state.activeCollectionId
      );
    });
    document.querySelectorAll(".view").forEach((v) => {
      const isTarget = v.id === `view-${viewName}`;
      v.classList.remove("view-enter-down", "view-enter-up");
      v.classList.toggle("active", isTarget);
      if (isTarget) {
        // Force reflow so switching between collections or re-entering always plays the transition
        void v.offsetWidth;
        v.classList.add(dirClass);
      }
    });

    const scrollEl = document.querySelector(".content-scroll");
    if (scrollEl) scrollEl.scrollTo({ top: 0, behavior: "smooth" });

    if (viewName === "favorites") loadFavorites();
    if (viewName === "downloads") loadDownloads();
    if (viewName === "history") loadHistory();
    if (viewName === "sources") renderSourcesGrid();
    if (viewName === "cloud") loadCloudConfig();
    if (viewName === "collection") renderActiveCollection();
  }

  document.querySelectorAll(".nav-item[data-view]").forEach((btn) => {
    btn.addEventListener("click", () => switchView(btn.dataset.view));
  });

  // Theme Management (dark / light / ocean / aesthetic)
  const THEME_LABELS = {
    dark: { short: "黑夜", full: "黑夜模式" },
    light: { short: "白天", full: "白天模式" },
    ocean: { short: "海浪", full: "海浪风格" },
    aesthetic: { short: "唯美", full: "唯美风格" },
  };

  function updateAmbientForTheme(mode) {
    if (mode === "ocean" || mode === "aesthetic") {
      // Keep the dedicated Ocean / Aesthetic backdrop clean and pure
      $("ambientBg").style.backgroundImage = "";
      return;
    }
    if (state.currentTrack && state.currentTrack.cover_url) {
      $("ambientBg").style.backgroundImage =
        mode === "light"
          ? `linear-gradient(rgba(243,245,250,0.82), rgba(243,245,250,0.9)), url("${state.currentTrack.cover_url}")`
          : `linear-gradient(rgba(8,9,13,0.78), rgba(8,9,13,0.9)), url("${state.currentTrack.cover_url}")`;
    } else {
      $("ambientBg").style.backgroundImage = "";
    }
  }

  function applyTheme(theme, persist = false) {
    const mode = THEME_LABELS[theme] ? theme : "dark";
    document.documentElement.dataset.theme = mode;
    try {
      localStorage.setItem("musicdl_theme", mode);
    } catch {}
    if ($("themeTriggerLabel")) {
      $("themeTriggerLabel").textContent = THEME_LABELS[mode].short;
    }
    if ($("themeSelect")) {
      $("themeSelect").value = mode;
    }
    document.querySelectorAll("[data-theme-choice]").forEach((btn) => {
      btn.classList.toggle("active", btn.dataset.themeChoice === mode);
    });
    updateAmbientForTheme(mode);
    if (persist) {
      state.settings.theme = mode;
      api("/api/settings", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ theme: mode }),
      }).catch(() => {});
    }
  }

  function toggleThemeDropdown(force) {
    const wrap = $("themeMenuWrap");
    if (!wrap) return;
    const open = force !== undefined ? force : !wrap.classList.contains("open");
    wrap.classList.toggle("open", open);
  }

  // Apply cached theme immediately before init completes
  try {
    const cachedTheme = localStorage.getItem("musicdl_theme");
    if (THEME_LABELS[cachedTheme]) applyTheme(cachedTheme, false);
  } catch {}

  if ($("themeMenuBtn")) {
    $("themeMenuBtn").addEventListener("click", (e) => {
      e.stopPropagation();
      toggleThemeDropdown();
    });
  }

  document.querySelectorAll("[data-theme-choice]").forEach((btn) => {
    btn.addEventListener("click", (e) => {
      e.stopPropagation();
      const choice = btn.dataset.themeChoice;
      applyTheme(choice, true);
      toggleThemeDropdown(false);
      toast(`已切换为${THEME_LABELS[choice].full}`);
    });
  });

  document.addEventListener("click", (e) => {
    const wrap = $("themeMenuWrap");
    if (wrap && !wrap.contains(e.target)) toggleThemeDropdown(false);
  });

  // Init
  async function init() {
    try {
      const [srcData, favData, dlData, colData] = await Promise.all([
        api("/api/sources"),
        api("/api/favorites"),
        api("/api/downloads"),
        api("/api/collections"),
      ]);
      state.sources = srcData.sources || [];
      state.settings = srcData.settings || state.settings;
      applyTheme(state.settings.theme || "dark", false);
      state.favorites = favData.tracks || [];
      state.downloads = dlData.tracks || [];
      state.collections = colData.collections || [];
      updateBadges();
      renderCollectionNav();
      renderSourcesGrid();
    } catch (err) {
      toast(`初始化失败: ${err.message}`, "error");
    }
  }

  function updateBadges() {
    $("favCount").textContent = state.favorites.length;
    $("dlCount").textContent = state.downloads.length;
    $("activeSourcesText").textContent = state.settings.sources.length;
    $("queueBadge").textContent = state.queue.length;
    $("queueCountText").textContent = `${state.queue.length} 首歌曲`;
  }

  // Collections Sidebar & CRUD
  function renderCollectionNav() {
    const list = $("collectionNavList");
    if (!state.collections.length) {
      list.innerHTML = `<div class="collection-empty-tip">点击 + 创建或导入歌单</div>`;
      return;
    }
    list.innerHTML = state.collections
      .map((c) => {
        const active = state.view === "collection" && state.activeCollectionId === c.id;
        return `
          <button class="nav-item ${active ? "active" : ""}" data-col-id="${esc(c.id)}">
            <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"/></svg>
            <span>${esc(c.name)}</span>
            <span class="nav-badge">${(c.tracks || []).length}</span>
          </button>
        `;
      })
      .join("");

    list.querySelectorAll(".nav-item[data-col-id]").forEach((btn) => {
      btn.addEventListener("click", () => switchView("collection", btn.dataset.colId));
    });
  }

  function renderActiveCollection() {
    const col = state.collections.find((c) => c.id === state.activeCollectionId);
    if (!col) {
      switchView("search");
      return;
    }
    $("collectionDetailTitle").textContent = col.name;
    const tag = $("collectionSourceTag");
    if (col.source_platform) {
      tag.textContent = `导入自 ${col.source_platform}`;
      tag.classList.remove("hidden");
    } else {
      tag.classList.add("hidden");
    }
    const tracks = col.tracks || [];
    $("collectionDetailMeta").textContent = `${tracks.length} 首歌曲`;
    renderTrackList($("collectionTrackList"), tracks, {
      mode: "collection",
      collectionId: col.id,
      emptyText: "收藏夹还是空的，在任意歌曲行点击文件夹图标即可添加",
    });
  }

  function promptCreateCollection(initialTracks = [], defaultName = "", sourcePlatform = "", sourceUrl = "") {
    openModal(
      initialTracks.length ? "保存为本地收藏夹" : "新建收藏夹",
      `
        <form id="createColForm">
          <input type="text" class="modal-input" id="colNameInput" placeholder="输入收藏夹名称，例如：深夜循环" value="${esc(defaultName)}" required />
          <div class="modal-actions">
            <button type="button" class="btn-ghost" id="cancelColBtn">取消</button>
            <button type="submit" class="btn-solid">${initialTracks.length ? `保存 (${initialTracks.length} 首)` : "创建"}</button>
          </div>
        </form>
      `,
      (body) => {
        const input = body.querySelector("#colNameInput");
        setTimeout(() => {
          input.focus();
          input.select();
        }, 60);
        body.querySelector("#cancelColBtn").addEventListener("click", closeModal);
        body.querySelector("#createColForm").addEventListener("submit", async (e) => {
          e.preventDefault();
          const name = input.value.trim();
          if (!name) return;
          try {
            const data = await api("/api/collections", {
              method: "POST",
              headers: { "Content-Type": "application/json" },
              body: JSON.stringify({
                name,
                source_platform: sourcePlatform,
                source_url: sourceUrl,
                tracks: initialTracks,
              }),
            });
            state.collections = data.collections || [];
            renderCollectionNav();
            closeModal();
            toast(`已创建收藏夹「${name}」`, "success");
            if (data.collection) switchView("collection", data.collection.id);
          } catch (err) {
            toast(`创建失败: ${err.message}`, "error");
          }
        });
      }
    );
  }

  $("newCollectionBtn").addEventListener("click", () => promptCreateCollection());

  $("renameCollectionBtn").addEventListener("click", () => {
    const col = state.collections.find((c) => c.id === state.activeCollectionId);
    if (!col) return;
    openModal(
      "重命名收藏夹",
      `
        <form id="renameColForm">
          <input type="text" class="modal-input" id="renameColInput" value="${esc(col.name)}" required />
          <div class="modal-actions">
            <button type="button" class="btn-ghost" id="cancelRenameBtn">取消</button>
            <button type="submit" class="btn-solid">确认</button>
          </div>
        </form>
      `,
      (body) => {
        const input = body.querySelector("#renameColInput");
        setTimeout(() => {
          input.focus();
          input.select();
        }, 60);
        body.querySelector("#cancelRenameBtn").addEventListener("click", closeModal);
        body.querySelector("#renameColForm").addEventListener("submit", async (e) => {
          e.preventDefault();
          const name = input.value.trim();
          if (!name) return;
          const data = await api(`/api/collections/${encodeURIComponent(col.id)}`, {
            method: "PATCH",
            headers: { "Content-Type": "application/json" },
            body: JSON.stringify({ name }),
          });
          state.collections = data.collections || [];
          renderCollectionNav();
          renderActiveCollection();
          closeModal();
          toast("已重命名", "success");
        });
      }
    );
  });

  $("deleteCollectionBtn").addEventListener("click", async () => {
    const col = state.collections.find((c) => c.id === state.activeCollectionId);
    if (!col) return;
    const data = await api(`/api/collections/${encodeURIComponent(col.id)}`, {
      method: "DELETE",
    });
    state.collections = data.collections || [];
    renderCollectionNav();
    switchView("search");
    toast(`已删除收藏夹「${col.name}」`);
  });

  $("playAllCollectionBtn").addEventListener("click", () => {
    const col = state.collections.find((c) => c.id === state.activeCollectionId);
    if (col && col.tracks && col.tracks.length) playFromList(col.tracks, 0);
  });

  function promptAddToCollection(track) {
    const itemsHtml = state.collections.length
      ? state.collections
          .map(
            (c) => `
              <button type="button" class="pick-item" data-pick-id="${esc(c.id)}">
                <span>${esc(c.name)}</span>
                <span>${(c.tracks || []).length} 首</span>
              </button>
            `
          )
          .join("")
      : `<div class="collection-empty-tip" style="padding:12px 0">暂无收藏夹，点击下方新建一个</div>`;

    openModal(
      `收藏《${track.song_name}》到...`,
      `
        <div class="pick-list">${itemsHtml}</div>
        <div class="modal-actions">
          <button type="button" class="btn-ghost" id="quickNewColBtn">+ 新建收藏夹</button>
        </div>
      `,
      (body) => {
        body.querySelectorAll("[data-pick-id]").forEach((btn) => {
          btn.addEventListener("click", async () => {
            const colId = btn.dataset.pickId;
            try {
              const data = await api(`/api/collections/${encodeURIComponent(colId)}/tracks`, {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ track }),
              });
              state.collections = data.collections || [];
              renderCollectionNav();
              closeModal();
              toast(`已添加到「${data.collection.name}」`, "success");
            } catch (err) {
              toast(`添加失败: ${err.message}`, "error");
            }
          });
        });
        body.querySelector("#quickNewColBtn").addEventListener("click", () => {
          closeModal();
          setTimeout(() => promptCreateCollection([track]), 180);
        });
      }
    );
  }

  async function removeTrackFromCollection(colId, trackId) {
    const data = await api(
      `/api/collections/${encodeURIComponent(colId)}/tracks/${encodeURIComponent(trackId)}`,
      { method: "DELETE" }
    );
    state.collections = data.collections || [];
    renderCollectionNav();
    renderActiveCollection();
    toast("已移出收藏夹");
  }

  // Track Table Renderer
  function renderTrackList(container, tracks, options = {}) {
    const { mode = "default", collectionId = null, emptyText = "暂无歌曲" } = options;
    if (!tracks || !tracks.length) {
      container.innerHTML = `<div class="empty-state">${esc(emptyText)}</div>`;
      return;
    }

    container.innerHTML = tracks
      .map((t, idx) => {
        const playing = state.currentTrack && state.currentTrack.id === t.id;
        const liked = isLiked(t.id);
        const downloading = state.downloadingIds.has(t.id);
        const coverHtml = t.cover_url
          ? `<img src="${esc(t.cover_url)}" loading="lazy" onerror="this.style.display='none'" />`
          : `♪`;
        const idxHtml = playing
          ? `<div class="eq-bars"><span></span><span></span><span></span></div>`
          : `${idx + 1}`;

        let trailingBtn = "";
        if (mode === "downloads") {
          trailingBtn = `
            <button class="op-btn" data-act="delete" title="删除本地文件">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9"><polyline points="3 6 5 6 21 6"/><path d="M19 6v14a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V6m3 0V4a2 2 0 0 1 2-2h4a2 2 0 0 1 2 2v2"/></svg>
            </button>`;
        } else if (mode === "collection") {
          trailingBtn = `
            <button class="op-btn" data-act="remove-col" title="移出收藏夹">
              <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9"><line x1="18" y1="6" x2="6" y2="18"/><line x1="6" y1="6" x2="18" y2="18"/></svg>
            </button>`;
        } else {
          trailingBtn = `
            <button class="op-btn" data-act="download" title="${downloading ? "下载中..." : "下载到本地"}">
              ${
                downloading
                  ? `<div class="spinner" style="width:13px;height:13px;border-width:2px"></div>`
                  : `<svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9"><path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4"/><polyline points="7 10 12 15 17 10"/><line x1="12" y1="15" x2="12" y2="3"/></svg>`
              }
            </button>`;
        }

        return `
          <div class="track-row ${playing ? "playing" : ""}" data-idx="${idx}" data-track-id="${esc(t.id)}">
            <div class="track-idx">${idxHtml}</div>
            <div class="track-thumb">${coverHtml}</div>
            <div class="track-main">
              <div class="track-name-line">
                <span>${esc(t.song_name)}</span>
                ${t.is_lossless ? `<span class="sq-tag">SQ</span>` : ""}
              </div>
              <div class="track-subline">
                <span>${esc((t.ext || "mp3").toUpperCase())}</span>
                ${t.is_downloaded ? `<span class="dl-tag">· 已下载</span>` : ""}
                ${t.has_lyric ? `<span>· 歌词</span>` : ""}
              </div>
            </div>
            <div class="track-cell">${esc(t.singers)}</div>
            <div class="track-cell track-album-col">${esc(t.album || "-")}</div>
            <div><span class="src-pill">${esc(t.source_badge || t.source_label || t.source)}</span></div>
            <div class="track-dur">${esc(t.duration || "--:--")}</div>
            <div class="track-ops">
              <button class="op-btn ${liked ? "liked" : ""}" data-act="like" title="喜欢">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9"><path d="M19 14c1.49-1.46 3-3.21 3-5.5A5.5 5.5 0 0 0 16.5 3c-1.76 0-3 .5-4.5 2-1.5-1.5-2.74-2-4.5-2A5.5 5.5 0 0 0 2 8.5c0 2.3 1.5 4.05 3 5.5l7 7Z"/></svg>
              </button>
              <button class="op-btn" data-act="collect" title="添加到收藏夹">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9"><path d="M22 19a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h5l2 3h9a2 2 0 0 1 2 2z"/><line x1="12" y1="11" x2="12" y2="17"/><line x1="9" y1="14" x2="15" y2="14"/></svg>
              </button>
              <button class="op-btn" data-act="queue" title="加入播放队列">
                <svg viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.9"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg>
              </button>
              ${trailingBtn}
            </div>
          </div>
        `;
      })
      .join("");

    container.querySelectorAll(".track-row").forEach((row) => {
      const idx = Number(row.dataset.idx);
      const track = tracks[idx];
      row.addEventListener("click", (e) => {
        const actBtn = e.target.closest("[data-act]");
        if (actBtn) {
          e.stopPropagation();
          const act = actBtn.dataset.act;
          if (act === "like") toggleFavorite(track);
          if (act === "collect") promptAddToCollection(track);
          if (act === "queue") addToQueue(track);
          if (act === "download") downloadTrack(track);
          if (act === "delete") deleteDownload(track.id);
          if (act === "remove-col" && collectionId) removeTrackFromCollection(collectionId, track.id);
          return;
        }
        playFromList(tracks, idx);
      });
    });
  }

  // Progressive SSE Search — shows first results in ~2s
  function performSearch(keyword) {
    const q = keyword.trim();
    if (!q) return;

    if (state.activeSearchES) {
      state.activeSearchES.close();
      state.activeSearchES = null;
    }

    switchView("search");
    $("searchInput").value = q;
    $("searchEmptyHero").classList.add("hidden");
    $("searchLoading").classList.remove("hidden");
    $("searchResultsHeader").classList.remove("hidden");
    $("searchResultsTitle").textContent = `“${q}”`;
    $("searchResultsMeta").textContent = "正在极速检索各平台音源...";
    $("sourceFilterPills").innerHTML = "";
    $("searchTrackList").innerHTML = "";
    state.searchTracks = [];
    state.searchSourceFilter = "ALL";

    let completedSources = 0;
    let totalSources = 0;

    const es = new EventSource(`/api/search/stream?q=${encodeURIComponent(q)}`);
    state.activeSearchES = es;

    es.onmessage = (evt) => {
      if (state.activeSearchES !== es) return;
      let ev;
      try {
        ev = JSON.parse(evt.data);
      } catch {
        return;
      }

      if (ev.type === "start") {
        totalSources = (ev.sources || []).length;
        $("searchResultsMeta").textContent = `正在并行检索 ${totalSources} 个音源...`;
      } else if (ev.type === "batch") {
        completedSources++;
        if (ev.tracks && ev.tracks.length) {
          state.searchTracks.push(...ev.tracks);
          state.searchTracks.sort((a, b) => {
            const sa = (a.is_lossless ? 1000 : 0) + (a.file_size_bytes >= 8000000 ? 400 : 0) + (a.duration_s >= 150 ? 120 : 0);
            const sb = (b.is_lossless ? 1000 : 0) + (b.file_size_bytes >= 8000000 ? 400 : 0) + (b.duration_s >= 150 ? 120 : 0);
            return sb - sa;
          });
          $("searchLoading").classList.add("hidden");
          renderSourceFilterPills();
          renderFilteredSearchTracks();
        }
        $("searchResultsMeta").textContent = `已找到 ${state.searchTracks.length} 首 · 已完成 ${completedSources}/${totalSources} 个平台`;
      } else if (ev.type === "source_error") {
        completedSources++;
        $("searchResultsMeta").textContent = `已找到 ${state.searchTracks.length} 首 · 已完成 ${completedSources}/${totalSources} 个平台`;
      } else if (ev.type === "done") {
        $("searchLoading").classList.add("hidden");
        $("searchResultsMeta").textContent = `共找到 ${state.searchTracks.length} 首曲目 · ${(ev.elapsed_ms / 1000).toFixed(2)}s`;
        if (!state.searchTracks.length) renderFilteredSearchTracks();
        es.close();
        if (state.activeSearchES === es) state.activeSearchES = null;
      } else if (ev.type === "error") {
        $("searchLoading").classList.add("hidden");
        toast(`搜索失败: ${ev.error || "未知错误"}`, "error");
        es.close();
        if (state.activeSearchES === es) state.activeSearchES = null;
      }
    };

    es.onerror = () => {
      if (state.activeSearchES !== es) return;
      es.close();
      state.activeSearchES = null;
      $("searchLoading").classList.add("hidden");
      if (!state.searchTracks.length) {
        $("searchResultsMeta").textContent = "检索已结束";
        renderFilteredSearchTracks();
      }
    };
  }

  function renderSourceFilterPills() {
    const counts = {};
    state.searchTracks.forEach((t) => {
      const k = t.source_label || t.source;
      counts[k] = (counts[k] || 0) + 1;
    });
    const keys = Object.keys(counts);
    const el = $("sourceFilterPills");
    el.innerHTML = [
      `<button class="filter-pill ${state.searchSourceFilter === "ALL" ? "active" : ""}" data-src="ALL">全部 ${state.searchTracks.length}</button>`,
      ...keys.map(
        (k) =>
          `<button class="filter-pill ${state.searchSourceFilter === k ? "active" : ""}" data-src="${esc(k)}">${esc(k)} ${counts[k]}</button>`
      ),
    ].join("");
    el.querySelectorAll(".filter-pill").forEach((btn) => {
      btn.addEventListener("click", () => {
        state.searchSourceFilter = btn.dataset.src;
        renderSourceFilterPills();
        renderFilteredSearchTracks();
      });
    });
  }

  function getFilteredSearchTracks() {
    if (state.searchSourceFilter === "ALL") return state.searchTracks;
    return state.searchTracks.filter((t) => (t.source_label || t.source) === state.searchSourceFilter);
  }

  function renderFilteredSearchTracks() {
    renderTrackList($("searchTrackList"), getFilteredSearchTracks(), {
      emptyText: "未找到匹配曲目，可尝试更换关键词或在音源设置中开启更多平台",
    });
  }

  $("searchForm").addEventListener("submit", (e) => {
    e.preventDefault();
    performSearch($("searchInput").value);
  });

  document.querySelectorAll(".suggest-pill").forEach((btn) => {
    btn.addEventListener("click", () => performSearch(btn.dataset.query));
  });

  $("playAllSearchBtn").addEventListener("click", () => {
    const list = getFilteredSearchTracks();
    if (list.length) playFromList(list, 0);
  });

  // Import Playlist
  document.querySelectorAll("#importPlatformTabs .platform-tab").forEach((tab) => {
    tab.addEventListener("click", () => {
      state.importPlatform = tab.dataset.platform;
      document.querySelectorAll("#importPlatformTabs .platform-tab").forEach((t) => {
        t.classList.toggle("active", t === tab);
      });
    });
  });

  $("playlistForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const url = $("playlistInput").value.trim();
    if (!url) return;
    $("playlistLoading").classList.remove("hidden");
    $("playlistResultHeader").classList.add("hidden");
    $("playlistTrackList").innerHTML = "";
    try {
      const data = await api("/api/playlist/parse", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ url, platform: state.importPlatform || null }),
      });
      $("playlistLoading").classList.add("hidden");
      if (data.error && (!data.tracks || !data.tracks.length)) {
        toast(data.error, "error");
        return;
      }
      state.playlistTracks = data.tracks || [];
      state.playlistMeta = data;
      $("playlistResultHeader").classList.remove("hidden");
      $("playlistResultTitle").textContent = `已解析 ${state.playlistTracks.length} 首歌曲`;
      $("playlistResultSub").textContent = data.source_label ? `来源平台：${data.source_label}` : "";
      renderTrackList($("playlistTrackList"), state.playlistTracks);
    } catch (err) {
      $("playlistLoading").classList.add("hidden");
      toast(`解析失败: ${err.message}`, "error");
    }
  });

  $("savePlaylistAsColBtn").addEventListener("click", () => {
    if (!state.playlistTracks.length) return;
    const meta = state.playlistMeta || {};
    promptCreateCollection(
      state.playlistTracks,
      meta.suggested_name || "导入歌单",
      meta.source_label || "",
      meta.url || ""
    );
  });

  $("playAllPlaylistBtn").addEventListener("click", () => {
    if (state.playlistTracks.length) playFromList(state.playlistTracks, 0);
  });

  // Favorites / Downloads / History
  async function loadFavorites() {
    const data = await api("/api/favorites");
    state.favorites = data.tracks || [];
    updateBadges();
    $("favoritesMeta").textContent = `${state.favorites.length} 首歌曲`;
    renderTrackList($("favoritesTrackList"), state.favorites, {
      emptyText: "还没有喜欢的歌曲，点击心形图标即可收藏",
    });
  }

  async function toggleFavorite(track) {
    try {
      const data = await api("/api/favorites/toggle", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ track }),
      });
      state.favorites = data.favorites || [];
      updateBadges();
      updatePlayerLikeState();
      updatePlayingRowHighlight();
      toast(data.liked ? `已喜欢《${track.song_name}》` : "已取消喜欢", "success");
    } catch (err) {
      toast(`操作失败: ${err.message}`, "error");
    }
  }

  $("playAllFavBtn").addEventListener("click", () => {
    if (state.favorites.length) playFromList(state.favorites, 0);
  });

  async function loadDownloads() {
    const data = await api("/api/downloads");
    state.downloads = data.tracks || [];
    updateBadges();
    $("downloadsMeta").textContent = `${state.downloads.length} 首本地曲目 · ${data.downloads_dir}`;
    renderTrackList($("downloadsTrackList"), state.downloads, {
      mode: "downloads",
      emptyText: "暂无本地下载的歌曲",
    });
  }

  async function downloadTrack(track) {
    if (state.downloadingIds.has(track.id)) return;
    state.downloadingIds.add(track.id);
    updatePlayingRowHighlight();
    toast(`正在下载《${track.song_name}》...`);
    try {
      const data = await api(`/api/download/${encodeURIComponent(track.id)}`, {
        method: "POST",
      });
      toast(`《${track.song_name}》已保存到本地 (${data.file_size || "完成"})`, "success");
      track.is_downloaded = true;
      await loadDownloads();
    } catch (err) {
      toast(err.message, "error");
    } finally {
      state.downloadingIds.delete(track.id);
      updatePlayingRowHighlight();
    }
  }

  async function deleteDownload(trackId) {
    const data = await api(`/api/downloads/${encodeURIComponent(trackId)}`, {
      method: "DELETE",
    });
    state.downloads = data.tracks || [];
    updateBadges();
    loadDownloads();
    toast("已删除本地文件");
  }

  $("openFolderBtn").addEventListener("click", () => {
    api("/api/downloads/open-folder", { method: "POST" }).catch((err) =>
      toast(`无法打开目录: ${err.message}`, "error")
    );
  });

  $("playAllDlBtn").addEventListener("click", () => {
    if (state.downloads.length) playFromList(state.downloads, 0);
  });

  async function loadHistory() {
    const data = await api("/api/history");
    state.history = data.tracks || [];
    renderTrackList($("historyTrackList"), state.history, {
      emptyText: "暂无播放记录",
    });
  }

  $("clearHistoryBtn").addEventListener("click", async () => {
    await api("/api/history", { method: "DELETE" });
    state.history = [];
    loadHistory();
    toast("已清空最近播放");
  });

  // Sources & Preferences Settings
  function renderSourcesGrid() {
    $("searchLimitSelect").value = String(state.settings.search_size_per_source || 5);
    if ($("closeActionSelect")) {
      $("closeActionSelect").value = state.settings.close_action || "ask";
    }
    if ($("themeSelect")) {
      $("themeSelect").value = state.settings.theme || "dark";
    }
    const selectedSet = new Set(state.settings.sources || []);
    const grid = $("sourcesGrid");
    grid.innerHTML = state.sources
      .map((s) => {
        const checked = selectedSet.has(s.id);
        return `
          <label class="source-card ${checked ? "selected" : ""}">
            <input type="checkbox" value="${esc(s.id)}" ${checked ? "checked" : ""} />
            <div>
              <div class="source-card-title">${esc(s.label)}</div>
              <div class="source-card-group">${esc(s.group)}</div>
            </div>
          </label>
        `;
      })
      .join("");
    grid.querySelectorAll(".source-card input").forEach((cb) => {
      cb.addEventListener("change", () => {
        cb.closest(".source-card").classList.toggle("selected", cb.checked);
      });
    });
  }

  $("saveSourcesBtn").addEventListener("click", async () => {
    const chosen = Array.from($("sourcesGrid").querySelectorAll("input:checked")).map((i) => i.value);
    if (!chosen.length) {
      toast("请至少保留一个音源", "error");
      return;
    }
    const limit = Number($("searchLimitSelect").value) || 5;
    const closeAction = $("closeActionSelect") ? $("closeActionSelect").value : state.settings.close_action || "ask";
    const theme = $("themeSelect") ? $("themeSelect").value : state.settings.theme || "dark";
    const data = await api("/api/settings", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        sources: chosen,
        search_size_per_source: limit,
        close_action: closeAction,
        theme,
      }),
    });
    state.settings = data.settings;
    applyTheme(theme, false);
    updateBadges();
    toast(`已保存偏好设置 (${chosen.length} 个音源)`, "success");
  });

  // Google Drive Cloud Sync
  let cloudScriptTemplate = "";

  function formatSyncTime(ts) {
    if (!ts) return "尚未同步";
    const d = new Date(Number(ts) * 1000);
    if (Number.isNaN(d.getTime())) return "尚未同步";
    const p = (n) => String(n).padStart(2, "0");
    return `${d.getFullYear()}-${p(d.getMonth() + 1)}-${p(d.getDate())} ${p(d.getHours())}:${p(d.getMinutes())}`;
  }

  function renderCloudMeta() {
    const sub = $("cloudSubtitle");
    if (!sub) return;
    const favCount = state.cloudStats.favorites_count ?? state.favorites.length;
    const colCount = state.cloudStats.collections_count ?? state.collections.length;
    const lastText = formatSyncTime(state.cloudConfig.last_sync_at);
    const summary = state.cloudConfig.last_sync_summary
      ? ` · ${state.cloudConfig.last_sync_summary}`
      : "";
    sub.textContent = `本地 ${favCount} 首喜欢 · ${colCount} 个收藏夹 · 上次同步 ${lastText}${summary}`;
  }

  function applyCloudConfig(config, stats) {
    const cfg = config || {};
    state.cloudConfig = {
      apps_script_url: cfg.apps_script_url || "",
      secret_token: cfg.secret_token || "",
      last_sync_at: cfg.last_sync_at || 0,
      last_sync_summary: cfg.last_sync_summary || "",
    };
    if (stats) {
      state.cloudStats = {
        favorites_count: stats.favorites_count ?? 0,
        collections_count: stats.collections_count ?? 0,
      };
    }
    if ($("cloudUrlInput")) $("cloudUrlInput").value = state.cloudConfig.apps_script_url;
    if ($("cloudTokenInput")) $("cloudTokenInput").value = state.cloudConfig.secret_token;
    renderCloudMeta();
  }

  async function loadCloudConfig() {
    try {
      const data = await api("/api/cloud/config");
      cloudScriptTemplate = data.script_template || cloudScriptTemplate;
      state.cloudStats = data.stats || {
        favorites_count: state.favorites.length,
        collections_count: state.collections.length,
      };
      applyCloudConfig(data.config, state.cloudStats);
    } catch (err) {
      toast(`云同步配置加载失败: ${err.message}`, "error");
    }
  }

  function setCloudBusy(busy) {
    ["cloudUploadBtn", "cloudPullBtn", "cloudOverwriteBtn", "cloudSaveBtn"].forEach((id) => {
      const btn = $(id);
      if (btn) btn.disabled = busy;
    });
  }

  $("cloudConfigForm").addEventListener("submit", async (e) => {
    e.preventDefault();
    const url = $("cloudUrlInput").value.trim();
    const token = $("cloudTokenInput").value.trim();
    try {
      setCloudBusy(true);
      const data = await api("/api/cloud/config", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ apps_script_url: url, secret_token: token }),
      });
      applyCloudConfig(data.config, state.cloudStats);
      toast("云同步配置已保存", "success");
    } catch (err) {
      toast(`保存失败: ${err.message}`, "error");
    } finally {
      setCloudBusy(false);
    }
  });

  $("cloudUploadBtn").addEventListener("click", async () => {
    try {
      setCloudBusy(true);
      const data = await api("/api/cloud/upload", { method: "POST" });
      applyCloudConfig(data.config || state.cloudConfig, {
        favorites_count: data.favorites_count ?? state.favorites.length,
        collections_count: data.collections_count ?? state.collections.length,
      });
      toast(`已上传到 Google Drive (${data.favorites_count ?? 0} 首喜欢 · ${data.collections_count ?? 0} 个收藏夹)`, "success");
    } catch (err) {
      toast(`上传失败: ${err.message}`, "error");
    } finally {
      setCloudBusy(false);
    }
  });

  async function performCloudPull(strategy) {
    try {
      setCloudBusy(true);
      const data = await api("/api/cloud/pull", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ strategy }),
      });
      state.favorites = data.favorites || [];
      state.collections = data.collections || [];
      updateBadges();
      renderCollectionNav();
      applyCloudConfig(data.config || state.cloudConfig, {
        favorites_count: state.favorites.length,
        collections_count: state.collections.length,
      });
      if (state.view === "favorites") loadFavorites();
      if (state.view === "collection") renderActiveCollection();
      const label = strategy === "overwrite" ? "已覆盖本地" : "已合并恢复";
      toast(`${label}：${state.favorites.length} 首喜欢 · ${state.collections.length} 个收藏夹`, "success");
    } catch (err) {
      toast(`拉取失败: ${err.message}`, "error");
    } finally {
      setCloudBusy(false);
    }
  }

  $("cloudPullBtn").addEventListener("click", () => performCloudPull("merge"));

  $("cloudOverwriteBtn").addEventListener("click", () => {
    openModal(
      "覆盖本地数据",
      `
        <p class="cloud-confirm-text">将使用 Google Drive 上的数据覆盖当前本地的喜欢与收藏夹，此操作不可撤销。</p>
        <div class="modal-actions">
          <button type="button" class="btn-ghost" id="cancelOverwriteBtn">取消</button>
          <button type="button" class="btn-solid" id="confirmOverwriteBtn">确认覆盖</button>
        </div>
      `,
      (body) => {
        body.querySelector("#cancelOverwriteBtn").addEventListener("click", closeModal);
        body.querySelector("#confirmOverwriteBtn").addEventListener("click", () => {
          closeModal();
          performCloudPull("overwrite");
        });
      }
    );
  });

  async function copyTextToClipboard(text) {
    if (navigator.clipboard && navigator.clipboard.writeText) {
      try {
        await navigator.clipboard.writeText(text);
        return true;
      } catch {}
    }
    try {
      const ta = document.createElement("textarea");
      ta.value = text;
      ta.style.position = "fixed";
      ta.style.opacity = "0";
      document.body.appendChild(ta);
      ta.select();
      const ok = document.execCommand("copy");
      ta.remove();
      return ok;
    } catch {
      return false;
    }
  }

  $("copyScriptBtn").addEventListener("click", async () => {
    if (!cloudScriptTemplate) await loadCloudConfig();
    if (!cloudScriptTemplate) {
      toast("脚本模板尚未加载，请稍后重试", "error");
      return;
    }
    const ok = await copyTextToClipboard(cloudScriptTemplate);
    if (ok) toast("已复制 Drive 同步脚本，打开 script.google.com 粘贴即可", "success");
    else toast("复制失败，请检查剪贴板权限", "error");
  });

  function updatePlayingRowHighlight() {
    const curId = state.currentTrack ? state.currentTrack.id : "";
    document.querySelectorAll(".track-row.playing").forEach((row) => {
      if (row.dataset.trackId !== curId) {
        row.classList.remove("playing");
        const idxEl = row.querySelector(".track-idx");
        if (idxEl) idxEl.textContent = String(Number(row.dataset.idx) + 1);
      }
    });
    if (curId) {
      document.querySelectorAll(".track-row").forEach((row) => {
        if (row.dataset.trackId === curId && !row.classList.contains("playing")) {
          row.classList.add("playing");
          const idxEl = row.querySelector(".track-idx");
          if (idxEl) idxEl.innerHTML = `<div class="eq-bars"><span></span><span></span><span></span></div>`;
        }
      });
    }
    document.querySelectorAll("#queueList .queue-item").forEach((row) => {
      row.classList.toggle("active", Number(row.dataset.qidx) === state.queueIndex);
    });
  }

  function refreshCurrentView() {
    if (state.view === "search") renderFilteredSearchTracks();
    if (state.view === "playlist") renderTrackList($("playlistTrackList"), state.playlistTracks);
    if (state.view === "favorites") renderTrackList($("favoritesTrackList"), state.favorites);
    if (state.view === "downloads")
      renderTrackList($("downloadsTrackList"), state.downloads, { mode: "downloads" });
    if (state.view === "history") renderTrackList($("historyTrackList"), state.history);
    if (state.view === "collection") renderActiveCollection();
    renderQueue();
  }

  // Queue & Playback Engine
  function playFromList(tracks, startIdx) {
    state.queue = tracks.slice();
    state.queueIndex = startIdx;
    updateBadges();
    renderQueue();
    playTrack(state.queue[startIdx]);
  }

  function addToQueue(track) {
    if (!state.queue.some((t) => t.id === track.id)) {
      state.queue.push(track);
      updateBadges();
      renderQueue();
      toast(`已加入播放队列`);
    } else {
      toast("已在播放队列中");
    }
  }

  function renderQueue() {
    const el = $("queueList");
    if (!state.queue.length) {
      el.innerHTML = `<div class="empty-state">播放队列为空</div>`;
      return;
    }
    el.innerHTML = state.queue
      .map((t, idx) => {
        const active = idx === state.queueIndex;
        return `
          <div class="queue-item ${active ? "active" : ""}" data-qidx="${idx}">
            <div class="queue-item-meta">
              <div class="queue-item-title">${esc(t.song_name)}</div>
              <div class="queue-item-artist">${esc(t.singers)}</div>
            </div>
            <button class="op-btn" data-remove="${idx}" title="移除">✕</button>
          </div>
        `;
      })
      .join("");

    el.querySelectorAll(".queue-item").forEach((row) => {
      const qidx = Number(row.dataset.qidx);
      row.addEventListener("click", (e) => {
        const rm = e.target.closest("[data-remove]");
        if (rm) {
          e.stopPropagation();
          state.queue.splice(qidx, 1);
          if (qidx < state.queueIndex) state.queueIndex--;
          else if (qidx === state.queueIndex) state.queueIndex = -1;
          updateBadges();
          renderQueue();
          return;
        }
        state.queueIndex = qidx;
        playTrack(state.queue[qidx]);
      });
    });
  }

  async function playTrack(track) {
    if (!track) return;
    state.currentTrack = track;
    $("playerTitle").textContent = track.song_name;
    $("playerArtist").textContent = track.singers;
    $("playerQualityBadge").classList.toggle("hidden", !track.is_lossless);
    $("lyricSongTitle").textContent = track.song_name;
    $("lyricSongArtist").textContent = track.album && track.album !== "-" ? `${track.singers} · ${track.album}` : track.singers;
    $("lyricSongSource").textContent = `${track.source_label || track.source} · ${(track.ext || "mp3").toUpperCase()}`;
    pushDesktopLyricState(track.song_name, track.singers, `${track.song_name} - ${track.singers}`, true);

    if (track.cover_url) {
      $("playerCoverImg").src = track.cover_url;
      $("playerCoverImg").classList.remove("hidden");
      $("playerCoverPlaceholder").classList.add("hidden");
      $("lyricCoverImg").src = track.cover_url;
      $("lyricCoverImg").classList.remove("hidden");
      $("lyricCoverFallback").classList.add("hidden");
      $("lyricBackdrop").style.backgroundImage = `url("${track.cover_url}")`;
      updateAmbientForTheme(document.documentElement.dataset.theme || "dark");
    } else {
      $("playerCoverImg").classList.add("hidden");
      $("playerCoverPlaceholder").classList.remove("hidden");
      $("lyricCoverImg").classList.add("hidden");
      $("lyricCoverFallback").classList.remove("hidden");
      $("lyricBackdrop").style.backgroundImage = "";
      $("ambientBg").style.backgroundImage = "";
    }

    updatePlayerLikeState();
    loadLyrics(track.lyric || "");
    if (!state.parsedLyrics.length) {
      const tid = track.id;
      const dur = Number(track.duration_s) || 0;
      api(`/api/lyric/${encodeURIComponent(tid)}?duration_s=${dur}`)
        .then((res) => {
          if (res && res.lyric && state.currentTrack && state.currentTrack.id === tid) {
            track.lyric = res.lyric;
            track.has_lyric = true;
            loadLyrics(res.lyric);
          }
        })
        .catch(() => {});
    }
    updatePlayingRowHighlight();

    audio.pause();
    audio.src = `/api/stream/${encodeURIComponent(track.id)}`;
    audio.load();
    $("playerArtist").textContent = `${track.singers} · 正在缓冲...`;
    try {
      await audio.play();
      $("playerArtist").textContent = track.singers;
      api("/api/history", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ track }),
      }).catch(() => {});
    } catch (err) {
      if (err && err.name === "AbortError") return;
      $("playerArtist").textContent = track.singers;
      toast(`播放受阻 (${err?.message || "网络异常"})，请换一首或切换音源`, "error");
    }
  }

  function updatePlayerLikeState() {
    const liked = state.currentTrack && isLiked(state.currentTrack.id);
    $("playerLikeBtn").classList.toggle("liked", !!liked);
  }

  function updatePlayButton(isPlaying) {
    $("playIcon").classList.toggle("hidden", isPlaying);
    $("pauseIcon").classList.toggle("hidden", !isPlaying);
    $("artworkFrame").classList.toggle("playing", isPlaying);
    syncCurrentDesktopLyric(isPlaying);
  }

  function playNext(auto = false) {
    if (!state.queue.length) return;
    if (auto && state.playMode === "single") {
      audio.currentTime = 0;
      audio.play().catch(() => {});
      return;
    }
    if (state.playMode === "shuffle" && state.queue.length > 1) {
      let next = state.queueIndex;
      while (next === state.queueIndex) next = Math.floor(Math.random() * state.queue.length);
      state.queueIndex = next;
    } else {
      state.queueIndex = (state.queueIndex + 1) % state.queue.length;
    }
    playTrack(state.queue[state.queueIndex]);
  }

  function playPrev() {
    if (!state.queue.length) return;
    state.queueIndex = (state.queueIndex - 1 + state.queue.length) % state.queue.length;
    playTrack(state.queue[state.queueIndex]);
  }

  audio.addEventListener("playing", () => {
    updatePlayButton(true);
    if (state.currentTrack) $("playerArtist").textContent = state.currentTrack.singers;
  });
  audio.addEventListener("waiting", () => {
    if (state.currentTrack) $("playerArtist").textContent = `${state.currentTrack.singers} · 缓冲中...`;
  });
  audio.addEventListener("play", () => updatePlayButton(true));
  audio.addEventListener("pause", () => updatePlayButton(false));
  audio.addEventListener("ended", () => playNext(true));
  audio.addEventListener("loadedmetadata", () => {
    $("durationTimeText").textContent = formatTime(audio.duration);
  });
  audio.addEventListener("timeupdate", () => {
    if (!state.isSeeking && Number.isFinite(audio.duration) && audio.duration > 0) {
      $("progressSlider").value = Math.floor((audio.currentTime / audio.duration) * 1000);
      $("currentTimeText").textContent = formatTime(audio.currentTime);
    }
    syncLyricHighlight(audio.currentTime);
  });
  audio.addEventListener("error", () => {
    updatePlayButton(false);
    if (state.currentTrack) {
      $("playerArtist").textContent = state.currentTrack.singers;
      const code = audio.error ? audio.error.code : 0;
      toast(`《${state.currentTrack.song_name}》音频流加载失败 (code ${code})`, "error");
    }
  });

  $("playPauseBtn").addEventListener("click", () => {
    if (!state.currentTrack) {
      if (state.queue.length) playTrack(state.queue[0]);
      return;
    }
    if (audio.paused) audio.play().catch(() => {});
    else audio.pause();
  });

  $("nextBtn").addEventListener("click", () => playNext(false));
  $("prevBtn").addEventListener("click", () => playPrev());
  $("playerLikeBtn").addEventListener("click", () => {
    if (state.currentTrack) toggleFavorite(state.currentTrack);
  });
  $("playerDownloadBtn").addEventListener("click", () => {
    if (state.currentTrack) downloadTrack(state.currentTrack);
  });

  const modeLabels = { loop: "列表循环", single: "单曲循环", shuffle: "随机播放" };
  $("modeBtn").addEventListener("click", () => {
    const order = ["loop", "single", "shuffle"];
    state.playMode = order[(order.indexOf(state.playMode) + 1) % order.length];
    $("modeBtn").title = modeLabels[state.playMode];
    $("modeBtn").classList.toggle("active", state.playMode !== "loop");
    toast(`播放模式：${modeLabels[state.playMode]}`);
  });

  $("progressSlider").addEventListener("input", () => {
    state.isSeeking = true;
    if (Number.isFinite(audio.duration) && audio.duration > 0) {
      $("currentTimeText").textContent = formatTime((Number($("progressSlider").value) / 1000) * audio.duration);
    }
  });
  $("progressSlider").addEventListener("change", () => {
    if (Number.isFinite(audio.duration) && audio.duration > 0) {
      audio.currentTime = (Number($("progressSlider").value) / 1000) * audio.duration;
    }
    state.isSeeking = false;
  });

  $("volumeSlider").addEventListener("input", () => {
    audio.volume = Number($("volumeSlider").value);
    audio.muted = audio.volume === 0;
  });
  $("muteBtn").addEventListener("click", () => {
    audio.muted = !audio.muted;
    $("muteBtn").classList.toggle("active", audio.muted);
  });

  // LRC Parser & Depth-of-Field Sync
  function parseLrc(lrcText) {
    if (!lrcText || !lrcText.trim()) return [];
    const lines = lrcText.split(/\r?\n/);
    const timeRe = /\[(\d{1,2}):(\d{1,2})(?:\.(\d{1,3}))?\]/g;
    const parsed = [];
    for (const line of lines) {
      const matches = [...line.matchAll(timeRe)];
      const text = line.replace(timeRe, "").trim();
      if (!matches.length || !text) continue;
      for (const m of matches) {
        const min = Number(m[1]);
        const sec = Number(m[2]);
        const ms = m[3] ? Number(m[3].padEnd(3, "0")) : 0;
        parsed.push({ time: min * 60 + sec + ms / 1000, text });
      }
    }
    parsed.sort((a, b) => a.time - b.time);
    return parsed;
  }

  let _lyricLineNodes = [];

  $("lyricLines").addEventListener("click", (e) => {
    const el = e.target.closest(".lyric-line[data-time]");
    if (!el) return;
    const t = Number(el.dataset.time);
    if (Number.isFinite(t)) {
      audio.currentTime = t;
      if (audio.paused) audio.play().catch(() => {});
    }
  });

  function loadLyrics(lrcText) {
    state.parsedLyrics = parseLrc(lrcText);
    state.activeLyricIdx = -1;
    const box = $("lyricLines");
    if (!state.parsedLyrics.length) {
      _lyricLineNodes = [];
      const plain = (lrcText || "").trim();
      if (plain) {
        box.innerHTML = plain
          .split(/\r?\n/)
          .map((l) => `<div class="lyric-line near">${esc(l)}</div>`)
          .join("");
      } else {
        box.innerHTML = `<div class="lyric-empty">当前歌曲暂无歌词</div>`;
      }
      return;
    }
    box.innerHTML = state.parsedLyrics
      .map(
        (item, idx) =>
          `<div class="lyric-line" data-lidx="${idx}" data-time="${item.time}">${esc(item.text)}</div>`
      )
      .join("");
    _lyricLineNodes = Array.from(box.querySelectorAll(".lyric-line"));
  }

  function findLyricIndex(lyrics, t) {
    const target = t + 0.15;
    let lo = 0;
    let hi = lyrics.length - 1;
    let ans = -1;
    while (lo <= hi) {
      const mid = (lo + hi) >> 1;
      if (lyrics[mid].time <= target) {
        ans = mid;
        lo = mid + 1;
      } else {
        hi = mid - 1;
      }
    }
    return ans;
  }

  function syncLyricHighlight(currentTime) {
    const lyrics = state.parsedLyrics;
    if (!lyrics.length) return;
    const idx = findLyricIndex(lyrics, currentTime);
    if (idx === state.activeLyricIdx) return;
    const prevIdx = state.activeLyricIdx;
    state.activeLyricIdx = idx;

    // O(1) DOM class toggle only on previous & new active/neighbor nodes
    if (prevIdx >= 0) {
      for (let i = Math.max(0, prevIdx - 1); i <= Math.min(_lyricLineNodes.length - 1, prevIdx + 1); i++) {
        _lyricLineNodes[i].classList.remove("active", "near");
      }
    }
    if (idx >= 0 && idx < _lyricLineNodes.length) {
      _lyricLineNodes[idx].classList.add("active");
      if (idx - 1 >= 0) _lyricLineNodes[idx - 1].classList.add("near");
      if (idx + 1 < _lyricLineNodes.length) _lyricLineNodes[idx + 1].classList.add("near");
      _lyricLineNodes[idx].scrollIntoView({ behavior: "smooth", block: "center" });
      const nextLine = idx + 1 < lyrics.length ? lyrics[idx + 1].text : "";
      const meta = state.currentTrack
        ? `${state.currentTrack.song_name} - ${state.currentTrack.singers}`
        : "MusicDL Studio";
      pushDesktopLyricState(lyrics[idx].text, nextLine, meta, !audio.paused);
    }
  }

  // Desktop Floating Lyrics Bridge + Immersive Lyric Sheet Toggle
  let desktopLyricActive = false;

  function pushDesktopLyricState(mainLine, subLine, songMeta, isPlaying) {
    const apiObj = getDesktopApi();
    if (apiObj && apiObj.update_desktop_lyric) {
      apiObj.update_desktop_lyric(mainLine || "", subLine || "", songMeta || "", !!isPlaying).catch?.(() => {});
    }
  }

  function syncCurrentDesktopLyric(isPlaying) {
    const lyrics = state.parsedLyrics;
    const idx = state.activeLyricIdx;
    const meta = state.currentTrack
      ? `${state.currentTrack.song_name} - ${state.currentTrack.singers}`
      : "MusicDL Studio";
    if (idx >= 0 && idx < lyrics.length) {
      const nextLine = idx + 1 < lyrics.length ? lyrics[idx + 1].text : "";
      pushDesktopLyricState(lyrics[idx].text, nextLine, meta, isPlaying);
    } else if (state.currentTrack) {
      pushDesktopLyricState(state.currentTrack.song_name, state.currentTrack.singers, meta, isPlaying);
    }
  }

  window.__onDesktopLyricState = (enabled) => {
    desktopLyricActive = !!enabled;
    $("miniLyricBtn").classList.toggle("active", desktopLyricActive);
    $("miniLyricBtn").title = desktopLyricActive ? "关闭桌面歌词" : "开启桌面歌词";
  };

  window.__desktopLyricControl = (action) => {
    if (action === "prev") playPrev();
    else if (action === "next") playNext(false);
    else if (action === "toggle") $("playPauseBtn").click();
  };

  async function toggleDesktopLyric() {
    const apiObj = getDesktopApi();
    if (apiObj && apiObj.toggle_desktop_lyric) {
      try {
        const opened = await apiObj.toggle_desktop_lyric();
        window.__onDesktopLyricState(opened);
        if (opened) syncCurrentDesktopLyric(!audio.paused);
        toast(opened ? "已开启桌面歌词（拖动可调整位置）" : "已关闭桌面歌词");
      } catch (err) {
        toast(`桌面歌词切换失败: ${err.message}`, "error");
      }
    } else {
      toggleLyricOverlay();
    }
  }

  function toggleLyricOverlay(force) {
    const el = $("lyricOverlay");
    const open = force !== undefined ? force : !el.classList.contains("open");
    el.classList.toggle("open", open);
  }

  $("playerCoverBtn").addEventListener("click", () => toggleLyricOverlay());
  $("miniLyricBtn").addEventListener("click", () => toggleDesktopLyric());
  $("lyricCloseBtn").addEventListener("click", () => toggleLyricOverlay(false));

  function toggleQueueDrawer(force) {
    const el = $("queueDrawer");
    const open = force !== undefined ? force : !el.classList.contains("open");
    el.classList.toggle("open", open);
    $("queueToggleBtn").classList.toggle("active", open);
  }

  $("queueToggleBtn").addEventListener("click", () => toggleQueueDrawer());
  $("closeQueueBtn").addEventListener("click", () => toggleQueueDrawer(false));
  $("clearQueueBtn").addEventListener("click", () => {
    state.queue = [];
    state.queueIndex = -1;
    updateBadges();
    renderQueue();
  });

  // Native desktop feel: disable web context menu & print/view-source shortcuts
  document.addEventListener("contextmenu", (e) => {
    const tag = (e.target.tagName || "").toLowerCase();
    if (tag !== "input" && tag !== "textarea") e.preventDefault();
  });

  // Keyboard Shortcuts
  document.addEventListener("keydown", (e) => {
    if ((e.ctrlKey && ["p", "u", "s", "r"].includes(e.key.toLowerCase())) || e.key === "F5") {
      e.preventDefault();
      return;
    }
    const tag = (e.target.tagName || "").toLowerCase();
    if (tag === "input" || tag === "textarea" || tag === "select") return;
    if (e.code === "Space") {
      e.preventDefault();
      $("playPauseBtn").click();
    } else if (e.code === "ArrowRight" && e.ctrlKey) {
      e.preventDefault();
      playNext(false);
    } else if (e.code === "ArrowLeft" && e.ctrlKey) {
      e.preventDefault();
      playPrev();
    } else if (e.code === "ArrowRight") {
      audio.currentTime = Math.min(audio.duration || 0, audio.currentTime + 5);
    } else if (e.code === "ArrowLeft") {
      audio.currentTime = Math.max(0, audio.currentTime - 5);
    } else if (e.code === "Escape") {
      toggleLyricOverlay(false);
      toggleQueueDrawer(false);
      toggleThemeDropdown(false);
      closeModal();
    }
  });

  // Native Window Controls & System Tray Close Behavior
  function getDesktopApi() {
    return window.pywebview && window.pywebview.api ? window.pywebview.api : null;
  }

  function handleMinimize() {
    const apiObj = getDesktopApi();
    if (apiObj && apiObj.minimize) apiObj.minimize();
  }

  async function handleToggleMaximize() {
    const apiObj = getDesktopApi();
    if (!apiObj || !apiObj.toggle_maximize) return;
    const isMax = await apiObj.toggle_maximize();
    if ($("winMaxIcon") && $("winRestoreIcon")) {
      $("winMaxIcon").classList.toggle("hidden", !!isMax);
      $("winRestoreIcon").classList.toggle("hidden", !isMax);
    }
  }

  function executeCloseAction(action) {
    const apiObj = getDesktopApi();
    if (action === "tray") {
      if (apiObj && apiObj.hide_to_tray) apiObj.hide_to_tray();
      else toast("已最小化到后台托盘");
    } else {
      if (apiObj && apiObj.quit_app) apiObj.quit_app();
      else window.close();
    }
  }

  window.__handleNativeCloseRequest = handleCloseRequest;

  function handleCloseRequest() {
    const pref = (state.settings && state.settings.close_action) || "ask";
    if (pref === "tray" || pref === "exit") {
      executeCloseAction(pref);
      return;
    }

    openModal(
      "关闭 MusicDL Studio",
      `
        <div class="close-options">
          <label class="close-opt">
            <input type="radio" name="closeChoice" value="tray" checked />
            <div>
              <div class="close-opt-title">最小化到系统托盘</div>
              <div class="close-opt-desc">在后台继续播放音乐，点击右下角托盘图标随时恢复</div>
            </div>
          </label>
          <label class="close-opt">
            <input type="radio" name="closeChoice" value="exit" />
            <div>
              <div class="close-opt-title">直接退出程序</div>
              <div class="close-opt-desc">停止播放并完全关闭 MusicDL Studio</div>
            </div>
          </label>
        </div>
        <div class="modal-footer-split">
          <label class="remember-check">
            <input type="checkbox" id="rememberCloseCheck" />
            <span>下次不再询问</span>
          </label>
          <div class="modal-actions">
            <button type="button" class="btn-ghost" id="cancelCloseBtn">取消</button>
            <button type="button" class="btn-solid" id="confirmCloseBtn">确认</button>
          </div>
        </div>
      `,
      (body) => {
        body.querySelector("#cancelCloseBtn").addEventListener("click", closeModal);
        body.querySelector("#confirmCloseBtn").addEventListener("click", async () => {
          const checked = body.querySelector('input[name="closeChoice"]:checked');
          const choice = checked ? checked.value : "tray";
          const remember = body.querySelector("#rememberCloseCheck").checked;
          closeModal();
          if (remember) {
            try {
              const data = await api("/api/settings", {
                method: "POST",
                headers: { "Content-Type": "application/json" },
                body: JSON.stringify({ close_action: choice }),
              });
              state.settings = data.settings;
              if ($("closeActionSelect")) $("closeActionSelect").value = choice;
            } catch {}
          }
          executeCloseAction(choice);
        });
      }
    );
  }

  [$("winMinBtn"), $("sheetMinBtn")].forEach((b) => b && b.addEventListener("click", handleMinimize));
  [$("winMaxBtn"), $("sheetMaxBtn")].forEach((b) => b && b.addEventListener("click", handleToggleMaximize));
  [$("winCloseBtn"), $("sheetCloseWinBtn")].forEach((b) => b && b.addEventListener("click", handleCloseRequest));
  if ($("topbarDrag")) {
    $("topbarDrag").addEventListener("dblclick", (e) => {
      if (!e.target.closest(".no-drag")) handleToggleMaximize();
    });
  }

  init();
})();
