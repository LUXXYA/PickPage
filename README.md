# PickPage · 拾页

> **本项目由 AI 生成。** 代码、界面与文档由 AI（Claude）在人工指导下编写，由 [LUXXYA](https://github.com/LUXXYA) 维护与发布。
>
> **This project is AI-generated.** Code, UI and docs were written by AI (Claude) under human direction, maintained by LUXXYA.

一个装在手机上的抓取 / 下载小工具：网页点选生成规则、批量导出、多线程下载、媒体嗅探、B 站与抖音视频下载。

Android 7.0+，安装包约 60 KB，不联网也能用（只有你主动抓取/下载时才访问目标网站）。

<p align="center">
  <img src="docs/screenshots/crawl-light.png" width="30%" alt="抓取">
  <img src="docs/screenshots/download.png" width="30%" alt="下载">
  <img src="docs/screenshots/settings-light.png" width="30%" alt="设置">
</p>
<p align="center">
  <img src="docs/screenshots/crawl-dark.png" width="30%" alt="深色">
  <img src="docs/screenshots/settings-dark.png" width="30%" alt="深色设置">
</p>

界面按 Material Design 3 实现：M3 类型标尺、色板令牌（primary / surface-container 系列 / outline 系列）、filled text field、segmented button、filter chip、M3 滑条与 navigation bar。主题色可自定义，默认蓝色。

## 功能

- **抓取**：填网址直接抓；不会写选择器就「在页面上点选」，手指点一下列表项自动生成规则
- **多页 & 二级抓取**：翻页抓列表，再进详情页补字段
- **导出**：CSV / JSON / Excel（真 xlsx）
- **下载**：多连接分片、断点续传、暂停继续，存到 `下载/DSH-Go/`
- **嗅探**：在 App 内打开网页，抓出页面里的 mp4 / m3u8，m3u8 自动合并、支持 AES-128 解密
- **B 站**：贴链接解析，画质可在设置里选（受账号权限限制）
- **抖音**：贴分享链接，下无水印版本
- **YouTube**：生成 yt-dlp 命令，可一键交给 Termux 执行（画质 / 字幕在设置里选）

## 下载

**[pickpage-2.9.0.apk](release/pickpage-2.9.0.apk)**（97 KB，已签名）

## 安装

1. 下载 `pickpage-x.y.apk`
2. 手机上点开，允许「未知来源」安装一次

## 使用

| 要做什么 | 怎么做 |
|---|---|
| 抓网页数据 | 抓取页 → 填网址 → 「在页面上点选」→ 点列表里任意一条 → 开始抓取 |
| 下文件 | 下载页 → 贴直链 → 开始 |
| 下 B 站 | 下载页 → 「B 站视频」→ 贴链接 → 解析 → 下载 |
| 下抖音 | 下载页 → 「抖音」→ 贴分享链接 → 解析 → 下载 |
| 下 YouTube | 下载页 → 「YouTube」→ 生成命令 → 复制 / 打开终端 |
| 改画质 | 底部「设置」→ 选 B 站 / YouTube 画质、字幕偏好 |

## 从源码构建

需要 JDK 17、`aapt`、`apksigner`、`zipalign`、`zip`，以及 Android SDK 的 `android.jar`（API 34）。

```bash
apt-get install -y openjdk-17-jdk-headless aapt apksigner zipalign zip \
  google-android-platform-34-installer
./build.sh
```

产物是 `pickpage.apk`，首次构建会自动生成签名用的 `release.keystore`。

工程结构：

```
AndroidManifest.xml
java/com/dsh/pickpage/
  MainActivity.java   界面壳 + JS 桥（WebView）
  Downloader.java     下载任务管理、写入媒体库
  DownEngine.java     多连接分片 + 断点续传（纯 Java）
  HlsDownloader.java  m3u8 合并 + AES-128
  BiliResolver.java   B 站解析
  DouyinResolver.java 抖音解析
  XlsxWriter.java     生成 xlsx
  MiniJson.java       无依赖 JSON 解析
assets/
  index.html          全部界面（Material 3 风格）
  picker.js           网页点选注入脚本
  sniff.js            媒体嗅探注入脚本
```

## 已知限制

- YouTube 网页已改为 SABR 流，播放数据里没有直链，App 内无法直接下载，因此走 yt-dlp
- 抓不到 `blob:` 流（B 站、YouTube 的 MSE 播放器）和 DRM 内容
- 抖音/ B 站接口随时可能变，失效时欢迎提 issue

## 免责声明

仅供个人学习与备份自己有权访问的内容使用。请遵守目标网站的服务条款与当地法律，不要用于批量抓取或传播他人作品。

## License

MIT

---

## English

PickPage is a small Android toolkit for scraping and downloading.

- **Crawl**: paste a URL, tap any row on the page to auto-generate the CSS rule, then export CSV / JSON / Excel
- **Download**: multi-connection segmented download with resume, all files land in `Download/PickPage/`
- **Sniff**: open a page, capture the mp4 / m3u8 it requests, merge HLS segments (AES-128 supported)
- **Bilibili**: resolve a URL, quality selectable in Settings
- **Douyin**: share link in, watermark-free video out
- **YouTube**: generates a quality/subtitle tuned `yt-dlp` command and can hand it to Termux

UI follows Material Design 3 (type scale, full color-role tokens, filled text fields, segmented buttons, M3 sliders and navigation bar) with user-selectable accent colors.

The interface ships in **简体中文 / English** — switch it in Settings → Appearance, or leave it on System.

### Build

```bash
apt-get install -y openjdk-17-jdk-headless aapt apksigner zipalign zip \
  google-android-platform-34-installer
./build.sh
```

MIT licensed. For personal backup of content you have access to.
