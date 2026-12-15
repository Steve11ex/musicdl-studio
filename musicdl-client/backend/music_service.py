from __future__ import annotations

import hashlib
import io
import mimetypes
import os
import re
import threading
import time
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any, Dict, List, Optional, Tuple

import requests
from requests.adapters import HTTPAdapter
from PIL import Image
from musicdl import musicdl as mdl
from musicdl.modules import BuildMusicClient, LoggerHandle, MusicClientBuilder, SongInfo
from pathvalidate import sanitize_filename
from rich.progress import Progress

from .storage import DOWNLOADS_DIR, storage

LOSSLESS_EXTS = {"flac", "wav", "alac", "ape", "wv", "tta", "dsf", "dff"}
AUDIO_EXTS = {".mp3", ".flac", ".m4a", ".wav", ".ogg", ".aac", ".opus", ".wma"}

MIN_FULL_TRACK_SECONDS = 75
MIN_FULL_TRACK_BYTES = 1_500_000  # 1.5 MB
MIN_HQ_BITRATE_KBPS = 160
CLIP_TITLE_RE = re.compile(
    r"(片段|试听|铃声|彩铃|高潮版|剪辑|预览|30秒|60秒|preview|snippet|ringtone|\bclip\b)",
    re.IGNORECASE,
)
NON_STUDIO_RE = re.compile(
    r"(dj版|dj\b|伴奏|纯音乐|翻唱|live|现场版|加速版|变速|降调|0\.8x|1\.2x|remix)",
    re.IGNORECASE,
)

SOURCE_META: Dict[str, Dict[str, str]] = {
    "NeteaseMusicClient": {"label": "网易云音乐", "group": "主流", "badge": "网易"},
    "QQMusicClient": {"label": "QQ音乐", "group": "主流", "badge": "QQ"},
    "KuwoMusicClient": {"label": "酷我音乐", "group": "主流", "badge": "酷我"},
    "MiguMusicClient": {"label": "咪咕音乐", "group": "主流", "badge": "咪咕"},
    "KugouMusicClient": {"label": "酷狗音乐", "group": "主流", "badge": "酷狗"},
    "QianqianMusicClient": {"label": "千千音乐", "group": "主流", "badge": "千千"},
    "BilibiliMusicClient": {"label": "哔哩哔哩", "group": "综合", "badge": "B站"},
    "BodianMusicClient": {"label": "波点音乐", "group": "主流", "badge": "波点"},
    "SodaMusicClient": {"label": "汽水音乐", "group": "主流", "badge": "汽水"},
    "FiveSingMusicClient": {"label": "5SING原创", "group": "综合", "badge": "5SING"},
    "GDStudioMusicClient": {"label": "GDStudio聚合", "group": "聚合", "badge": "GD"},
    "MyFreeMP3MusicClient": {"label": "MyFreeMP3", "group": "聚合", "badge": "FreeMP3"},
    "GequbaoMusicClient": {"label": "歌曲宝", "group": "聚合", "badge": "歌曲宝"},
    "FangpiMusicClient": {"label": "放屁音乐", "group": "聚合", "badge": "放屁"},
    "YouTubeMusicClient": {"label": "YouTube Music", "group": "海外", "badge": "YT"},
    "SoundCloudMusicClient": {"label": "SoundCloud", "group": "海外", "badge": "SC"},
    "JamendoMusicClient": {"label": "Jamendo", "group": "海外", "badge": "Jamendo"},
    "XimalayaMusicClient": {"label": "喜马拉雅", "group": "有声", "badge": "喜马"},
}


def _clean_text(val: Any, fallback: str = "") -> str:
    if val is None:
        return fallback
    s = str(val).strip()
    if s.lower() in ("", "null", "none", "nan"):
        return fallback
    return s


def _make_track_id(song: SongInfo) -> str:
    raw = "|".join(
        [
            _clean_text(song.source),
            _clean_text(song.identifier),
            _clean_text(song.song_name),
            _clean_text(song.singers),
            _clean_text(song.ext),
        ]
    )
    return hashlib.sha1(raw.encode("utf-8", errors="ignore")).hexdigest()[:16]


def _make_local_id(path: Path) -> str:
    return "local_" + hashlib.sha1(str(path.resolve()).encode("utf-8")).hexdigest()[:14]


def _source_label(source: str) -> str:
    if source in SOURCE_META:
        return SOURCE_META[source]["label"]
    return source.removesuffix("MusicClient")


def _source_badge(source: str) -> str:
    if source in SOURCE_META:
        return SOURCE_META[source]["badge"]
    return source.removesuffix("MusicClient")[:6]


def _format_size(size_bytes: int) -> str:
    if size_bytes <= 0:
        return "-"
    mb = size_bytes / (1024 * 1024)
    if mb >= 1:
        return f"{mb:.2f} MB"
    kb = size_bytes / 1024
    return f"{kb:.1f} KB"


def _format_duration(seconds: Optional[int]) -> str:
    if not seconds or seconds <= 0:
        return "--:--"
    m, s = divmod(int(seconds), 60)
    h, m = divmod(m, 60)
    if h > 0:
        return f"{h}:{m:02d}:{s:02d}"
    return f"{m:02d}:{s:02d}"


def _estimate_bitrate_kbps(track: Dict[str, Any]) -> int:
    br = track.get("bitrate")
    if isinstance(br, (int, float)) and br > 0:
        return int(br if br < 10000 else br / 1000)
    size_bytes = int(track.get("file_size_bytes") or 0)
    dur_s = int(track.get("duration_s") or 0)
    if size_bytes > 0 and dur_s > 0:
        return int((size_bytes * 8) / (dur_s * 1000))
    return 0


def _is_full_hq_track(track: Dict[str, Any]) -> bool:
    """Filter out preview clips (30s/60s), ringtones, and low-bitrate (<160kbps) results."""
    name = str(track.get("song_name") or "")
    if CLIP_TITLE_RE.search(name):
        return False

    dur_s = int(track.get("duration_s") or 0)
    if 0 < dur_s < MIN_FULL_TRACK_SECONDS:
        return False

    size_bytes = int(track.get("file_size_bytes") or 0)
    if 0 < size_bytes < MIN_FULL_TRACK_BYTES:
        return False

    bitrate = _estimate_bitrate_kbps(track)
    if 0 < bitrate < MIN_HQ_BITRATE_KBPS:
        return False

    return True


def _track_quality_score(track: Dict[str, Any]) -> int:
    """Higher score = full-length, lossless/high-bitrate studio track first."""
    score = 0
    if track.get("is_lossless"):
        score += 1000
    bitrate = _estimate_bitrate_kbps(track)
    size_bytes = int(track.get("file_size_bytes") or 0)
    if bitrate >= 700 or size_bytes >= 18_000_000:
        score += 600
    elif bitrate >= 300 or size_bytes >= 8_000_000:
        score += 400
    elif bitrate >= 190 or size_bytes >= 4_000_000:
        score += 200

    dur_s = int(track.get("duration_s") or 0)
    if dur_s >= 150:
        score += 120
    elif dur_s >= MIN_FULL_TRACK_SECONDS:
        score += 60

    if track.get("has_lyric"):
        score += 40

    name = str(track.get("song_name") or "")
    if not NON_STUDIO_RE.search(name):
        score += 30

    return score


class MusicService:
    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._song_cache: Dict[str, SongInfo] = {}
        self._track_meta: Dict[str, Dict[str, Any]] = {}
        self._cover_cache: Dict[str, Tuple[bytes, str]] = {}
        self._lyric_cache: Dict[str, Tuple[float, Dict[str, Any]]] = {}
        self._search_cache: Dict[str, Tuple[float, List[Dict[str, Any]]]] = {}
        self._download_tasks: Dict[str, Dict[str, Any]] = {}
        self._logger = LoggerHandle()
        # Shared pooled HTTP session for covers, lyrics, downloads, and streaming proxy
        self.http_session = requests.Session()
        _adapter = HTTPAdapter(pool_connections=32, pool_maxsize=64, max_retries=0)
        self.http_session.mount("http://", _adapter)
        self.http_session.mount("https://", _adapter)
        self._search_pool = ThreadPoolExecutor(max_workers=8, thread_name_prefix="musicdl-io")
        self._scan_existing_downloads()

    def _scan_existing_downloads(self) -> None:
        """Merge any audio files already present in downloads/ into storage."""
        existing = {
            str(Path(d["local_path"]).resolve()): d
            for d in storage.get_downloads()
            if d.get("local_path")
        }
        for path in DOWNLOADS_DIR.rglob("*"):
            if not path.is_file() or path.suffix.lower() not in AUDIO_EXTS:
                continue
            resolved = str(path.resolve())
            if resolved in existing:
                continue
            stem = path.stem
            if " - " in stem:
                singers, song_name = stem.split(" - ", 1)
            else:
                singers, song_name = "本地音乐", stem
            lrc_path = path.with_suffix(".lrc")
            lyric_text = ""
            if lrc_path.exists():
                try:
                    lyric_text = lrc_path.read_text(encoding="utf-8", errors="ignore")
                except OSError:
                    lyric_text = ""
            ext = path.suffix.lstrip(".").lower()
            stat = path.stat()
            duration_s = None
            try:
                from mutagen import File as MutagenFile

                mf = MutagenFile(str(path))
                if mf and getattr(mf, "info", None) and getattr(mf.info, "length", None):
                    duration_s = int(mf.info.length)
            except Exception:
                pass
            record = {
                "id": _make_local_id(path),
                "song_name": song_name.strip(),
                "singers": singers.strip(),
                "album": "本地曲库",
                "source": "LocalLibrary",
                "source_label": "本地曲库",
                "source_badge": "本地",
                "ext": ext,
                "is_lossless": ext in LOSSLESS_EXTS,
                "file_size": _format_size(stat.st_size),
                "file_size_bytes": stat.st_size,
                "duration": _format_duration(duration_s),
                "duration_s": duration_s or 0,
                "bitrate": None,
                "has_lyric": bool(lyric_text.strip()),
                "lyric": lyric_text,
                "cover_url": "",
                "local_path": resolved,
                "lyric_path": str(lrc_path.resolve()) if lrc_path.exists() else "",
                "is_downloaded": True,
                "playable": True,
                "protocol": "LOCAL",
            }
            storage.add_download(record)

    def list_sources(self) -> List[Dict[str, Any]]:
        registered = list(MusicClientBuilder.REGISTERED_MODULES.keys())
        items: List[Dict[str, Any]] = []
        # Featured sources first
        ordered = [s for s in SOURCE_META.keys() if s in registered] + [
            s for s in registered if s not in SOURCE_META
        ]
        for s in ordered:
            meta = SOURCE_META.get(s)
            items.append(
                {
                    "id": s,
                    "label": meta["label"] if meta else s.removesuffix("MusicClient"),
                    "badge": meta["badge"] if meta else s.removesuffix("MusicClient")[:6],
                    "group": meta["group"] if meta else "其他",
                    "featured": s in SOURCE_META,
                }
            )
        return items

    def _build_client(self, source: str, search_size: int = 8):
        cfg = {
            "type": source,
            "search_size_per_source": search_size,
            "search_size_per_page": min(search_size, 10),
            "strict_limit_search_size_per_page": True,
            "auto_set_proxies": False,
            "random_update_ua": False,
            "max_retries": 1,
            "maintain_session": False,
            "logger_handle": self._logger,
            "disable_print": True,
            "work_dir": str(DOWNLOADS_DIR / ".cache"),
            "default_search_cookies": {},
            "default_download_cookies": {},
            "default_parse_cookies": {},
            "quark_parser_config": {},
            "freeproxy_settings": None,
            "enable_download_curl_cffi": False,
            "enable_parse_curl_cffi": False,
            "enable_search_curl_cffi": False,
        }
        return BuildMusicClient(module_cfg=cfg)

    def _serialize_song(
        self,
        song: SongInfo,
        downloaded_map: Optional[Dict[str, Dict[str, Any]]] = None,
    ) -> Optional[Dict[str, Any]]:
        if not isinstance(song, SongInfo):
            return None
        if song.episodes:
            # Flatten episodes if present; handled in caller
            return None
        if not song.with_valid_download_url:
            return None
        track_id = _make_track_id(song)
        ext = _clean_text(song.ext, "mp3").lstrip(".").lower()
        source = _clean_text(song.source, "Unknown")
        root_source = _clean_text(song.root_source)
        lyric = _clean_text(song.lyric)
        cover_url = _clean_text(song.cover_url)
        duration_s = song.duration_s if isinstance(song.duration_s, (int, float)) else 0
        duration = _clean_text(song.duration) or _format_duration(int(duration_s))
        file_size = _clean_text(song.file_size)
        if not file_size and song.file_size_bytes:
            file_size = _format_size(int(song.file_size_bytes))

        # Check if already downloaded (reuse pre-built map when serializing batches)
        if downloaded_map is None:
            downloaded_map = {d.get("id"): d for d in storage.get_downloads()}
        local_rec = downloaded_map.get(track_id)

        playable = isinstance(song.download_url, str) and song.download_url.startswith("http")
        if song.downloaded_contents:
            playable = True
        if local_rec:
            playable = True

        meta = {
            "id": track_id,
            "identifier": _clean_text(song.identifier),
            "song_name": _clean_text(song.song_name, "未知歌曲"),
            "singers": _clean_text(song.singers, "未知歌手"),
            "album": _clean_text(song.album, "-"),
            "source": source,
            "root_source": root_source,
            "source_label": _source_label(source),
            "source_badge": _source_badge(source),
            "ext": ext,
            "is_lossless": ext in LOSSLESS_EXTS,
            "file_size": file_size or "-",
            "file_size_bytes": song.file_size_bytes or 0,
            "duration": duration,
            "duration_s": int(duration_s or 0),
            "bitrate": song.bitrate,
            "has_lyric": bool(lyric),
            "lyric": lyric,
            "cover_url": f"/api/cover/{track_id}?v=hd" if (cover_url or _clean_text(song.song_name)) else "",
            "raw_cover_url": cover_url,
            "protocol": _clean_text(song.protocol, "HTTP").upper(),
            "playable": playable,
            "is_downloaded": bool(local_rec),
            "local_path": local_rec.get("local_path", "") if local_rec else "",
        }
        with self._lock:
            self._song_cache[track_id] = song
            self._track_meta[track_id] = meta
        return meta

    def search_iter(
        self,
        keyword: str,
        sources: Optional[List[str]] = None,
        search_size: int = 5,
    ):
        """Yield search results progressively as each music source finishes."""
        keyword = keyword.strip()
        if not keyword:
            yield {"type": "done", "total": 0, "elapsed_ms": 0}
            return

        valid_registered = set(MusicClientBuilder.REGISTERED_MODULES.keys())
        chosen = [s for s in (sources or storage.get_settings()["sources"]) if s in valid_registered]
        if not chosen:
            chosen = [s for s in ("KuwoMusicClient", "MiguMusicClient", "NeteaseMusicClient", "QQMusicClient") if s in valid_registered]

        t0 = time.perf_counter()
        total = 0
        cache_key = f"{keyword.lower()}|{','.join(sorted(chosen))}|{search_size}"
        now_ts = time.time()
        with self._lock:
            cached = self._search_cache.get(cache_key)
            if cached and (now_ts - cached[0]) < 180.0:
                cached_batches = cached[1]
                yield {"type": "start", "keyword": keyword, "sources": chosen}
                for ev in cached_batches:
                    total += len(ev.get("tracks") or [])
                    yield {**ev, "elapsed_ms": int((time.perf_counter() - t0) * 1000)}
                yield {"type": "done", "total": total, "elapsed_ms": int((time.perf_counter() - t0) * 1000)}
                return

        downloaded_map = {d.get("id"): d for d in storage.get_downloads()}

        def _search_one(src: str) -> Tuple[str, List[SongInfo], Optional[str]]:
            try:
                client = self._build_client(src, search_size=search_size)
                silent_progress = Progress(disable=True)
                songs = client.search(
                    keyword=keyword,
                    num_threadings=4,
                    request_overrides={"timeout": 6},
                    main_process_context=silent_progress,
                )
                return src, songs or [], None
            except Exception as exc:
                return src, [], str(exc)

        futs = {self._search_pool.submit(_search_one, src): src for src in chosen}
        collected_batches: List[Dict[str, Any]] = []
        yield {"type": "start", "keyword": keyword, "sources": chosen}
        try:
            for fut in as_completed(futs, timeout=22):
                src = futs[fut]
                try:
                    _, songs, err = fut.result()
                except Exception as exc:
                    yield {"type": "source_error", "source": src, "source_label": _source_label(src), "error": str(exc)}
                    continue
                if err:
                    yield {"type": "source_error", "source": src, "source_label": _source_label(src), "error": err}
                    continue
                batch: List[Dict[str, Any]] = []
                for s in songs:
                    if isinstance(s, SongInfo) and s.episodes:
                        for ep in s.episodes[:10]:
                            item = self._serialize_song(ep, downloaded_map)
                            if item and _is_full_hq_track(item):
                                batch.append(item)
                    else:
                        item = self._serialize_song(s, downloaded_map)
                        if item and _is_full_hq_track(item):
                            batch.append(item)
                batch.sort(key=_track_quality_score, reverse=True)
                total += len(batch)
                ev = {
                    "type": "batch",
                    "source": src,
                    "source_label": _source_label(src),
                    "tracks": batch,
                    "elapsed_ms": int((time.perf_counter() - t0) * 1000),
                }
                if batch:
                    collected_batches.append(ev)
                yield ev
        except TimeoutError:
            for fut, src in futs.items():
                if not fut.done():
                    fut.cancel()
                    yield {"type": "source_error", "source": src, "source_label": _source_label(src), "error": "超时跳过"}

        if collected_batches:
            with self._lock:
                if len(self._search_cache) > 48:
                    self._search_cache.pop(next(iter(self._search_cache)))
                self._search_cache[cache_key] = (time.time(), collected_batches)

        yield {"type": "done", "total": total, "elapsed_ms": int((time.perf_counter() - t0) * 1000)}

    def search(
        self,
        keyword: str,
        sources: Optional[List[str]] = None,
        search_size: int = 5,
    ) -> Dict[str, Any]:
        results: List[Dict[str, Any]] = []
        errors: Dict[str, str] = {}
        chosen: List[str] = []
        elapsed_ms = 0
        for ev in self.search_iter(keyword, sources, search_size):
            et = ev.get("type")
            if et == "start":
                chosen = ev.get("sources", [])
            elif et == "batch":
                results.extend(ev.get("tracks", []))
            elif et == "source_error":
                errors[ev["source"]] = ev.get("error", "")
            elif et == "done":
                elapsed_ms = ev.get("elapsed_ms", 0)
        results.sort(key=_track_quality_score, reverse=True)
        return {
            "keyword": keyword.strip(),
            "sources": chosen,
            "tracks": results,
            "errors": errors,
            "elapsed_ms": elapsed_ms,
        }

    def parse_playlist(
        self,
        playlist_url: str,
        sources: Optional[List[str]] = None,
        platform: Optional[str] = None,
    ) -> Dict[str, Any]:
        raw_input = playlist_url.strip()
        if not raw_input:
            return {"url": "", "tracks": [], "error": "请输入歌单链接或歌单 ID"}

        # Support pure numeric playlist ID when platform is specified
        if raw_input.isdigit() and platform:
            id_templates = {
                "NeteaseMusicClient": f"https://music.163.com/#/playlist?id={raw_input}",
                "QQMusicClient": f"https://y.qq.com/n/ryqq/playlist/{raw_input}",
                "KuwoMusicClient": f"https://www.kuwo.cn/playlist_detail/{raw_input}",
                "MiguMusicClient": f"https://music.migu.cn/v3/music/playlist/{raw_input}",
            }
            playlist_url = id_templates.get(platform, raw_input)
        else:
            playlist_url = raw_input

        # Smartly prioritize matching source based on platform or URL
        prioritized: List[str] = []
        if platform and platform in MusicClientBuilder.REGISTERED_MODULES:
            prioritized.append(platform)
        url_low = playlist_url.lower()
        if "163.com" in url_low and "NeteaseMusicClient" not in prioritized:
            prioritized.append("NeteaseMusicClient")
        elif "qq.com" in url_low and "QQMusicClient" not in prioritized:
            prioritized.append("QQMusicClient")
        elif "kuwo.cn" in url_low and "KuwoMusicClient" not in prioritized:
            prioritized.append("KuwoMusicClient")
        elif "kugou.com" in url_low and "KugouMusicClient" not in prioritized:
            prioritized.append("KugouMusicClient")
        elif "migu.cn" in url_low and "MiguMusicClient" not in prioritized:
            prioritized.append("MiguMusicClient")
        elif "bilibili.com" in url_low and "BilibiliMusicClient" not in prioritized:
            prioritized.append("BilibiliMusicClient")
        elif ("youtube.com" in url_low or "youtu.be" in url_low) and "YouTubeMusicClient" not in prioritized:
            prioritized.append("YouTubeMusicClient")

        fallback_sources = sources or [
            "NeteaseMusicClient",
            "QQMusicClient",
            "KuwoMusicClient",
            "KugouMusicClient",
            "MiguMusicClient",
            "BilibiliMusicClient",
        ]
        ordered = prioritized + [s for s in fallback_sources if s not in prioritized]

        tracks: List[Dict[str, Any]] = []
        last_err = ""
        for src in ordered:
            if src not in MusicClientBuilder.REGISTERED_MODULES:
                continue
            try:
                client = self._build_client(src, search_size=20)
                songs = client.parseplaylist(playlist_url)
                if songs:
                    for s in songs:
                        item = self._serialize_song(s)
                        if item:
                            tracks.append(item)
                    if tracks:
                        label = _source_label(src)
                        return {
                            "url": playlist_url,
                            "source": src,
                            "source_label": label,
                            "suggested_name": f"{label}导入歌单",
                            "tracks": tracks,
                            "error": "",
                        }
            except Exception as exc:
                last_err = str(exc)
                continue

        return {
            "url": playlist_url,
            "tracks": [],
            "error": last_err or "未能解析该歌单链接，请确认歌单为公开状态或更换链接格式",
        }

    def resolve_song_for_stream(self, track_id: str) -> Optional[SongInfo]:
        """Return cached SongInfo, or recover playable link by re-searching saved metadata."""
        song = self.get_song_info(track_id)
        if song:
            return song
        saved = storage.find_saved_track(track_id)
        if not saved:
            return None
        query = f"{saved.get('song_name', '')} {saved.get('singers', '')}".strip()
        if not query:
            return None
        preferred_src = saved.get("source")
        candidates = []
        if preferred_src and preferred_src in MusicClientBuilder.REGISTERED_MODULES:
            candidates.append(preferred_src)
        for fallback in ("NeteaseMusicClient", "QQMusicClient", "KuwoMusicClient", "MiguMusicClient"):
            if fallback not in candidates and fallback in MusicClientBuilder.REGISTERED_MODULES:
                candidates.append(fallback)
        for src in candidates[:3]:
            try:
                client = self._build_client(src, search_size=3)
                songs = client.search(keyword=query, num_threadings=2) or []
                for s in songs:
                    if isinstance(s, SongInfo) and s.with_valid_download_url and not s.episodes:
                        with self._lock:
                            self._song_cache[track_id] = s
                        return s
            except Exception:
                continue
        return None

    def get_song_info(self, track_id: str) -> Optional[SongInfo]:
        with self._lock:
            return self._song_cache.get(track_id)

    def get_track_meta(self, track_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            if track_id in self._track_meta:
                return self._track_meta[track_id]
        return storage.find_saved_track(track_id)

    def get_local_path(self, track_id: str) -> Optional[Path]:
        for d in storage.get_downloads():
            if d.get("id") == track_id and d.get("local_path"):
                p = Path(d["local_path"])
                if p.exists():
                    return p
        return None

    @staticmethod
    def _hd_cover_candidates(url: str) -> List[str]:
        """Generate high-resolution cover URL candidates before falling back to original."""
        candidates: List[str] = []
        u = url.strip()
        if not u:
            return candidates

        # Netease Cloud Music: p*.music.126.net/...jpg?param=130y130
        if "music.126.net" in u:
            base = u.split("?", 1)[0]
            candidates.append(f"{base}?param=1000y1000")
            candidates.append(base)
        # Kuwo Music: img*.kuwo.cn/star/albumcover/120/... or wmvpic/324/...
        elif "kuwo.cn" in u:
            for size in ("1000", "500"):
                upgraded = re.sub(r"/(70|100|120|150|200|240|300|320|324)/", f"/{size}/", u)
                if upgraded != u and upgraded not in candidates:
                    candidates.append(upgraded)
            # Also handle _120.jpg / _240.jpg / _324.jpg suffix patterns
            upgraded_suf = re.sub(r"_(70|100|120|150|200|240|300|320|324)\.(jpg|jpeg|png)", r"_1000.\2", u, flags=re.I)
            if upgraded_suf != u and upgraded_suf not in candidates:
                candidates.append(upgraded_suf)
        # QQ Music: y.gtimg.cn/.../T002R150x150M000... or T002R300x300M000...
        elif "gtimg.cn" in u or "qq.com" in u:
            for size in ("800x800", "500x500"):
                upgraded = re.sub(r"T002R\d+x\d+", f"T002R{size}", u)
                if upgraded != u and upgraded not in candidates:
                    candidates.append(upgraded)
        # Kugou Music: /{size}/ or /150/ or /240/
        elif "kugou.com" in u:
            for size in ("1080", "480"):
                upgraded = u.replace("{size}", size)
                upgraded = re.sub(r"/(100|150|200|240)/", f"/{size}/", upgraded)
                if upgraded != u and upgraded not in candidates:
                    candidates.append(upgraded)
        # Migu Music: often has small/medium/large or ?x-oss-process=...
        elif "migu.cn" in u:
            if "?" in u:
                candidates.append(u.split("?", 1)[0])
            upgraded = re.sub(r"/(s|m)/", "/l/", u)
            if upgraded != u and upgraded not in candidates:
                candidates.append(upgraded)

        if u not in candidates:
            candidates.append(u)
        return candidates

    @staticmethod
    def _inspect_image_size(content: bytes) -> Tuple[int, int]:
        try:
            with Image.open(io.BytesIO(content)) as im:
                return im.size
        except Exception:
            return (0, 0)

    def _fetch_itunes_hd_cover(self, song_name: str, singers: str) -> Tuple[Optional[bytes], str]:
        term = f"{song_name} {singers}".strip()
        if not term:
            return None, "image/jpeg"
        for country in ("hk", "us"):
            try:
                resp = self.http_session.get(
                    "https://itunes.apple.com/search",
                    params={"term": term, "entity": "song", "limit": 3, "country": country},
                    timeout=5,
                )
                if resp.status_code != 200:
                    continue
                results = resp.json().get("results") or []
                if not results:
                    continue
                art_url = results[0].get("artworkUrl100") or ""
                if not art_url:
                    continue
                hd_url = re.sub(r"\d+x\d+bb", "1200x1200bb", art_url)
                img_resp = self.http_session.get(hd_url, timeout=6)
                if img_resp.status_code == 200 and len(img_resp.content) > 5000:
                    ctype = img_resp.headers.get("Content-Type", "image/jpeg").split(";")[0].strip().lower()
                    if ctype.startswith("image/"):
                        return img_resp.content, ctype
            except Exception:
                continue
        return None, "image/jpeg"

    def fetch_cover(self, track_id: str) -> Tuple[Optional[bytes], str]:
        with self._lock:
            if track_id in self._cover_cache:
                return self._cover_cache[track_id]

        song = self.get_song_info(track_id)
        meta = self.get_track_meta(track_id)
        url = ""
        song_name = ""
        singers = ""
        headers: Dict[str, str] = {
            "User-Agent": (
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) "
                "AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36"
            )
        }
        if song:
            url = _clean_text(song.cover_url)
            song_name = _clean_text(song.song_name)
            singers = _clean_text(song.singers)
            if song.default_download_headers:
                headers.update(song.default_download_headers)
        if meta:
            url = url or meta.get("raw_cover_url", "")
            song_name = song_name or meta.get("song_name", "")
            singers = singers or meta.get("singers", "")

        best_bytes: Optional[bytes] = None
        best_ctype = "image/jpeg"
        best_min_dim = 0

        if url and url.startswith("http"):
            for candidate in self._hd_cover_candidates(url):
                try:
                    resp = self.http_session.get(candidate, headers=headers, timeout=5, verify=False)
                    if resp.status_code != 200:
                        continue
                    ctype = resp.headers.get("Content-Type", "image/jpeg").split(";")[0].strip().lower()
                    if not ctype.startswith("image/") or len(resp.content) < 1200:
                        continue
                    w, h = self._inspect_image_size(resp.content)
                    min_dim = min(w, h)
                    if min_dim > best_min_dim:
                        best_bytes, best_ctype, best_min_dim = resp.content, ctype, min_dim
                    # Already true HD (>= 600px), no need for fallback
                    if best_min_dim >= 600:
                        break
                except Exception:
                    continue

        # If source cover is missing or low-res (< 600px), upgrade via Apple Music 1200x1200
        if best_min_dim < 600 and song_name:
            it_bytes, it_ctype = self._fetch_itunes_hd_cover(song_name, singers)
            if it_bytes:
                w, h = self._inspect_image_size(it_bytes)
                if min(w, h) > best_min_dim:
                    best_bytes, best_ctype, best_min_dim = it_bytes, it_ctype, min(w, h)

        if not best_bytes:
            return None, "image/png"

        result = (best_bytes, best_ctype)
        with self._lock:
            if len(self._cover_cache) > 120:
                self._cover_cache.pop(next(iter(self._cover_cache)))
            self._cover_cache[track_id] = result
        return result

    def download_track(self, track_id: str) -> Dict[str, Any]:
        # Already downloaded?
        existing_local = self.get_local_path(track_id)
        if existing_local:
            return {
                "status": "done",
                "track_id": track_id,
                "local_path": str(existing_local),
                "message": "已在本地曲库中",
            }

        song = self.get_song_info(track_id)
        meta = self.get_track_meta(track_id)
        if not song or not meta:
            return {"status": "error", "track_id": track_id, "message": "歌曲缓存已失效，请重新搜索后再下载"}

        safe_singer = sanitize_filename(_clean_text(song.singers, "未知歌手"))[:60]
        safe_title = sanitize_filename(_clean_text(song.song_name, "未知歌曲"))[:80]
        ext = _clean_text(song.ext, "mp3").lstrip(".").lower()
        target_name = f"{safe_singer} - {safe_title}.{ext}"
        target_path = DOWNLOADS_DIR / target_name
        idx = 1
        while target_path.exists():
            target_path = DOWNLOADS_DIR / f"{safe_singer} - {safe_title} ({idx}).{ext}"
            idx += 1

        try:
            # Direct HTTP download or HLS via musicdl client
            protocol = _clean_text(song.protocol, "HTTP").upper()
            if protocol == "HLS" or not isinstance(song.download_url, str):
                client = self._build_client(song.source, search_size=5)
                song_copy = SongInfo.fromdict(song.todict())
                song_copy.work_dir = str(DOWNLOADS_DIR)
                song_copy._save_path = str(target_path)
                downloaded = client.download(song_infos=[song_copy], num_threadings=1)
                if not downloaded or not Path(downloaded[0].save_path).exists():
                    raise RuntimeError("musicdl 下载未生成本地文件")
                target_path = Path(downloaded[0].save_path)
            elif song.downloaded_contents:
                target_path.write_bytes(song.downloaded_contents)
            else:
                headers = dict(song.default_download_headers or {})
                headers.setdefault(
                    "User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
                    "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
                )
                cookies = dict(song.default_download_cookies or {})
                resp = self.http_session.get(
                    song.download_url,
                    headers=headers,
                    cookies=cookies,
                    stream=True,
                    timeout=(10, 60),
                )
                resp.raise_for_status()
                with open(target_path, "wb") as fp:
                    for chunk in resp.iter_content(chunk_size=256 * 1024):
                        if chunk:
                            fp.write(chunk)

            # Save lyric file if available
            lyric_path_str = ""
            lyric_text = _clean_text(song.lyric)
            if lyric_text:
                lrc_path = target_path.with_suffix(".lrc")
                try:
                    lrc_path.write_text(lyric_text, encoding="utf-8")
                    lyric_path_str = str(lrc_path.resolve())
                except OSError:
                    pass

            size_bytes = target_path.stat().st_size
            record = dict(meta)
            record["local_path"] = str(target_path.resolve())
            record["lyric_path"] = lyric_path_str
            record["is_downloaded"] = True
            record["file_size_bytes"] = size_bytes
            record["file_size"] = _format_size(size_bytes)
            storage.add_download(record)

            with self._lock:
                if track_id in self._track_meta:
                    self._track_meta[track_id]["is_downloaded"] = True
                    self._track_meta[track_id]["local_path"] = record["local_path"]

            return {
                "status": "done",
                "track_id": track_id,
                "local_path": record["local_path"],
                "file_size": record["file_size"],
                "record": record,
            }
        except Exception as exc:
            if target_path.exists():
                try:
                    target_path.unlink()
                except OSError:
                    pass
            return {"status": "error", "track_id": track_id, "message": f"下载失败: {exc}"}

    def guess_mime(self, ext: str) -> str:
        ext = ext.lstrip(".").lower()
        mapping = {
            "mp3": "audio/mpeg",
            "flac": "audio/flac",
            "m4a": "audio/mp4",
            "aac": "audio/aac",
            "wav": "audio/wav",
            "ogg": "audio/ogg",
            "opus": "audio/opus",
        }
        if ext in mapping:
            return mapping[ext]
        guessed, _ = mimetypes.guess_type(f"track.{ext}")
        return guessed or "audio/mpeg"

    # -------------------------------------------------------------------
    # Cross-Source Fallback Lyric Fetch & Auto Duration Alignment
    # -------------------------------------------------------------------
    @staticmethod
    def _parse_lrc_lines(lrc_text: str) -> List[Tuple[float, str]]:
        if not lrc_text:
            return []
        out: List[Tuple[float, str]] = []
        ts_re = re.compile(r"\[(\d{1,2}):(\d{1,2})(?:\.(\d{1,3}))?\]")
        for line in lrc_text.splitlines():
            matches = list(ts_re.finditer(line))
            text = ts_re.sub("", line).strip()
            if not matches or not text:
                continue
            for m in matches:
                mins = int(m.group(1))
                secs = int(m.group(2))
                ms = int((m.group(3) or "0").ljust(3, "0"))
                out.append((mins * 60.0 + secs + ms / 1000.0, text))
        out.sort(key=lambda x: x[0])
        return out

    @classmethod
    def _align_lrc_to_duration(cls, lrc_text: str, source_dur_s: int, target_dur_s: int) -> str:
        parsed = cls._parse_lrc_lines(lrc_text)
        if not parsed:
            return lrc_text
        if target_dur_s <= 0 or source_dur_s <= 0:
            return lrc_text
        diff_s = target_dur_s - source_dur_s
        if abs(diff_s) < 2 or abs(diff_s) > 20:
            return lrc_text
        max_s = max(1.0, float(target_dur_s - 1))
        lines = []
        for t, text in parsed:
            nt = max(0.0, min(max_s, t + diff_s))
            m = int(nt // 60)
            s = nt % 60.0
            lines.append(f"[{m:02d}:{s:05.2f}]{text}")
        return "\n".join(lines)

    def fetch_aligned_lyric(self, track_id: str, duration_s: int = 0) -> Dict[str, Any]:
        meta = self.get_track_meta(track_id)
        song = self.get_song_info(track_id)
        existing_lrc = _clean_text(song.lyric) if song else ""
        if not existing_lrc and meta:
            existing_lrc = _clean_text(meta.get("lyric"))
        if len(self._parse_lrc_lines(existing_lrc)) >= 3:
            return {"lyric": existing_lrc, "source": "original"}

        song_name = _clean_text(song.song_name) if song else _clean_text((meta or {}).get("song_name"))
        singers = _clean_text(song.singers) if song else _clean_text((meta or {}).get("singers"))
        target_dur = duration_s or (song.duration_s if song and song.duration_s else int((meta or {}).get("duration_s") or 0))
        if not song_name:
            return {"lyric": "", "source": ""}

        clean_name = re.sub(r"\s*[\(（\[【].*?[\)）\]】]\s*", " ", song_name).strip() or song_name
        query = f"{clean_name} {singers}".strip()
        lrc_cache_key = f"{query.lower()}|{target_dur}"
        with self._lock:
            cached_lrc = self._lyric_cache.get(lrc_cache_key)
            if cached_lrc and (time.time() - cached_lrc[0]) < 1800.0:
                return cached_lrc[1]

        ua_headers = {
            "User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/134.0.0.0 Safari/537.36"
        }

        def _query_netease() -> List[Tuple[int, str, str, int]]:
            out: List[Tuple[int, str, str, int]] = []
            try:
                r = self.http_session.post(
                    "https://music.163.com/api/cloudsearch/pc",
                    data={"s": query, "type": 1, "limit": 5, "offset": 0},
                    headers={**ua_headers, "Referer": "https://music.163.com/"},
                    timeout=5,
                    verify=False,
                )
                for item in (r.json().get("result") or {}).get("songs") or []:
                    sid = str(item.get("id") or "")
                    if not sid:
                        continue
                    dur = int((item.get("dt") or 0) / 1000)
                    diff = abs(dur - target_dur) if (target_dur > 0 and dur > 0) else 5
                    bonus = 100 if clean_name.lower() in str(item.get("name") or "").lower() else 0
                    out.append((bonus - diff * 3, "netease", sid, dur))
            except Exception:
                pass
            return out

        def _query_kuwo() -> List[Tuple[int, str, str, int]]:
            out: List[Tuple[int, str, str, int]] = []
            try:
                r = self.http_session.get(
                    "http://www.kuwo.cn/search/searchMusicBykeyWord",
                    params={
                        "vipver": "1", "client": "kt", "ft": "music", "cluster": "0",
                        "strategy": "2012", "encoding": "utf8", "rformat": "json",
                        "mobi": "1", "pn": "0", "rn": "5", "all": query,
                    },
                    headers=ua_headers,
                    timeout=5,
                    verify=False,
                )
                txt = r.text
                try:
                    data = r.json()
                except Exception:
                    import json
                    data = json.loads(txt.replace("'", '"'))
                for item in data.get("abslist") or []:
                    rid = str(item.get("MUSICRID") or "").removeprefix("MUSIC_")
                    if not rid:
                        continue
                    dur = int(float(item.get("DURATION") or 0))
                    diff = abs(dur - target_dur) if (target_dur > 0 and dur > 0) else 5
                    bonus = 100 if clean_name.lower() in str(item.get("SONGNAME") or "").lower() else 0
                    out.append((bonus - diff * 3, "kuwo", rid, dur))
            except Exception:
                pass
            return out

        # Query Netease & Kuwo in parallel
        fut_wy = self._search_pool.submit(_query_netease)
        fut_kw = self._search_pool.submit(_query_kuwo)
        candidates: List[Tuple[int, str, str, int]] = []
        for f in (fut_wy, fut_kw):
            try:
                candidates.extend(f.result(timeout=6))
            except Exception:
                pass

        candidates.sort(key=lambda x: x[0], reverse=True)
        for _, src_kind, rid, src_dur in candidates[:4]:
            raw_lrc = ""
            try:
                if src_kind == "netease":
                    lr = self.http_session.get(
                        f"https://music.163.com/api/song/lyric?id={rid}&lv=1&kv=1&tv=-1",
                        headers={**ua_headers, "Referer": "https://music.163.com/"},
                        timeout=5,
                        verify=False,
                    )
                    raw_lrc = (lr.json().get("lrc") or {}).get("lyric") or ""
                else:
                    lr = self.http_session.get(
                        f"http://m.kuwo.cn/newh5/singles/songinfoandlrc?musicId={rid}",
                        headers=ua_headers,
                        timeout=5,
                        verify=False,
                    )
                    lrc_list = (lr.json().get("data") or {}).get("lrclist") or []
                    parts = []
                    for row in lrc_list:
                        sec = float(row.get("time") or 0)
                        line_txt = str(row.get("lineLyric") or "").strip()
                        if line_txt:
                            parts.append(f"[{int(sec // 60):02d}:{sec % 60.0:05.2f}]{line_txt}")
                    raw_lrc = "\n".join(parts)
            except Exception:
                continue

            if len(self._parse_lrc_lines(raw_lrc)) >= 3:
                aligned = self._align_lrc_to_duration(raw_lrc, src_dur, target_dur)
                res_obj = {"lyric": aligned, "source": src_kind}
                with self._lock:
                    if len(self._lyric_cache) > 120:
                        self._lyric_cache.pop(next(iter(self._lyric_cache)))
                    self._lyric_cache[lrc_cache_key] = (time.time(), res_obj)
                    if track_id in self._track_meta:
                        self._track_meta[track_id]["lyric"] = aligned
                        self._track_meta[track_id]["has_lyric"] = True
                    if track_id in self._song_cache:
                        self._song_cache[track_id].lyric = aligned
                return res_obj

        return {"lyric": existing_lrc, "source": ""}


music_service = MusicService()
