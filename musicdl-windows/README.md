# MusicDL Studio — Windows 桌面端

基于 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) + FastAPI + PyWebView 构建的 Windows 独立桌面音乐客户端（无边框现代窗体，可打包为独立 `.exe`）。

## 核心特性

- **原生无边框窗体与系统托盘**：内嵌现代极简最小化/最大化/关闭按钮，Win32 DWM 原生圆角与平滑淡入淡出；支持关闭时询问（最小化到托盘 / 退出，含「下次不再询问」记忆），完整拦截任务栏右键关闭。
- **独立桌面悬浮歌词**：底栏「词」按钮或系统托盘一键开关置顶悬浮歌词窗，支持任意拖动、双行歌词同步与悬停快捷播控。
- **4 套独立动态皮肤**：黑夜模式 / 白天模式 / 海浪风格 / 唯美风格，一键下拉切换。
- **多音源聚合与全曲高音质校验**：自动过滤试听片段与低音质结果，优先无损/高码率全曲，自动补全 1200×1200 超清封面与跨源对齐歌词。
- **收藏夹、歌单导入与 Google Drive 云同步**：支持多收藏夹、主流平台歌单导入、本地离线下载（含 `.lrc`）以及与 Android 端互通的 Drive 云同步。

## 运行与打包

```powershell
cd musicdl-windows
python -m venv .venv
.\.venv\Scripts\activate
pip install -r requirements.txt

# 直接运行桌面端
python desktop_app.py

# 打包独立 exe（输出至 dist/MusicDL Studio/）
python -m PyInstaller --noconfirm --clean MusicDL.spec
```
