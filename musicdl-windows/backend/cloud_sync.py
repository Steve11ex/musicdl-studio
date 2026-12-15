from __future__ import annotations

import time
from typing import Any, Dict

import requests

from .storage import storage

APPS_SCRIPT_TEMPLATE = r"""const FOLDER_NAME = 'MusicDL Studio';
const FILE_NAME = 'musicdl_cloud_sync.json';
// Optional: set a shared secret here, then enter the same token in MusicDL Studio.
const SECRET_TOKEN = '';

function verifyToken_(e, body) {
  if (!SECRET_TOKEN) return true;
  var queryToken = (e && e.parameter && e.parameter.token) || '';
  var bodyToken = (body && body.token) || '';
  var headerToken = '';
  if (e && e.postData && e.postData.headers) {
    for (var key in e.postData.headers) {
      if (String(key).toLowerCase() === 'x-sync-token') {
        headerToken = e.postData.headers[key];
        break;
      }
    }
  }
  return String(queryToken) === SECRET_TOKEN
    || String(bodyToken) === SECRET_TOKEN
    || String(headerToken) === SECRET_TOKEN;
}

function json_(obj) {
  return ContentService
    .createTextOutput(JSON.stringify(obj))
    .setMimeType(ContentService.MimeType.JSON);
}

function getFolder_() {
  var it = DriveApp.getFoldersByName(FOLDER_NAME);
  return it.hasNext() ? it.next() : DriveApp.createFolder(FOLDER_NAME);
}

function doGet(e) {
  try {
    if (!verifyToken_(e, null)) {
      return json_({ ok: false, error: 'unauthorized' });
    }
    var folder = getFolder_();
    var files = folder.getFilesByName(FILE_NAME);
    if (!files.hasNext()) {
      return json_({ version: 1, exported_at: 0, favorites: [], collections: [] });
    }
    var file = files.next();
    var raw = file.getBlob().getDataAsString();
    return json_(raw ? JSON.parse(raw) : { version: 1, favorites: [], collections: [] });
  } catch (err) {
    return json_({ ok: false, error: String(err) });
  }
}

function doPost(e) {
  try {
    var body = {};
    if (e && e.postData && e.postData.contents) {
      try {
        body = JSON.parse(e.postData.contents);
      } catch (parseErr) {
        body = {};
      }
    }
    if (!verifyToken_(e, body)) {
      return json_({ ok: false, error: 'unauthorized' });
    }
    var payload = (body && body.payload) ? body.payload : body;
    if (!payload || typeof payload !== 'object'
        || (payload.favorites === undefined && payload.collections === undefined)) {
      return json_({ ok: false, error: 'invalid payload' });
    }
    var folder = getFolder_();
    var files = folder.getFilesByName(FILE_NAME);
    var file = files.hasNext()
      ? files.next()
      : folder.createFile(FILE_NAME, '{}', MimeType.JSON);
    file.setContent(JSON.stringify(payload));
    return json_({
      ok: true,
      updated_at: Math.floor(Date.now() / 1000),
      file_id: file.getId()
    });
  } catch (err) {
    return json_({ ok: false, error: String(err) });
  }
}
"""


def _validate_url(url: str) -> str:
    cleaned = (url or "").strip()
    if not cleaned:
        raise ValueError("请先配置 Google Apps Script Web App URL")
    if not cleaned.startswith(("http://", "https://")):
        raise ValueError("Google Apps Script Web App URL 格式无效")
    return cleaned


def _parse_response(resp: requests.Response, action: str) -> Any:
    if resp.status_code >= 400:
        detail = f"HTTP {resp.status_code}"
        try:
            data = resp.json()
            if isinstance(data, dict):
                detail = data.get("error") or data.get("detail") or detail
        except ValueError:
            pass
        raise RuntimeError(f"{action}: {detail}")
    try:
        return resp.json()
    except ValueError as exc:
        raise RuntimeError(f"{action}: 返回内容不是有效的 JSON") from exc


def upload_to_drive(apps_script_url: str, secret_token: str = "") -> Dict[str, Any]:
    url = _validate_url(apps_script_url)
    payload = storage.export_sync_payload()
    try:
        resp = requests.post(
            url,
            json={"token": secret_token or "", "payload": payload},
            allow_redirects=True,
            timeout=20,
        )
    except requests.RequestException as exc:
        raise RuntimeError(f"上传失败: {exc}") from exc

    data = _parse_response(resp, "上传失败")
    if isinstance(data, dict) and data.get("ok") is False:
        err = data.get("error") or "脚本返回失败"
        if str(err).lower() == "unauthorized":
            err = "安全口令无效"
        raise RuntimeError(f"上传失败: {err}")

    now = int(time.time())
    summary = (
        f"上传 {len(payload['favorites'])} 首喜欢 · "
        f"{len(payload['collections'])} 个收藏夹"
    )
    updated = storage.update_cloud_sync(
        {"last_sync_at": now, "last_sync_summary": summary}
    )
    return {
        "ok": True,
        "updated_at": data.get("updated_at", now) if isinstance(data, dict) else now,
        "file_id": data.get("file_id", "") if isinstance(data, dict) else "",
        "last_sync_at": updated["last_sync_at"],
        "last_sync_summary": updated["last_sync_summary"],
        "favorites_count": len(payload["favorites"]),
        "collections_count": len(payload["collections"]),
    }


def pull_from_drive(
    apps_script_url: str,
    secret_token: str = "",
    strategy: str = "merge",
) -> Dict[str, Any]:
    url = _validate_url(apps_script_url)
    try:
        resp = requests.get(
            url,
            params={"token": secret_token or ""},
            allow_redirects=True,
            timeout=20,
        )
    except requests.RequestException as exc:
        raise RuntimeError(f"拉取失败: {exc}") from exc

    data = _parse_response(resp, "拉取失败")
    if isinstance(data, dict) and data.get("ok") is False:
        err = data.get("error") or "脚本返回失败"
        if str(err).lower() == "unauthorized":
            err = "安全口令无效"
        raise RuntimeError(f"拉取失败: {err}")

    if isinstance(data, dict) and isinstance(data.get("payload"), dict):
        payload = data["payload"]
    else:
        payload = data
    if not isinstance(payload, dict) or (
        "favorites" not in payload and "collections" not in payload
    ):
        raise RuntimeError("拉取失败: 云端未找到有效的同步数据")

    strat = "overwrite" if strategy == "overwrite" else "merge"
    stats = storage.import_sync_payload(payload, strat)
    now = int(time.time())
    mode_label = "覆盖" if strat == "overwrite" else "合并"
    summary = (
        f"{mode_label} {stats['favorites_count']} 首喜欢 · "
        f"{stats['collections_count']} 个收藏夹"
    )
    updated = storage.update_cloud_sync(
        {"last_sync_at": now, "last_sync_summary": summary}
    )
    return {
        **stats,
        "ok": True,
        "strategy": strat,
        "updated_at": now,
        "last_sync_at": updated["last_sync_at"],
        "last_sync_summary": updated["last_sync_summary"],
    }
