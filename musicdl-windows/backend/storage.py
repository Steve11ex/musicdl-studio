from __future__ import annotations

import json
import sys
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Dict, List, Optional

if getattr(sys, "frozen", False):
    APP_DIR = Path(sys.executable).resolve().parent
    RESOURCE_DIR = Path(getattr(sys, "_MEIPASS", APP_DIR))
else:
    APP_DIR = Path(__file__).resolve().parent.parent
    RESOURCE_DIR = APP_DIR

BASE_DIR = APP_DIR
DATA_DIR = APP_DIR / "data"
DOWNLOADS_DIR = APP_DIR / "downloads"
DATA_DIR.mkdir(parents=True, exist_ok=True)
DOWNLOADS_DIR.mkdir(parents=True, exist_ok=True)

STATE_FILE = DATA_DIR / "user_state.json"

DEFAULT_STATE: Dict[str, Any] = {
    "favorites": [],
    "collections": [],
    "history": [],
    "downloads": [],
    "settings": {
        "sources": [
            "KuwoMusicClient",
            "MiguMusicClient",
            "NeteaseMusicClient",
            "QQMusicClient",
        ],
        "search_size_per_source": 5,
        "close_action": "ask",
        "theme": "dark",
    },
    "cloud_sync": {
        "apps_script_url": "",
        "secret_token": "",
        "last_sync_at": 0,
        "last_sync_summary": "",
    },
}


class LocalStorage:
    def __init__(self) -> None:
        self._lock = threading.RLock()
        self._state: Dict[str, Any] = self._load()

    def _load(self) -> Dict[str, Any]:
        if not STATE_FILE.exists():
            return json.loads(json.dumps(DEFAULT_STATE))
        try:
            data = json.loads(STATE_FILE.read_text(encoding="utf-8"))
            merged = json.loads(json.dumps(DEFAULT_STATE))
            for k in ("favorites", "collections", "history", "downloads"):
                if isinstance(data.get(k), list):
                    merged[k] = data[k]
            if isinstance(data.get("settings"), dict):
                merged["settings"].update(data["settings"])
            if isinstance(data.get("cloud_sync"), dict):
                merged["cloud_sync"].update(data["cloud_sync"])
            return merged
        except Exception:
            return json.loads(json.dumps(DEFAULT_STATE))

    def _save(self) -> None:
        tmp = STATE_FILE.with_suffix(".tmp")
        tmp.write_text(
            json.dumps(self._state, ensure_ascii=False, indent=2),
            encoding="utf-8",
        )
        tmp.replace(STATE_FILE)

    # Settings
    def get_settings(self) -> Dict[str, Any]:
        with self._lock:
            return dict(self._state["settings"])

    def update_settings(self, updates: Dict[str, Any]) -> Dict[str, Any]:
        with self._lock:
            self._state["settings"].update(updates)
            self._save()
            return dict(self._state["settings"])

    # Cloud Sync Settings & Payloads
    def get_cloud_sync(self) -> Dict[str, Any]:
        with self._lock:
            return dict(self._state["cloud_sync"])

    def update_cloud_sync(self, updates: Dict[str, Any]) -> Dict[str, Any]:
        with self._lock:
            self._state["cloud_sync"].update(updates)
            self._save()
            return dict(self._state["cloud_sync"])

    def export_sync_payload(self) -> Dict[str, Any]:
        return {
            "version": 1,
            "exported_at": int(time.time()),
            "favorites": self.get_favorites(),
            "collections": self.list_collections(),
        }

    def import_sync_payload(
        self, payload: Dict[str, Any], strategy: str = "merge"
    ) -> Dict[str, Any]:
        with self._lock:
            data = payload if isinstance(payload, dict) else {}
            incoming_favs = [
                dict(t) for t in (data.get("favorites") or []) if isinstance(t, dict)
            ]
            incoming_cols: List[Dict[str, Any]] = []
            for col in data.get("collections") or []:
                if isinstance(col, dict):
                    item = dict(col)
                    item["tracks"] = [
                        dict(t)
                        for t in (col.get("tracks") or [])
                        if isinstance(t, dict)
                    ]
                    incoming_cols.append(item)

            if strategy == "overwrite":
                self._state["favorites"] = incoming_favs
                self._state["collections"] = incoming_cols
            else:
                # Merge favorites by id: keep existing, append unseen.
                favs = self._state["favorites"]
                seen_fav_ids = {
                    t.get("id") for t in favs if t.get("id") is not None
                }
                for t in incoming_favs:
                    tid = t.get("id")
                    if tid is not None and tid in seen_fav_ids:
                        continue
                    favs.append(t)
                    if tid is not None:
                        seen_fav_ids.add(tid)

                # Merge collections by id (or name when id differs).
                cols = self._state["collections"]
                for inc in incoming_cols:
                    target = None
                    inc_id = inc.get("id")
                    if inc_id:
                        for c in cols:
                            if c.get("id") == inc_id:
                                target = c
                                break
                    if target is None:
                        inc_name = (inc.get("name") or "").strip()
                        if inc_name:
                            for c in cols:
                                if (c.get("name") or "").strip() == inc_name:
                                    target = c
                                    break
                    if target is None:
                        cols.append(inc)
                        continue
                    target_tracks = target.setdefault("tracks", [])
                    seen_track_ids = {
                        t.get("id")
                        for t in target_tracks
                        if t.get("id") is not None
                    }
                    for t in inc.get("tracks") or []:
                        tid = t.get("id")
                        if tid is not None and tid in seen_track_ids:
                            continue
                        target_tracks.append(t)
                        if tid is not None:
                            seen_track_ids.add(tid)

            self._save()
            return {
                "favorites_count": len(self._state["favorites"]),
                "collections_count": len(self._state["collections"]),
            }

    # Favorites
    def get_favorites(self) -> List[Dict[str, Any]]:
        with self._lock:
            return list(self._state["favorites"])

    def toggle_favorite(self, track: Dict[str, Any]) -> Dict[str, Any]:
        with self._lock:
            tid = track.get("id")
            existing = [t for t in self._state["favorites"] if t.get("id") == tid]
            if existing:
                self._state["favorites"] = [
                    t for t in self._state["favorites"] if t.get("id") != tid
                ]
                liked = False
            else:
                item = dict(track)
                item["liked_at"] = int(time.time())
                self._state["favorites"].insert(0, item)
                liked = True
            self._save()
            return {"liked": liked, "favorites": list(self._state["favorites"])}

    # Custom Collections / Imported Playlists
    def list_collections(self) -> List[Dict[str, Any]]:
        with self._lock:
            return list(self._state["collections"])

    def get_collection(self, col_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            for col in self._state["collections"]:
                if col.get("id") == col_id:
                    return dict(col)
            return None

    def create_collection(
        self,
        name: str,
        description: str = "",
        source_platform: str = "",
        source_url: str = "",
        tracks: Optional[List[Dict[str, Any]]] = None,
    ) -> Dict[str, Any]:
        with self._lock:
            col = {
                "id": "col_" + uuid.uuid4().hex[:10],
                "name": name.strip() or "未命名收藏夹",
                "description": description.strip(),
                "source_platform": source_platform,
                "source_url": source_url,
                "created_at": int(time.time()),
                "tracks": list(tracks or []),
            }
            self._state["collections"].insert(0, col)
            self._save()
            return dict(col)

    def rename_collection(self, col_id: str, new_name: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            for col in self._state["collections"]:
                if col.get("id") == col_id:
                    col["name"] = new_name.strip() or col["name"]
                    self._save()
                    return dict(col)
            return None

    def delete_collection(self, col_id: str) -> bool:
        with self._lock:
            before = len(self._state["collections"])
            self._state["collections"] = [
                c for c in self._state["collections"] if c.get("id") != col_id
            ]
            if len(self._state["collections"]) != before:
                self._save()
                return True
            return False

    def add_track_to_collection(self, col_id: str, track: Dict[str, Any]) -> Optional[Dict[str, Any]]:
        with self._lock:
            for col in self._state["collections"]:
                if col.get("id") == col_id:
                    tid = track.get("id")
                    if not any(t.get("id") == tid for t in col["tracks"]):
                        item = dict(track)
                        item["added_at"] = int(time.time())
                        col["tracks"].insert(0, item)
                        self._save()
                    return dict(col)
            return None

    def remove_track_from_collection(self, col_id: str, track_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            for col in self._state["collections"]:
                if col.get("id") == col_id:
                    col["tracks"] = [t for t in col["tracks"] if t.get("id") != track_id]
                    self._save()
                    return dict(col)
            return None

    # Lookup any saved track metadata across favorites, collections, history, downloads
    def find_saved_track(self, track_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            for group in (self._state["downloads"], self._state["favorites"], self._state["history"]):
                for t in group:
                    if t.get("id") == track_id:
                        return dict(t)
            for col in self._state["collections"]:
                for t in col.get("tracks", []):
                    if t.get("id") == track_id:
                        return dict(t)
            return None

    # History
    def get_history(self) -> List[Dict[str, Any]]:
        with self._lock:
            return list(self._state["history"])

    def add_history(self, track: Dict[str, Any]) -> None:
        with self._lock:
            tid = track.get("id")
            self._state["history"] = [
                t for t in self._state["history"] if t.get("id") != tid
            ]
            item = dict(track)
            item["played_at"] = int(time.time())
            self._state["history"].insert(0, item)
            self._state["history"] = self._state["history"][:100]
            self._save()

    def clear_history(self) -> None:
        with self._lock:
            self._state["history"] = []
            self._save()

    # Downloads
    def get_downloads(self) -> List[Dict[str, Any]]:
        with self._lock:
            valid = []
            changed = False
            for item in self._state["downloads"]:
                p = item.get("local_path")
                if p and Path(p).exists():
                    valid.append(item)
                else:
                    changed = True
            if changed:
                self._state["downloads"] = valid
                self._save()
            return list(valid)

    def add_download(self, record: Dict[str, Any]) -> None:
        with self._lock:
            path = record.get("local_path")
            self._state["downloads"] = [
                d for d in self._state["downloads"] if d.get("local_path") != path
            ]
            item = dict(record)
            item["downloaded_at"] = int(time.time())
            self._state["downloads"].insert(0, item)
            self._save()

    def remove_download(self, track_id: str) -> bool:
        with self._lock:
            before = len(self._state["downloads"])
            removed_items = [
                d for d in self._state["downloads"] if d.get("id") == track_id
            ]
            self._state["downloads"] = [
                d for d in self._state["downloads"] if d.get("id") != track_id
            ]
            if len(self._state["downloads"]) != before:
                for item in removed_items:
                    for key in ("local_path", "lyric_path"):
                        p = item.get(key)
                        if p and Path(p).exists():
                            try:
                                Path(p).unlink()
                            except OSError:
                                pass
                self._save()
                return True
            return False


storage = LocalStorage()
