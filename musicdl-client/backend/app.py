from __future__ import annotations

import asyncio
import json
import os
import subprocess
from pathlib import Path
from typing import Any, Dict, List, Optional

import requests
import urllib3
from fastapi import FastAPI, HTTPException, Query, Request
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import FileResponse, JSONResponse, Response, StreamingResponse
from fastapi.staticfiles import StaticFiles
from pydantic import BaseModel

urllib3.disable_warnings(urllib3.exceptions.InsecureRequestWarning)

from .cloud_sync import APPS_SCRIPT_TEMPLATE, pull_from_drive, upload_to_drive
from .music_service import music_service
from .storage import DOWNLOADS_DIR, RESOURCE_DIR, storage

FRONTEND_DIR = RESOURCE_DIR / "frontend"

app = FastAPI(title="MusicDL Studio", version="1.0.0")

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


class SettingsPayload(BaseModel):
    sources: Optional[List[str]] = None
    search_size_per_source: Optional[int] = None
    close_action: Optional[str] = None
    theme: Optional[str] = None


class PlaylistPayload(BaseModel):
    url: str
    platform: Optional[str] = None
    sources: Optional[List[str]] = None


class TrackPayload(BaseModel):
    track: Dict[str, Any]


class CollectionCreatePayload(BaseModel):
    name: str
    description: str = ""
    source_platform: str = ""
    source_url: str = ""
    tracks: Optional[List[Dict[str, Any]]] = None


class CollectionRenamePayload(BaseModel):
    name: str


class CloudConfigPayload(BaseModel):
    apps_script_url: Optional[str] = None
    secret_token: Optional[str] = None


class CloudPullPayload(BaseModel):
    strategy: str = "merge"


@app.get("/api/health")
async def health():
    return {"status": "ok", "downloads_dir": str(DOWNLOADS_DIR)}


@app.get("/api/sources")
async def get_sources():
    return {
        "sources": music_service.list_sources(),
        "settings": storage.get_settings(),
    }


@app.post("/api/settings")
async def update_settings(payload: SettingsPayload):
    updates: Dict[str, Any] = {}
    if payload.sources is not None:
        updates["sources"] = payload.sources
    if payload.search_size_per_source is not None:
        updates["search_size_per_source"] = max(1, min(20, payload.search_size_per_source))
    if payload.close_action in ("ask", "tray", "exit"):
        updates["close_action"] = payload.close_action
    if payload.theme in ("dark", "light", "ocean", "aesthetic"):
        updates["theme"] = payload.theme
    return {"settings": storage.update_settings(updates)}


@app.get("/api/search")
async def search_music(
    q: str = Query(..., min_length=1),
    sources: Optional[str] = Query(default=None),
    limit: Optional[int] = Query(default=None, ge=1, le=20),
):
    source_list = (
        [s.strip() for s in sources.split(",") if s.strip()]
        if sources
        else storage.get_settings().get("sources")
    )
    search_size = limit or storage.get_settings().get("search_size_per_source", 5)
    data = await asyncio.to_thread(music_service.search, q, source_list, search_size)
    return data


@app.get("/api/search/stream")
async def search_music_stream(
    q: str = Query(..., min_length=1),
    sources: Optional[str] = Query(default=None),
    limit: Optional[int] = Query(default=None, ge=1, le=20),
):
    source_list = (
        [s.strip() for s in sources.split(",") if s.strip()]
        if sources
        else storage.get_settings().get("sources")
    )
    search_size = limit or storage.get_settings().get("search_size_per_source", 5)

    loop = asyncio.get_running_loop()
    queue: asyncio.Queue = asyncio.Queue()

    def _producer():
        try:
            for ev in music_service.search_iter(q, source_list, search_size):
                loop.call_soon_threadsafe(queue.put_nowait, ev)
        except Exception as exc:
            loop.call_soon_threadsafe(queue.put_nowait, {"type": "error", "error": str(exc)})
        finally:
            loop.call_soon_threadsafe(queue.put_nowait, None)

    loop.run_in_executor(None, _producer)

    async def event_gen():
        while True:
            ev = await queue.get()
            if ev is None:
                break
            yield f"data: {json.dumps(ev, ensure_ascii=False)}\n\n"

    return StreamingResponse(
        event_gen(),
        media_type="text/event-stream",
        headers={
            "Cache-Control": "no-cache",
            "Connection": "keep-alive",
            "X-Accel-Buffering": "no",
        },
    )


@app.post("/api/playlist/parse")
async def parse_playlist(payload: PlaylistPayload):
    data = await asyncio.to_thread(
        music_service.parse_playlist, payload.url, payload.sources, payload.platform
    )
    return data


@app.get("/api/cover/{track_id}")
async def get_cover(track_id: str):
    content, ctype = await asyncio.to_thread(music_service.fetch_cover, track_id)
    if not content:
        raise HTTPException(status_code=404, detail="Cover not found")
    return Response(
        content=content,
        media_type=ctype,
        headers={"Cache-Control": "public, max-age=86400"},
    )


@app.get("/api/lyric/{track_id}")
async def get_aligned_lyric(track_id: str, duration_s: int = Query(default=0, ge=0)):
    return await asyncio.to_thread(music_service.fetch_aligned_lyric, track_id, duration_s)


def _normalize_audio_mime(raw_ctype: str, fallback_mime: str) -> str:
    ctype = (raw_ctype or "").split(";")[0].strip().lower()
    if not ctype or "octet-stream" in ctype or ctype.startswith("text/"):
        return fallback_mime
    if ctype == "audio/x-flac":
        return "audio/flac"
    if ctype == "audio/x-m4a":
        return "audio/mp4"
    return ctype


@app.get("/api/stream/{track_id}")
async def stream_audio(track_id: str, request: Request):
    # 1. Local file if already downloaded
    local_path = music_service.get_local_path(track_id)
    if local_path and local_path.exists():
        mime = music_service.guess_mime(local_path.suffix)
        return FileResponse(path=str(local_path), media_type=mime)

    # 2. Cached SongInfo or auto-recover from saved metadata
    song = await asyncio.to_thread(music_service.resolve_song_for_stream, track_id)
    if not song:
        raise HTTPException(status_code=404, detail="歌曲链接已过期，请重新搜索")

    mime = music_service.guess_mime(song.ext or "mp3")

    if song.downloaded_contents:
        return Response(content=song.downloaded_contents, media_type=mime)

    if not isinstance(song.download_url, str) or not song.download_url.startswith("http"):
        raise HTTPException(status_code=400, detail="当前音源暂不支持在线流式试听，请尝试下载播放")

    headers = dict(song.default_download_headers or {})
    headers.setdefault(
        "User-Agent",
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
        "(KHTML, like Gecko) Chrome/126.0.0.0 Safari/537.36",
    )
    range_header = request.headers.get("range")
    cookies = dict(song.default_download_cookies or {})

    def _open_upstream():
        req_headers = dict(headers)
        if range_header:
            req_headers["Range"] = range_header
        sess = music_service.http_session
        resp = sess.get(
            song.download_url,
            headers=req_headers,
            cookies=cookies,
            stream=True,
            timeout=(8, 30),
            verify=False,
            allow_redirects=True,
        )
        # If upstream rejects Range header (e.g. 403/416/500), retry without Range
        if range_header and resp.status_code >= 400:
            resp.close()
            req_headers.pop("Range", None)
            resp = sess.get(
                song.download_url,
                headers=req_headers,
                cookies=cookies,
                stream=True,
                timeout=(8, 30),
                verify=False,
                allow_redirects=True,
            )
        return resp

    try:
        upstream_resp = await asyncio.to_thread(_open_upstream)
    except Exception as exc:
        raise HTTPException(status_code=502, detail=f"音频流连接失败: {exc}")

    if upstream_resp.status_code >= 400:
        status_code = upstream_resp.status_code
        upstream_resp.close()
        raise HTTPException(status_code=502, detail=f"上游音频源返回 {status_code}")

    resp_headers: Dict[str, str] = {"Accept-Ranges": "bytes"}
    for h in ("Content-Length", "Content-Range", "Accept-Ranges"):
        val = upstream_resp.headers.get(h)
        if val:
            resp_headers[h] = val

    content_type = _normalize_audio_mime(upstream_resp.headers.get("Content-Type", ""), mime)

    def body_iter():
        try:
            for chunk in upstream_resp.iter_content(chunk_size=131072):
                if chunk:
                    yield chunk
        finally:
            upstream_resp.close()

    return StreamingResponse(
        body_iter(),
        status_code=upstream_resp.status_code,
        media_type=content_type,
        headers=resp_headers,
    )


@app.post("/api/download/{track_id}")
async def download_track(track_id: str):
    result = await asyncio.to_thread(music_service.download_track, track_id)
    if result.get("status") == "error":
        return JSONResponse(status_code=400, content=result)
    return result


@app.get("/api/downloads")
async def list_downloads():
    await asyncio.to_thread(music_service._scan_existing_downloads)
    return {"tracks": storage.get_downloads(), "downloads_dir": str(DOWNLOADS_DIR)}


@app.delete("/api/downloads/{track_id}")
async def delete_download(track_id: str):
    ok = storage.remove_download(track_id)
    return {"deleted": ok, "tracks": storage.get_downloads()}


@app.post("/api/downloads/open-folder")
async def open_downloads_folder():
    try:
        if os.name == "nt":
            os.startfile(str(DOWNLOADS_DIR))  # type: ignore[attr-defined]
        else:
            subprocess.Popen(["xdg-open", str(DOWNLOADS_DIR)])
        return {"ok": True, "path": str(DOWNLOADS_DIR)}
    except Exception as exc:
        return JSONResponse(status_code=500, content={"ok": False, "error": str(exc)})


@app.get("/api/favorites")
async def list_favorites():
    return {"tracks": storage.get_favorites()}


@app.post("/api/favorites/toggle")
async def toggle_favorite(payload: TrackPayload):
    return storage.toggle_favorite(payload.track)


@app.get("/api/collections")
async def list_collections():
    return {"collections": storage.list_collections()}


@app.post("/api/collections")
async def create_collection(payload: CollectionCreatePayload):
    col = storage.create_collection(
        name=payload.name,
        description=payload.description,
        source_platform=payload.source_platform,
        source_url=payload.source_url,
        tracks=payload.tracks,
    )
    return {"collection": col, "collections": storage.list_collections()}


@app.patch("/api/collections/{col_id}")
async def rename_collection(col_id: str, payload: CollectionRenamePayload):
    col = storage.rename_collection(col_id, payload.name)
    if not col:
        raise HTTPException(status_code=404, detail="收藏夹不存在")
    return {"collection": col, "collections": storage.list_collections()}


@app.delete("/api/collections/{col_id}")
async def delete_collection(col_id: str):
    ok = storage.delete_collection(col_id)
    return {"deleted": ok, "collections": storage.list_collections()}


@app.post("/api/collections/{col_id}/tracks")
async def add_track_to_collection(col_id: str, payload: TrackPayload):
    col = storage.add_track_to_collection(col_id, payload.track)
    if not col:
        raise HTTPException(status_code=404, detail="收藏夹不存在")
    return {"collection": col, "collections": storage.list_collections()}


@app.delete("/api/collections/{col_id}/tracks/{track_id}")
async def remove_track_from_collection(col_id: str, track_id: str):
    col = storage.remove_track_from_collection(col_id, track_id)
    if not col:
        raise HTTPException(status_code=404, detail="收藏夹不存在")
    return {"collection": col, "collections": storage.list_collections()}


@app.get("/api/history")
async def list_history():
    return {"tracks": storage.get_history()}


@app.post("/api/history")
async def record_history(payload: TrackPayload):
    storage.add_history(payload.track)
    return {"ok": True}


@app.delete("/api/history")
async def clear_history():
    storage.clear_history()
    return {"ok": True}


@app.get("/api/cloud/config")
async def get_cloud_config():
    return {
        "config": storage.get_cloud_sync(),
        "stats": {
            "favorites_count": len(storage.get_favorites()),
            "collections_count": len(storage.list_collections()),
        },
        "script_template": APPS_SCRIPT_TEMPLATE,
    }


@app.post("/api/cloud/config")
async def update_cloud_config(payload: CloudConfigPayload):
    updates: Dict[str, Any] = {}
    if payload.apps_script_url is not None:
        updates["apps_script_url"] = payload.apps_script_url.strip()
    if payload.secret_token is not None:
        updates["secret_token"] = payload.secret_token.strip()
    config = storage.update_cloud_sync(updates)
    return {"config": config}


@app.post("/api/cloud/upload")
async def cloud_upload():
    config = storage.get_cloud_sync()
    try:
        result = await asyncio.to_thread(
            upload_to_drive,
            config.get("apps_script_url", ""),
            config.get("secret_token", ""),
        )
    except Exception as exc:
        return JSONResponse(
            status_code=400,
            content={"ok": False, "error": str(exc), "detail": str(exc)},
        )
    return {
        **result,
        "config": storage.get_cloud_sync(),
    }


@app.post("/api/cloud/pull")
async def cloud_pull(payload: CloudPullPayload):
    config = storage.get_cloud_sync()
    strategy = "overwrite" if payload.strategy == "overwrite" else "merge"
    try:
        result = await asyncio.to_thread(
            pull_from_drive,
            config.get("apps_script_url", ""),
            config.get("secret_token", ""),
            strategy,
        )
    except Exception as exc:
        return JSONResponse(
            status_code=400,
            content={"ok": False, "error": str(exc), "detail": str(exc)},
        )
    return {
        **result,
        "favorites": storage.get_favorites(),
        "collections": storage.list_collections(),
        "config": storage.get_cloud_sync(),
    }


if FRONTEND_DIR.exists():
    app.mount("/static", StaticFiles(directory=str(FRONTEND_DIR)), name="static")


@app.get("/")
async def index():
    index_file = FRONTEND_DIR / "index.html"
    if not index_file.exists():
        return JSONResponse({"message": "Frontend not built yet."})
    return FileResponse(str(index_file))


@app.get("/desktop-lyric")
async def desktop_lyric_page():
    lyric_file = FRONTEND_DIR / "desktop_lyric.html"
    if not lyric_file.exists():
        raise HTTPException(status_code=404, detail="Desktop lyric UI not found")
    return FileResponse(str(lyric_file))
