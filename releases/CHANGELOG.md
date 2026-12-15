# MusicDL Studio 版本发布管理

本目录按平台与版本号统一归档 Windows 与 Android 双端可执行产物，源码工程分别位于上层的 `musicdl-client/`（Windows）与 `musicdl-android/`（Android）。

## 目录结构

```text
releases/
├── CHANGELOG.md
├── windows/
│   └── v1.0.0/
│       └── MusicDL Studio/
│           └── MusicDL Studio.exe
└── android/
    └── v1.0.0/
        └── MusicDL-Studio-android-v1.0.0.apk
```

---

## 最新版本：Windows `v1.0.5` & Android `v1.0.5` (2026-12-15)

### Windows 桌面端 (`windows/v1.0.5`)
- **入口文件**：`releases/windows/v1.0.5/MusicDL Studio/MusicDL Studio.exe`
- **SHA256**：`ABBA297B7E1A0343CEDC8006613A54BA7CEC4A924C714952174B6F0A4AF97C2E`
- **变更内容**：
  - **修复右键任务栏关闭无提示**（`desktop_app.py`、`frontend/app.js`）：监听原生 `window.events.closing` 拦截系统 `WM_CLOSE`，同步读取用户的关闭偏好（最小化托盘 / 退出 / 弹窗询问）；询问模式下若窗口处于最小化则自动还原到前台并弹出带「下次不再询问」的关闭确认框。
  - **强化页面切换方向感弹簧动效**（`frontend/app.js`、`frontend/styles.css`）：根据侧边栏页面顺序自动判断上下方向，配合 `viewSpringDown` / `viewSpringUp` 24px 丝滑位移 + 微缩放 + 淡入过渡（并在切换收藏夹时强制重触发动画与平滑回顶）。
  - **「词」按钮升级为桌面悬浮歌词开关**（`desktop_app.py`、`backend/app.py`、`frontend/desktop_lyric.html`、`frontend/app.js`）：点击底部「词」按钮或系统托盘「开关桌面歌词」即可开启/关闭独立置顶悬浮歌词窗（圆角毛玻璃胶囊、无多余任务栏图标、任意拖动定位、双行歌词实时同步与悬停播控条）。

---

## Windows `v1.0.4` & Android `v1.0.5` (2026-12-15)

### Windows 桌面端 (`windows/v1.0.4`)
- **入口文件**：`releases/windows/v1.0.4/MusicDL Studio/MusicDL Studio.exe`
- **SHA256**：`65AD6B0A6242313B9D3AB494E9139F7E876967844C07129C0C4E6B53D5ABDC7B`
- **动效升级**：
  - **应用程序窗口动效**（`desktop_app.py`）：接入 Win32 DWM 原生圆角（`DWMWA_WINDOW_CORNER_PREFERENCE`）与系统过渡开关，实现启动淡入、托盘恢复淡入、最小化/收起到托盘/退出丝滑淡出，并在淡入完成后自动释放分层样式保持 WebView2 全硬件加速。
  - **应用内 GPU 弹簧微动效**（`frontend/styles.css`）：新增启动上浮入场、视图切换弹簧淡入、曲目行柔和滑入与悬停微浮、按钮按压回弹、喜欢心跳弹跳、弹窗/下拉菜单/队列抽屉/全屏歌词页弹簧过渡（支持系统 `prefers-reduced-motion`）。

### Android 移动端 (`android/v1.0.5`)
- **安装包**：`releases/android/v1.0.5/MusicDL-Studio-android-v1.0.5.apk`
- **SHA256**：`FE92240314BAB2FD588B925CE5CA8790F6F3768B0D7D6E46B0DCA02311D518EE`
- **动效升级**：
  - **应用程序窗口动效**（`res/anim/window_*.xml`、`res/values/themes.xml`、`MainActivity.kt`）：新增 `window_enter` / `window_exit` / `window_pop_enter` / `window_pop_exit` 缩放+位移+淡入淡出原生窗口转场，兼容 Android 14+ `overrideActivityTransition` 与启动首帧柔和入场。
  - **应用内 Compose 弹簧动效**（`MainActivity.kt`、`LyricSheet.kt`）：主界面 4 大 Tab 升级为带方向感的弹簧水平微滑 `AnimatedContent`；封面页 ↔ 全屏滚动歌词页升级为缩放+交叉淡入淡出 `AnimatedContent`；迷你播放条底部弹簧进出场；底部导航栏、播放/暂停主按钮与喜欢图标增加弹性缩放微交互。

---

## Windows `v1.0.3` & Android `v1.0.4` (2026-12-15)

### Windows 桌面端 (`windows/v1.0.3`)
- **入口文件**：`releases/windows/v1.0.3/MusicDL Studio/MusicDL Studio.exe`
- **SHA256**：`470E13B8F4D60DFBB13CABB44E7463CFCAFAA6A3DEF68AD151ECCF9367FB1BF6`
- **性能优化**：
  - **后端连接池与缓存**（`backend/music_service.py`、`backend/app.py`）：建立全局长连接 `requests.Session`（`pool_connections=32, pool_maxsize=64`）与常驻线程池，复用于流式音频代理（分块提升至 128 KB）、封面抓取、离线下载与歌词补全；新增搜索结果 3 分钟缓存与跨源歌词 30 分钟缓存；网易云/酷我兜底歌词改为并发检索；搜索批次内复用已下载映射表，消除重复读盘。
  - **前端零闪动 DOM 与 O(log N) 歌词同步**（`frontend/app.js`）：切歌改为局部切换 `.playing` 状态，不再全量重绘曲目列表；收藏判断改为 O(1) `Set` 查找；歌词同步改用二分查找 + O(1) 节点 class 增量更新 + 事件委托。

### Android 移动端 (`android/v1.0.4`)
- **安装包**：`releases/android/v1.0.4/MusicDL-Studio-android-v1.0.4.apk`
- **SHA256**：`4B258041BA38D8DABFB481A6E9FB942A89BD1F13D850A9290718987366E8618F`
- **性能优化**：
  - **零重组播放进度隔离**（`MainActivity.kt`、`MusicComponents.kt`、`LyricSheet.kt`）：将 `positionMs` / `durationMs` 状态订阅下沉至迷你进度条与全屏进度条独立子作用域，播放期间主界面与列表实现 **0 无效重组**。
  - **静态皮肤 0fps 空转 & Canvas 零 GC**（`MusicThemes.kt`）：黑夜/白天静态皮肤彻底移除后台无限动画循环；海浪皮肤复用 `Path` 对象避免每帧内存分配。
  - **音频秒开与异步歌词补全**（`StandaloneMusicEngine.kt`、`MusicPlayerController.kt`）：起播链路与跨源歌词检索解耦（先起播、后台并发补全歌词）；为搜索、播放解析、歌词、iTunes 封面增加 TTL 内存缓存；OkHttp 启用连接池与 3.5s 短超时探测客户端；歌词高亮改用二分查找，暂停时休眠进度轮询协程降低耗电。

---

## Windows `v1.0.2` & Android `v1.0.3` (2026-12-15)

### Windows 桌面端 (`windows/v1.0.2`)
- **入口文件**：`releases/windows/v1.0.2/MusicDL Studio/MusicDL Studio.exe`
- **SHA256**：`847DCCE6E019BA3A5321B61B3C1DD428C53E1C7C82F9D1D851A4E353C6B4C293`
- **变更内容**：
  - 新增无歌词自动跨源补全与时间戳对齐机制（`backend/music_service.py`、`backend/app.py`、`frontend/app.js`）：播放歌曲若原音源无同步 LRC 歌词，前端自动请求 `GET /api/lyric/{track_id}`，后端从网易云、酷我等其他音源按歌名/歌手与时长最接近原则抓取同步歌词，并在时长存在偏差（2~20 秒）时自动进行时间戳对齐校准。

### Android 移动端 (`android/v1.0.3`)
- **安装包**：`releases/android/v1.0.3/MusicDL-Studio-android-v1.0.3.apk`
- **SHA256**：`FA41D8F5F4F216A67C9204D8312DFB6B5A436EC8D91EB8E41A3FE4D9F6BA9439`
- **变更内容**：
  - 修复专辑封面页与滚动歌词页切换时偶发切歌的 Bug（`LyricSheet.kt`、`MusicPlayerController.kt`）：在全屏播放页根容器拦截底层点击穿透事件，防止切换重组瞬间误触底层列表行切歌；同时将 `seekTo` 上限安全限制在 `durationMs - 1500ms`，避免点击末行歌词直接触发播完自动切下一首。
  - 新增无歌词自动跨源补全与自动对齐（`StandaloneMusicEngine.kt`）：当播放曲目缺失有效同步 LRC 时，自动跨源检索网易云/酷我歌词并按曲目真实时长自动对齐时间戳。

---

## Windows `v1.0.1` & Android `v1.0.2` (2026-12-15)

### Windows 桌面端 (`windows/v1.0.1`)
- **入口文件**：`releases/windows/v1.0.1/MusicDL Studio/MusicDL Studio.exe`
- **SHA256**：`53C28C171DD806C8128D2C378D9EA77134ED2E8A802AFF6C87717F6E74418ED0`
- **变更内容**：
  - 新增全曲与高音质校验机制（`backend/music_service.py`）：自动剔除标题含片段/试听/铃声的结果、剔除时长 `< 75s` 的 VIP 切片、剔除体积 `< 1.5 MB` 或码率 `< 160 kbps` 的低音质音频。
  - 新增综合音质优先排序（无损 FLAC/WAV > 320k HQ > 192k+ > 全曲完整时长 > 带歌词 > 原版优先），SSE 多源到达时前端同步按音质重排。

### Android 移动端 (`android/v1.0.2`)
- **安装包**：`releases/android/v1.0.2/MusicDL-Studio-android-v1.0.2.apk`
- **SHA256**：`F32AE3496BE8006ACED3E5AC80725375261EC781C12E7E16EA73C5E7C42EDE0D`
- **变更内容**：
  - 搜索与播放双阶段校验（`StandaloneMusicEngine.kt`）：搜索阶段过滤片段/试听/<75s 短曲并按无损与全曲评分实时优先排序；播放解析阶段通过轻量 Range 探测校验真实文件体积（`>= 1.5 MB`）与估算码率（`>= 160 kbps`），遇 VIP 试听切片或低码率直链自动拒收并切换高音质路线/跨源兜底。

---

## v1.0.1 (2026-12-15)

### Android 移动端 (`android/v1.0.1`)
- **安装包**：`releases/android/v1.0.1/MusicDL-Studio-android-v1.0.1.apk`
- **SHA256**：`553900DC53FC5FC828A50FF710724E135350037B0E9DFEEE87F695190B552EF0`
- **变更内容**：
  - 移除播放页右上角「封面 / 歌词」切换按钮，回归纯净交互：专辑页点击中间封面或歌词预览进入滚动歌词页；滚动歌词页中仅点击歌词文字本身跳转进度，点击文字以外的任意空白区域（上下/左右留白）立即返回专辑封面页。
  - 修复同步歌词滚动偏移问题：使用 `maxHeight / 2 - 22.dp` 上下留白配合稳定的 `animateScrollToItem(index = activeIndex, scrollOffset = 0)`，确保全屏与紧凑预览模式均丝滑跟随且当前句稳稳停在页面正中央。

---

## v1.0.0 (2026-12-15)

### Windows 桌面端 (`windows/v1.0.0`)
- **入口文件**：`releases/windows/v1.0.0/MusicDL Studio/MusicDL Studio.exe`
- **SHA256**：`A7D5B70B80E7D69F717327B2663D2F6B3A92A59C1CCA734D136341CFCB628B6E`
- **核心特性**：
  - 基于 `musicdl`（57 音源）+ FastAPI + PyWebView 无边框原生桌面客户端，内嵌现代极简最小化 / 最大化 / 关闭按钮。
  - 系统托盘后台挂载：关闭时弹出询问框（最小化到托盘 / 直接退出），支持「下次不再询问」持久化记忆。
  - 4 套独立动态皮肤悬浮下拉切换：黑夜模式、白天模式、海浪风格、唯美风格。
  - SSE 流式渐进多源搜索、1200×1200 超清专辑封面补全、景深同步滚动歌词、多收藏夹、主流平台歌单导入、本地离线下载。
  - Google Drive 云同步（Apps Script 私有 Web App 方案，支持合并恢复与覆盖还原）。

### Android 移动端 (`android/v1.0.0`)
- **安装包**：`releases/android/v1.0.0/MusicDL-Studio-android-v1.0.0.apk`
- **SHA256**：`3BD8F41426E38C367E7D1E0B39E4330304B0411124BDBEF2639B2E48856BD79F`
- **核心特性**：
  - 100% 手机本地独立运行（无需连接电脑端），内置酷我、网易云、QQ音乐、咪咕并发搜索引擎与多路无损直链解析。
  - Kotlin + Jetpack Compose + Media3 ExoPlayer 原生构建，1:1 复刻桌面端极简美学与 4 套动态皮肤（黑夜 / 白天 / 海浪 Canvas 双层动态波纹 / 唯美漂浮光斑）。
  - 全屏沉浸播放页与滚动歌词：正在播放的歌词精准垂直居中，支持系统级侧滑返回手势分级回退（歌词页 → 专辑页 → 主界面 / 收藏夹详情 → 资料库 → 发现页 → 后台播放/二次确认退出）。
  - 完整支持多收藏夹、主流平台歌单直连导入、本地离线下载，以及与 Windows 桌面端 100% 互通的 Google Drive 云同步。
