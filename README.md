# MusicDL Studio

一个基于开源项目 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 构建的跨平台极简高颜值音乐客户端（**Windows 桌面端 + Android 独立移动端**）。

> **开源声明**：本项目基于 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 进行二次开发与跨平台客户端构建，仅供学习与个人技术交流使用，请支持正版音乐。

---

## 核心特性

- **极简高级美学与丝滑弹簧动效**
  - 内置 4 套独立动态皮肤悬浮下拉切换：**黑夜模式 / 白天模式 / 海浪风格 / 唯美风格**。
  - Windows 无边框现代窗体（Win32 DWM 原生圆角 + 窗口淡入淡出 + 内嵌最小化/最大化/关闭 + 托盘后台挂载与关闭询问记忆）。
  - Android 原生窗口转场与 Jetpack Compose 弹簧动效（方向感 Tab 切换、封面↔歌词缩放过渡、系统级侧滑返回分级回退）。
- **多音源并发检索 & 全曲高音质校验**
  - 流式渐进聚合多平台音源，自动过滤试听片段/铃声与低音质结果，优先排序无损（FLAC/WAV）与高码率全曲。
  - 自动补全 1200×1200 超清专辑封面。
- **沉浸滚动歌词 & 桌面悬浮歌词**
  - 播放歌词居中景深滚动，支持点击跳转进度；无歌词时自动跨源抓取（网易云/酷我）并按时长自动对齐时间戳。
  - Windows 端支持独立置顶**桌面悬浮歌词窗**（双行实时同步、任意拖动、悬停快捷播控）。
- **歌单管理与 Google Drive 云同步**
  - 支持「我喜欢」、多自定义收藏夹、网易云/QQ音乐/咪咕歌单链接或 ID 一键导入、本地离线下载（含 `.lrc`）。
  - 双端互通的 **Google Drive 云同步**（基于个人 Google Apps Script Web App，支持合并恢复与覆盖还原）。

---

## 下载使用（v1.0.0）

前往 [Releases](https://github.com/Steve11ex/musicdl-studio/releases/tag/v1.0.0) 直接下载成品：
- **Windows**：解压 `MusicDL-Studio-v1.0.0-windows-x64.zip`，双击运行 `MusicDL Studio.exe`。
- **Android**：安装 `MusicDL-Studio-v1.0.0-android.apk`（100% 手机本地独立运行，无需连接电脑端）。

---

## 源码目录结构

```text
musicdl-studio/
├── musicdl-client/        # Windows 桌面端 (Python + FastAPI + PyWebView + Vanilla JS)
│   ├── backend/           # 音频搜索、音质校验、流式代理、封面与歌词对齐、Drive 云同步
│   ├── frontend/          # 极简 UI、4 套主题皮肤、桌面悬浮歌词页
│   ├── desktop_app.py     # 无边框桌面壳、Win32 窗口动效、托盘与桌面歌词桥接
│   └── MusicDL.spec       # PyInstaller 打包配置
├── musicdl-android/       # Android 独立端 (Kotlin + Jetpack Compose + Media3 ExoPlayer)
│   └── app/src/main/      # 本地独立多源引擎、播放器控制器、主题与页面
└── releases/
    └── CHANGELOG.md       # 版本迭代记录
```

---

## 本地开发与打包

### Windows 桌面端
```bash
cd musicdl-client
python -m venv .venv
.venv\Scripts\activate
pip install -r requirements.txt
python desktop_app.py

# 打包为独立 exe
python -m PyInstaller --noconfirm --clean MusicDL.spec
```

### Android 移动端
使用 Android Studio 打开 `musicdl-android/`，或使用 Gradle 命令行构建：
```bash
cd musicdl-android
./gradlew assembleDebug
```

---

## 致谢

- 感谢 [CharlesPikachu/musicdl](https://github.com/CharlesPikachu/musicdl) 提供的多平台音乐解析协议与开源生态。

## License

[MIT License](./LICENSE)
