# Kagi 每日新聞（mainichi.jp）清洗與 N1–N5 題庫管線

100% 本機執行、免 GCP Cloud Run、免綁信用卡（零額外雲端費用）。

## 特色
- **專為每日新聞（`mainichi.jp`）設計的規則清洗器** (`mainichi_cleaner.py`)：
  - 自動截斷付費牆／會員推銷文字（`この記事は有料記事です`、`残りXXX文字` 等）
  - 自動剔除圖片底下描述與攝影師標記（`＝東京都...撮影`、`＝〇〇提供`、`拡大`、`写真を見る` 等）
  - 自動剔除文章中插入的廣告、推薦連結、社群按鈕與記者署名（`あわせて読みたい`、`関連記事`、`PR`、`【東京・〇〇】`）
  - **正確分離括弧發音與 `<ruby>`**：把 `脆弱（ぜいじゃく）`、`強い（つよい）` 抽成乾淨正文＋振假名發音表，同時保留非發音括弧（如 `山田さん（54）`、`人工知能（AI）`、`東京都（港区）`）
- **雙版權安全模式** (`question_generator.py`)：
  - `private_verbatim`（私人原句精讀）：N3–N1 用每日新聞原句，N5–N4 自動改寫成やさしい日本語；**僅供本機 `.json` 匯入或個人私人雲端 `/users/{uid}/customPacks`**。
  - `public_original`（原創改寫）：僅參考主題與語法點從零重寫原創句，內建連續 N-gram 重疊攔截。
- **自動 QA 與二審唯一正解檢查**：防止選項過長撐爆轉盤、防止殘留未閉合括號與雙重正解。

## 快速使用（零安裝套件）
1. 在專案根目錄 `.env` 填入你的 `GEMINI_API_KEY=...`（或在網頁介面貼上）。
2. 雙擊 `pipeline\啟動每日新聞清洗工具.cmd`，瀏覽器會自動開啟 `http://127.0.0.1:8765`。
3. 在瀏覽器看 `mainichi.jp` 時複製文章貼入左側 → 確認右側清洗預覽無誤 → 點「生成 N1–N5 題庫」。
4. 送到手機：
   - **方法 A（免雲端金鑰、離線也能用）**：點「USB 推到手機 Download（adb push）」（或下載 `.json` 放到手機），打開 Kagi →「成就徽章／設定」→ 點 **「匯入本機題庫（.json）」**。若手機已登入 Google，App 會自動同步進你個人的 `/users/{uid}/customPacks`（僅本人可見），其他透過 Google Play 個人內容庫安裝的手機登入同帳號就會自動同步！
   - **方法 B（直接從電腦寫入私人雲端）**：如需從電腦批次寫入 Firestore，可另裝 `pip install firebase-admin` 並執行 `firestore_uploader.py --target personal --uid <YOUR_UID> --key <serviceAccount.json> output/<pack>.json`。
