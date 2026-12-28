"""Zero-dependency local web UI for cleaning mainichi.jp articles and generating Kagi packs.

Run via:
  python web_ui.py
Then open http://127.0.0.1:8765 (opens automatically).
"""

from __future__ import annotations

import json
import os
import shutil
import subprocess
import threading
import webbrowser
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Optional

from mainichi_cleaner import clean_mainichi_article
from question_generator import _load_env_key, generate_kagi_pack

HOST = "127.0.0.1"
PORT = 8765
PIPELINE_DIR = os.path.dirname(os.path.abspath(__file__))
OUTPUT_DIR = os.path.join(PIPELINE_DIR, "output")
os.makedirs(OUTPUT_DIR, exist_ok=True)


def _find_adb() -> Optional[str]:
    candidates = [
        r"C:\gnirehtet\adb.exe",
        shutil.which("adb") or "",
    ]
    for path in candidates:
        if path and os.path.isfile(path):
            return path
    return None


def _push_json_to_android_download(file_path: str) -> str:
    adb = _find_adb()
    if not adb:
        raise RuntimeError("找不到 adb.exe（預期位於 C:\\gnirehtet\\adb.exe）。")
    filename = os.path.basename(file_path)
    remote_path = f"/sdcard/Download/{filename}"
    proc = subprocess.run(
        [adb, "push", file_path, remote_path],
        capture_output=True,
        text=True,
        timeout=20,
    )
    if proc.returncode != 0:
        err = (proc.stderr or proc.stdout).strip()
        raise RuntimeError(f"adb push 失敗（請確認手機已插線並授權 USB 偵錯）：{err}")
    return remote_path


HTML_PAGE = """<!DOCTYPE html>
<html lang="zh-Hant">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width, initial-scale=1" />
  <title>Kagi 每日新聞清洗與 N1–N5 出題工坊</title>
  <style>
    :root {
      --bg: #0f1115;
      --surface: #181c23;
      --surface2: #222834;
      --border: #31394a;
      --brass: #d4a657;
      --jade: #3fb984;
      --danger: #e2645a;
      --text: #eef1f7;
      --muted: #98a2b3;
    }
    * { box-sizing: border-box; }
    body {
      margin: 0;
      font-family: "Segoe UI", "Noto Sans TC", sans-serif;
      background: var(--bg);
      color: var(--text);
      line-height: 1.5;
    }
    header {
      padding: 16px 24px;
      background: var(--surface);
      border-bottom: 1px solid var(--border);
      display: flex;
      justify-content: space-between;
      align-items: center;
      flex-wrap: wrap;
      gap: 12px;
    }
    header h1 { margin: 0; font-size: 18px; color: var(--brass); }
    header .sub { font-size: 12px; color: var(--muted); }
    main {
      display: grid;
      grid-template-columns: 1fr 1fr;
      gap: 16px;
      padding: 16px 24px 36px;
      max-width: 1440px;
      margin: 0 auto;
    }
    @media (max-width: 960px) { main { grid-template-columns: 1fr; } }
    .card {
      background: var(--surface);
      border: 1px solid var(--border);
      border-radius: 14px;
      padding: 16px;
      display: flex;
      flex-direction: column;
      gap: 12px;
    }
    h2 { margin: 0; font-size: 15px; color: var(--brass); }
    label { font-size: 12px; color: var(--muted); display: block; margin-bottom: 4px; }
    textarea, input, select {
      width: 100%;
      background: var(--surface2);
      color: var(--text);
      border: 1px solid var(--border);
      border-radius: 10px;
      padding: 10px;
      font-size: 13px;
      font-family: inherit;
    }
    textarea { min-height: 240px; resize: vertical; }
    .row { display: flex; gap: 10px; flex-wrap: wrap; align-items: center; }
    .row > * { flex: 1; min-width: 120px; }
    .checks { display: flex; gap: 10px; flex-wrap: wrap; }
    .checks label {
      display: inline-flex; align-items: center; gap: 4px;
      background: var(--surface2); padding: 6px 10px; border-radius: 8px;
      border: 1px solid var(--border); color: var(--text); cursor: pointer; margin: 0;
    }
    .checks input { width: auto; }
    button {
      background: var(--brass);
      color: #111;
      border: none;
      border-radius: 10px;
      padding: 10px 14px;
      font-weight: 700;
      font-size: 13px;
      cursor: pointer;
    }
    button:hover { opacity: 0.92; }
    button:disabled { opacity: 0.45; cursor: not-allowed; }
    button.secondary { background: var(--surface2); color: var(--text); border: 1px solid var(--border); }
    button.jade { background: var(--jade); color: #0b1812; }
    .chip-wrap { display: flex; flex-wrap: wrap; gap: 6px; }
    .chip {
      background: rgba(212, 166, 87, 0.14);
      border: 1px solid rgba(212, 166, 87, 0.45);
      color: var(--brass);
      padding: 3px 8px;
      border-radius: 999px;
      font-size: 12px;
    }
    .removed-item {
      font-size: 12px;
      padding: 6px 8px;
      border-radius: 8px;
      background: rgba(226, 100, 90, 0.1);
      border-left: 3px solid var(--danger);
      margin-bottom: 6px;
      word-break: break-all;
    }
    .status {
      font-size: 13px;
      padding: 10px 12px;
      border-radius: 10px;
      background: var(--surface2);
      border-left: 3px solid var(--jade);
      white-space: pre-wrap;
    }
    .status.err { border-left-color: var(--danger); color: #ffb3ad; }
    .q-card {
      background: var(--surface2);
      border: 1px solid var(--border);
      border-radius: 10px;
      padding: 12px;
      font-size: 13px;
      margin-bottom: 10px;
    }
    .q-badge {
      display: inline-block; font-size: 11px; font-weight: 700;
      padding: 2px 7px; border-radius: 6px; margin-right: 6px;
      background: rgba(63, 185, 132, 0.18); color: var(--jade);
    }
    pre.clean-box {
      background: var(--surface2);
      border: 1px solid var(--border);
      border-radius: 10px;
      padding: 12px;
      white-space: pre-wrap;
      max-height: 280px;
      overflow-y: auto;
      font-size: 13px;
      margin: 0;
    }
    details summary { cursor: pointer; font-size: 12px; color: var(--muted); }
  </style>
</head>
<body>
  <header>
    <div>
      <h1>🔑 Kagi 每日新聞清洗與 N1–N5 出題工坊（100% 本機免費）</h1>
      <div class="sub">從 mainichi.jp 複製貼上 → 自動去廣告／去圖說／拆括弧發音 → 生成 Kagi .json 匯入私人題庫</div>
    </div>
    <div class="sub" id="envBadge">檢測環境中…</div>
  </header>

  <main>
    <!-- Left Column: Input & Settings -->
    <section class="card">
      <h2>1. 貼上每日新聞原文（含廣告／圖說／括弧發音都沒關係）</h2>
      <div>
        <label>文章標題（可留空，會自動偵測）</label>
        <input id="titleInput" placeholder="例如：政府、新たなデジタル施策を発表" />
      </div>
      <div>
        <label>直接貼上瀏覽器複製的內文或 HTML</label>
        <textarea id="rawInput" placeholder="在 mainichi.jp 按 Ctrl+C 複製整篇後，直接貼到這裡…"></textarea>
      </div>
      <div class="row">
        <button class="secondary" onclick="pasteClipboard()">📋 從剪貼簿貼上</button>
        <button onclick="runClean()">✨ 立即預覽清洗結果</button>
      </div>

      <hr style="border:none;border-top:1px solid var(--border);width:100%" />

      <h2>2. 出題設定（N1–N5 語法＋詞彙）</h2>
      <div class="row">
        <div>
          <label>版權與出題模式</label>
          <select id="modeSelect">
            <option value="private_verbatim">🔒 私人原句精讀（僅限本機 .json / 個人私人區）</option>
            <option value="public_original">🌍 原創改寫模式（100% 重新造句，含重疊攔截）</option>
          </select>
        </div>
        <div>
          <label>總題數（1–30）</label>
          <input id="countInput" type="number" min="1" max="30" value="10" />
        </div>
      </div>

      <div>
        <label>涵蓋 JLPT 等級</label>
        <div class="checks">
          <label><input type="checkbox" name="lvl" value="N5" checked /> N5</label>
          <label><input type="checkbox" name="lvl" value="N4" checked /> N4</label>
          <label><input type="checkbox" name="lvl" value="N3" checked /> N3</label>
          <label><input type="checkbox" name="lvl" value="N2" checked /> N2</label>
          <label><input type="checkbox" name="lvl" value="N1" checked /> N1</label>
        </div>
      </div>

      <div class="row">
        <div>
          <label>Gemini API Key（已於 .env 設定時可留空）</label>
          <input id="apiKeyInput" type="password" placeholder="AIza...（不會儲存到任何雲端）" />
        </div>
        <div>
          <label>模型</label>
          <input id="modelInput" value="gemini-2.5-flash" />
        </div>
      </div>

      <div class="checks">
        <label><input id="qaCheck" type="checkbox" checked /> 啟用二審「唯一正解」驗證（強烈建議）</label>
      </div>

      <button class="jade" id="genBtn" onclick="runGenerate()">🚀 生成 N1–N5 題庫（JSON）</button>
      <div id="statusBox" class="status" style="display:none"></div>
    </section>

    <!-- Right Column: Clean Preview & Generated Pack -->
    <section class="card">
      <h2>3. 清洗結果預覽（確認無廣告／圖說／重複發音）</h2>
      <div id="cleanMeta" class="sub">請先在左側貼上文章並點「立即預覽清洗結果」。</div>
      <pre id="cleanPreview" class="clean-box"></pre>

      <div>
        <label>已抽離的括弧／Ruby 漢字發音表（自動供振假名提示使用）</label>
        <div id="furiganaChips" class="chip-wrap"></div>
      </div>

      <details id="removedDetails">
        <summary id="removedSummary">已剔除的廣告／圖說／付費牆紀錄（0 項）</summary>
        <div id="removedList" style="margin-top:8px"></div>
      </details>

      <hr style="border:none;border-top:1px solid var(--border);width:100%" />

      <h2>4. 產出的題庫包與送到手機</h2>
      <div class="row">
        <button class="secondary" id="downloadBtn" disabled onclick="downloadPack()">💾 下載 .json 題庫檔</button>
        <button id="adbPushBtn" disabled onclick="pushViaAdb()">📱 USB 推到手機 Download（adb push）</button>
      </div>
      <div class="sub">
        推到手機後，開啟 Kagi →「成就徽章／設定」→ 點「<b>匯入本機題庫（.json）</b>」選取 Download 裡的檔案即可離線開刷（若手機已登入 Google，還會自動同步到你其他手機的私人區）。
      </div>
      <div id="warningsBox" class="status" style="display:none"></div>
      <div id="questionsList"></div>
    </section>
  </main>

  <script>
    let latestPack = null;
    let latestSavedPath = null;

    fetch("/api/status").then(r => r.json()).then(d => {
      const parts = [];
      parts.push(d.has_env_key ? "🔑 .env 已偵測 GEMINI_API_KEY" : "🔑 請於左側填入 GEMINI_API_KEY");
      parts.push(d.has_adb ? "📱 已找到 adb.exe" : "📱 未偵測 adb.exe");
      document.getElementById("envBadge").textContent = parts.join(" ｜ ");
    });

    function showStatus(msg, isErr = false) {
      const box = document.getElementById("statusBox");
      box.style.display = "block";
      box.className = isErr ? "status err" : "status";
      box.textContent = msg;
    }

    async function pasteClipboard() {
      try {
        const text = await navigator.clipboard.readText();
        document.getElementById("rawInput").value = text;
        runClean();
      } catch (e) {
        showStatus("瀏覽器不允許直接讀取剪貼簿，請在輸入框內按 Ctrl+V 貼上。", true);
      }
    }

    async function runClean() {
      const raw = document.getElementById("rawInput").value;
      const title = document.getElementById("titleInput").value;
      const resp = await fetch("/api/clean", {
        method: "POST",
        headers: {"Content-Type": "application/json"},
        body: JSON.stringify({ raw, title })
      });
      const data = await resp.json();
      if (!resp.ok) { showStatus(data.error || "清洗失敗", true); return; }

      document.getElementById("cleanMeta").textContent =
        `標題：${data.title || "（無）"} ｜ 保留 ${data.paragraphs.length} 段、${data.clean_text.length} 字 ｜ 抽出 ${data.furigana_entries.length} 組發音 ｜ 剔除 ${data.removed_items.length} 項雜訊`;
      document.getElementById("cleanPreview").textContent = data.clean_text;

      const chips = document.getElementById("furiganaChips");
      chips.innerHTML = "";
      data.furigana_entries.forEach(fe => {
        const el = document.createElement("span");
        el.className = "chip";
        el.textContent = `${fe.surface} → ${fe.reading}`;
        chips.appendChild(el);
      });

      document.getElementById("removedSummary").textContent =
        `已剔除的廣告／圖說／付費牆紀錄（${data.removed_items.length} 項）`;
      const rem = document.getElementById("removedList");
      rem.innerHTML = "";
      data.removed_items.forEach(item => {
        const div = document.createElement("div");
        div.className = "removed-item";
        div.textContent = `[${item.reason}] ${item.text}`;
        rem.appendChild(div);
      });
    }

    async function runGenerate() {
      const btn = document.getElementById("genBtn");
      btn.disabled = true;
      showStatus("正在清洗文章並呼叫 Gemini 生成 N1–N5 題庫與唯一正解檢查，請稍候 10–30 秒…");
      try {
        await runClean();
        const levels = Array.from(document.querySelectorAll('input[name="lvl"]:checked')).map(el => el.value);
        const payload = {
          raw: document.getElementById("rawInput").value,
          title: document.getElementById("titleInput").value,
          mode: document.getElementById("modeSelect").value,
          total_questions: parseInt(document.getElementById("countInput").value, 10) || 10,
          target_levels: levels,
          api_key: document.getElementById("apiKeyInput").value,
          model: document.getElementById("modelInput").value || "gemini-2.5-flash",
          run_second_pass_qa: document.getElementById("qaCheck").checked
        };
        const resp = await fetch("/api/generate", {
          method: "POST",
          headers: {"Content-Type": "application/json"},
          body: JSON.stringify(payload)
        });
        const data = await resp.json();
        if (!resp.ok) { showStatus(data.error || "生成失敗", true); return; }

        latestPack = data.pack;
        latestSavedPath = data.saved_path;
        document.getElementById("downloadBtn").disabled = false;
        document.getElementById("adbPushBtn").disabled = false;
        showStatus(`✅ 生成完成！共通過 QA ${data.pack.questionCount} 題，已自動存檔：\n${data.saved_path}`);

        const wBox = document.getElementById("warningsBox");
        if (data.warnings && data.warnings.length) {
          wBox.style.display = "block";
          wBox.textContent = "QA 過濾紀錄：\n• " + data.warnings.join("\n• ");
        } else {
          wBox.style.display = "none";
        }

        const qList = document.getElementById("questionsList");
        qList.innerHTML = "";
        (data.pack.stages || []).forEach(st => {
          const div = document.createElement("div");
          div.className = "q-card";
          const optsHtml = st.options.map((o, i) =>
            i === st.correctOptionIndex
              ? `<b style="color:var(--jade)">[${o.id}] ${o.text} (${o.reading}) ✓</b>`
              : `[${o.id}] ${o.text} (${o.reading})`
          ).join("　");
          div.innerHTML = `
            <div><span class="q-badge">${st.jlptLevel}・${st.questionType === "VOCAB" ? "詞彙" : "語法"}</span><b>${st.grammarPoint}</b></div>
            <div style="margin:6px 0;font-size:15px">${st.sentenceBefore} <u style="color:var(--brass)">（　）</u> ${st.sentenceAfter}</div>
            <div class="sub">${st.furiganaHint || ""}</div>
            <div style="margin:6px 0">${optsHtml}</div>
            <div class="sub">譯：${st.translationZh}</div>
            <div class="sub">解：${st.explanationZh}</div>
          `;
          qList.appendChild(div);
        });
      } catch (e) {
        showStatus("執行失敗：" + e.message, true);
      } finally {
        btn.disabled = false;
      }
    }

    function downloadPack() {
      if (!latestPack) return;
      const blob = new Blob([JSON.stringify(latestPack, null, 2)], { type: "application/json" });
      const a = document.createElement("a");
      a.href = URL.createObjectURL(blob);
      a.download = `${latestPack.packId}.json`;
      a.click();
    }

    async function pushViaAdb() {
      if (!latestSavedPath) return;
      showStatus("正在透過 USB (adb push) 傳送到手機 /sdcard/Download/ …");
      const resp = await fetch("/api/adb_push", {
        method: "POST",
        headers: {"Content-Type": "application/json"},
        body: JSON.stringify({ file_path: latestSavedPath })
      });
      const data = await resp.json();
      if (!resp.ok) { showStatus(data.error || "推送失敗", true); return; }
      showStatus(`✅ 已送到手機：${data.remote_path}\n現在打開 Kagi → 成就徽章/設定 → 「匯入本機題庫（.json）」選擇該檔案即可！`);
    }
  </script>
</body>
</html>
"""


class _Handler(BaseHTTPRequestHandler):
    def log_message(self, format: str, *args) -> None:  # noqa: A002
        pass

    def _send_json(self, payload: dict, status: int = 200) -> None:
        raw = json.dumps(payload, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def _read_json(self) -> dict:
        length = int(self.headers.get("Content-Length", "0"))
        body = self.rfile.read(length).decode("utf-8") if length > 0 else "{}"
        return json.loads(body)

    def do_GET(self) -> None:  # noqa: N802
        if self.path == "/" or self.path.startswith("/?"):
            raw = HTML_PAGE.encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)
        elif self.path == "/api/status":
            self._send_json(
                {
                    "has_env_key": bool(_load_env_key("GEMINI_API_KEY")),
                    "has_adb": _find_adb() is not None,
                    "output_dir": OUTPUT_DIR,
                }
            )
        else:
            self.send_error(404)

    def do_POST(self) -> None:  # noqa: N802
        try:
            data = self._read_json()
            if self.path == "/api/clean":
                res = clean_mainichi_article(
                    raw_input=str(data.get("raw", "")),
                    explicit_title=str(data.get("title", "")),
                )
                self._send_json(res.to_dict())
            elif self.path == "/api/generate":
                res = clean_mainichi_article(
                    raw_input=str(data.get("raw", "")),
                    explicit_title=str(data.get("title", "")),
                )
                pack, warnings = generate_kagi_pack(
                    clean_result=res,
                    api_key=str(data.get("api_key", "")),
                    target_levels=data.get("target_levels") or ["N5", "N4", "N3", "N2", "N1"],
                    total_questions=int(data.get("total_questions", 10)),
                    mode=str(data.get("mode", "private_verbatim")),
                    model=str(data.get("model", "gemini-2.5-flash")),
                    run_second_pass_qa=bool(data.get("run_second_pass_qa", True)),
                )
                out_path = os.path.join(OUTPUT_DIR, f"{pack['packId']}.json")
                with open(out_path, "w", encoding="utf-8") as f:
                    json.dump(pack, f, ensure_ascii=False, indent=2)
                self._send_json({"pack": pack, "warnings": warnings, "saved_path": out_path})
            elif self.path == "/api/adb_push":
                file_path = os.path.abspath(str(data.get("file_path", "")))
                if not file_path.startswith(os.path.abspath(OUTPUT_DIR)) or not os.path.isfile(file_path):
                    self._send_json({"error": "無效的題庫檔案路徑。"}, status=400)
                    return
                remote = _push_json_to_android_download(file_path)
                self._send_json({"remote_path": remote})
            else:
                self.send_error(404)
        except Exception as e:
            self._send_json({"error": str(e)}, status=400)


def main() -> None:
    server = ThreadingHTTPServer((HOST, PORT), _Handler)
    url = f"http://{HOST}:{PORT}"
    print(f"Kagi 每日新聞清洗與出題工坊已啟動：{url}")
    print("按 Ctrl+C 可停止伺服器。")
    threading.Timer(0.6, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\n已停止伺服器。")
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
