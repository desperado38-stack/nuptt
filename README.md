![NuPTT Banner](photo_2027-01-01_22-19-36.jpg)

# NuPTT — 無廣告・不斷線・原生 Android PTT 客戶端

專為手機閱讀打造的原生 Android 批踢踢（PTT）客戶端，採用暗色系介面與「Web 快速讀文 ＋ `wss://ws.ptt.cc/bbs` 雙通道」架構，解決「廣告干擾」與「長連線頻繁斷線」兩大痛點。

> **目前版本**：`v2.4.24` · 最低支援 Android 8.0 (API 26) · [⬇️ 下載最新正式版 APK](https://github.com/desperado38-stack/nuptt/releases/latest) · [查看所有版本](https://github.com/desperado38-stack/nuptt/releases)

---

## 介面預覽

<p align="center">
  <img src="photo_2027-01-01_22-09-33.jpg" width="30%" alt="NuPTT screenshot 1" />
  <img src="photo_2027-01-01_22-09-45.jpg" width="30%" alt="NuPTT screenshot 2" />
  <img src="photo_2027-01-01_22-13-47.jpg" width="30%" alt="NuPTT screenshot 3" />
</p>

---

## 核心特色

1. **零廣告、無背景常駐**
   - 完全不含橫幅、插頁或有聲廣告，也不執行任何背景排程。
2. **熱門動態（水平分頁＋圓角漸層卡片）**
   - 啟動即顯示 **`NU熱門` ｜ `自選熱門` ｜ 各看板中文名** 水平滑動分頁列，無須多層跳轉。
   - 採用明顯外框圓角卡片，自動顯示圖片與無圖文字預覽，支援 **`綜合`／`激進`／`標準`／`緩慢`** 四種熱門排序演算法。
   - 單板熱門最上方提供 **`進入 <板名> 看板 ›`** 入口，點擊目前分頁可回到最上面。
   - **「編輯自選熱門看板」** 支援中英文關鍵字篩選、勾選、拖曳排序與重設個人化設定。
3. **爆文即時同步與 Live 追更**
   - 支援 **純網頁 / 混合雙通道 / 純 PTT** 三種模式切換，平時瀏覽免登入零斷線。
   - 相容 1,000+ 則推文爆文閱讀，並提供 **`Live 追更`**（12 秒靜默更新）、強錨點比對防重複、缺口標記列、不搶捲動 **`↓ 有 N 則新推文`** 浮動提示，以及底部 **`↑`** 回到文章開頭按鍵。
4. **寬版看板閱讀模式（支援兩指縮放）**
   - 遇到賽況、表格或特殊排版文章時自動切換為原色看板模式，預設縮放至完整寬度。
   - 支援 **兩指縮放**、**雙擊放大／還原**、水平拖曳與一鍵重設，並可隨時切換 **`看板模式` ⇄ `純淨閱讀`**。
5. **多圖床與短網址懶解析＋備援上傳**
   - 支援 Imgur（含 `.gifv` 與 `/a/`、`/gallery/` 相簿封面）、`meee.com.tw`、`pbs.twimg.com`、Google Photos CDN 與一般圖片直連。
   - 內文與推文滑到可視範圍才懶解析 **`pse.is`、`reurl.cc`、`tinyurl.com`、`bit.ly`、`ppt.cc`、`lurl.cc`、`myppt.cc`、`duk.tw`、`ibb.co`、`postimg.cc`**，並附本機 500 筆／7 天持久化快取。
   - 推／回文選圖上傳主用 `catbox.moe`，失敗時自動備援至 `litterbox.catbox.moe`（72 小時），保留 GIF 動畫原檔。
6. **閱讀與搜尋體驗升級**
   - 支援 **4 段介面字體大小**（`小 / 標準 / 大 / 特大`），與 **內文與推文字體大小（15～22sp）** 獨立調整不重複放大。
   - 底部滑出式看板搜尋面板（`標題` / `作者` 切換與垂直最近紀錄清單）。
   - 支援 **個人設定檔 JSON 匯出／匯入**（記住帳號 ID、字體、自選熱門看板與順序、收集冊與追蹤，不含密碼）。
   - 支援 **App 內手動檢查更新**（比對 GitHub Releases 並顯示下載進度）。
7. **PTT 日常功能**
   - 推／噓／→（長文自動分段）、回文、發表新文章、編輯／刪除本人文章、站內信收發、PTT 我的最愛同步、收集冊、推文追蹤與閱讀歷史。

> **後記**：還記得第一個版本大概是在市長選舉那天做出來，一開始非常的雀躍，隨後不禁感慨 AI 時代的到來....；每個人使用 PTT 的習慣不一樣，原本有想在 PTT 上發表，但就讓這個專案靜靜地躺在 GitHub 上，喜歡用的就拿去吧。

---

## English Summary

**NuPTT** is a free, open-source, ad-free native Android client for **PTT (批踢踢實業坊)** built with **Kotlin** and **Jetpack Compose (Material 3)**. It combines fast Web reading with `wss://ws.ptt.cc/bbs` dual-channel sync so you can browse without ads or frequent disconnects, follow 1,000+ push Live threads, preview common Taiwanese image hosts & short links lazily with local caching, view wide 80-column ANSI boards with pinch-to-zoom, back up preferences as password-free JSON, and check for signed release updates directly in the app.

---

## 建置與測試

使用 Android Studio 開啟此專案，或於終端機執行：

```bash
# 執行離線單元測試
./gradlew testDebugUnitTest

# 建置 Release APK
./gradlew assembleRelease
```

產出的安裝檔位於：`app/build/outputs/apk/release/app-release.apk`

---

## GitHub Actions 自動建置與正式簽章

本專案已包含 `.github/workflows/android.yml`，每次推送至 `main` 會自動執行單元測試並更新 `latest` Release；推送 `v*` tag 時會自動發佈對應版本的正式簽章 GitHub Release。

若要啟用正式簽章金鑰，請於本機產生 keystore 後，到 GitHub **Settings → Secrets and variables → Actions** 新增以下 4 個 Secrets：

| Secret 名稱 | 說明 |
| --- | --- |
| `ANDROID_KEYSTORE_BASE64` | 正式 `.jks` 金鑰檔的 Base64 字串 |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore 密碼 |
| `ANDROID_KEY_ALIAS` | Key Alias 名稱 |
| `ANDROID_KEY_PASSWORD` | Key 密碼 |

> 未設定上述 Secrets 時，CI 會自動退回 `debug` 簽章以維持建置通過。

---

## 授權條款與聲明

本專案採用 [MIT License](LICENSE) 釋出。

本專案為非官方第三方開源客戶端，與批踢踢實業坊（PTT）無任何隸屬或合作關係。
