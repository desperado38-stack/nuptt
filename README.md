![image](https://github.com/desperado38-stack/nuptt/blob/main/photo_2027-01-01_22-09-33.jpg)
![image](https://github.com/desperado38-stack/nuptt/blob/main/photo_2027-01-01_22-09-45.jpg)
![image](https://github.com/desperado38-stack/nuptt/blob/main/photo_2027-01-01_22-13-47.jpg)
# NuPTT — 無廣告・不斷線・原生 Android PTT 客戶端

專為手機閱讀打造的 Android PTT 客戶端，採用 暗色系介面與「Web 快速讀文 ＋ `wss://ws.ptt.cc/bbs`雙通道」架構，解決「廣告干擾」與「長連線頻繁斷線」兩大痛點。

> 目前版本：`v2.4.16` · 最低支援 Android 8.0 (API 26)

---

## 核心特色

1. **零廣告、無背景常駐**
   - 完全不含橫幅、插頁或有聲廣告，也不執行任何背景排程。
2. **熱門動態（水平分頁＋圓角漸層卡片）**
   - 啟動即顯示 **`NU熱門` ｜ `自選熱門` ｜ 各看板中文名** 水平滑動分頁列，無須多層跳轉。
   - 採用明顯外框圓角卡片，自動顯示圖片與無圖文字預覽。
   - **「編輯自選熱門看板」** 支援中英文關鍵字即時篩選與勾選（亦可一鍵新增看板與清除個人化設定）。
3. **寬版看板閱讀模式（支援兩指縮放）**
   - 遇到賽況、表格或特殊排版文章時自動切換為原色看板模式，預設縮放至完整寬度。
   - 支援 **兩指縮放**、**雙擊放大／還原**、水平拖曳與一鍵重設，並可隨時切換 **`看板模式` ⇄ `純淨閱讀`**。
4. **推／回文支援上傳圖片（自動產生短網址）**
   - 透過系統相簿選取圖片（免額外儲存權限），自動縮放壓縮並保留 GIF 動畫原檔，上傳後自動插入短網址。
5. **精簡文章閱讀與圖片預覽**
   - 支援 **純網頁 / 混合雙通道 / 純 PTT** 三種模式切換，平時瀏覽免登入零斷線。
   - 內文與推文圖片自動內嵌壓縮縮圖，點擊可全螢幕縮放檢視原圖。
6. PTT 日常功能**
   - 推／噓／→（長文自動分段）、回文、發表新文章、編輯／刪除本人文章、站內信收發、PTT 我的最愛同步、收集冊、推文追蹤與閱讀歷史。

後記：還記得第一個版本大概是在市長選舉那天做出來，一開始非常的雀躍，隨後不禁感慨Ai時代的到來....；每個人使用ptt的習慣不一樣，原本有想在ptt上發表，但就讓這個專案靜靜地躺在github上，喜歡用的就拿去吧。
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

本專案已包含 `.github/workflows/android.yml`，每次推送至 `main` 會自動執行單元測試並建置上傳 `NuPTT-release-apk` Artifact；推送 `v*` tag 時會自動發佈 GitHub Release。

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
