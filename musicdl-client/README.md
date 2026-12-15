# MusicDL Studio

基于 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 构建的本地多平台音乐客户端，提供现代深色毛玻璃界面、多音源聚合搜索、在线流式试听、同步歌词与本地高音质下载。

## 快速启动

双击 `start.bat`，或在终端执行：

```powershell
cd "d:\Antigravity Workspace\sessions\20261215-0133-musicdl-client\musicdl-client"
.\.venv\Scripts\python.exe launch.py
```

启动后将自动通过 Edge/Chrome 独立应用窗口打开（或回退到默认浏览器），默认监听 `http://127.0.0.1:8765`。

## 主要功能

- **多音源聚合搜索**：支持网易云、QQ、酷我、咪咕、千千、酷狗、B站、汽水、波点等几十个 `musicdl` 内置音源，支持结果按平台筛选与无损 `SQ` 标识。
- **在线流畅试听**：后端音频流式代理，自动注入防盗链 Header/Cookie，支持 HTTP `Range` 进度条任意拖拽。
- **沉浸歌词视图**：点击左下角封面或「词」按钮展开黑胶唱片界面，支持 LRC 歌词实时高亮同步滚动与点击跳转。
- **歌单链接解析**：粘贴公开歌单链接（网易云、QQ 等）一键导入试听。
- **本地下载与曲库**：一键下载音频并自动保存 `.lrc` 歌词至 `downloads/` 目录，支持离线播放与目录一键打开。
- **收藏 / 历史 / 播放队列**：本地持久化保存，支持列表循环、单曲循环、随机播放以及键盘快捷键（`Space` 播放暂停、`←/→` 快退快进、`Ctrl+←/→` 切歌）。
