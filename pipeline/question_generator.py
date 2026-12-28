"""JLPT N1-N5 grammar & vocabulary question pack generator + QA validator for Kagi.

Uses Python standard library HTTP calls to Gemini API (zero pip dependencies required).
Supports two copyright-aware modes:
- `private_verbatim`: Authentic cleaned sentences for N3-N1 + gentle fact-based rewrites
  for N5-N4. Strictly intended for personal local `.json` import or private `/users/{uid}/customPacks`.
- `public_original`: Extracts only grammar points, vocabulary targets, and topic concepts
  and authors 100% original sentences from scratch, enforced by an N-gram overlap guard.
"""

from __future__ import annotations

import json
import os
import re
import time
import urllib.error
import urllib.request
from datetime import datetime
from typing import Dict, List, Optional, Sequence, Tuple

from mainichi_cleaner import CleanResult

VALID_JLPT_LEVELS = ("N5", "N4", "N3", "N2", "N1")
VALID_QUESTION_TYPES = ("GRAMMAR", "VOCAB")
FORBIDDEN_LEFTOVER_PATTERNS = [
    re.compile(r"あわせて読みたい"),
    re.compile(r"関連記事"),
    re.compile(r"この記事は有料記事です"),
    re.compile(r"残り\s*\d+\s*文字"),
    re.compile(r"[＝=][^。]*撮影"),
    re.compile(r"写真[：:＝=]"),
    re.compile(r"\bPR\b"),
]
# Detect suspicious leftover inline reading like 脆弱（ぜいじゃく）
LEFTOVER_FURIGANA_PATTERN = re.compile(r"[\u4e00-\u9fff々ヶ]+[（(][ぁ-んァ-ヶー]{2,}[）)]")


def _load_env_key(env_name: str, repo_root: Optional[str] = None) -> str:
    val = os.environ.get(env_name, "").strip()
    if val:
        return val
    candidates = []
    if repo_root:
        candidates.append(os.path.join(repo_root, ".env"))
    candidates.append(os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), ".env"))
    candidates.append(os.path.join(os.path.dirname(os.path.abspath(__file__)), ".env"))
    for path in candidates:
        if os.path.isfile(path):
            try:
                with open(path, "r", encoding="utf-8") as f:
                    for line in f:
                        line = line.strip()
                        if not line or line.startswith("#") or "=" not in line:
                            continue
                        k, v = line.split("=", 1)
                        if k.strip() == env_name:
                            cleaned = v.strip().strip('"').strip("'")
                            if cleaned and cleaned != "MY_GEMINI_API_KEY":
                                return cleaned
            except OSError:
                pass
    return ""


def _longest_common_substring_len(a: str, b: str) -> int:
    """Compute longest common substring length (ignoring whitespace & punctuation)."""
    norm_a = re.sub(r"[\s、。・「」『』（）()]+", "", a)
    norm_b = re.sub(r"[\s、。・「」『』（）()]+", "", b)
    if not norm_a or not norm_b:
        return 0
    best = 0
    prev = [0] * (len(norm_b) + 1)
    for ch_a in norm_a:
        curr = [0] * (len(norm_b) + 1)
        for j, ch_b in enumerate(norm_b, 1):
            if ch_a == ch_b:
                curr[j] = prev[j - 1] + 1
                if curr[j] > best:
                    best = curr[j]
        prev = curr
    return best


def _has_balanced_parens(text: str) -> bool:
    pairs = {"（": "）", "(": ")", "「": "」", "『": "』"}
    closing = set(pairs.values())
    stack: List[str] = []
    for ch in text:
        if ch in pairs:
            stack.append(pairs[ch])
        elif ch in closing:
            if not stack or stack[-1] != ch:
                return False
            stack.pop()
    return len(stack) == 0


def validate_pack(
    pack: dict,
    source_clean_text: str = "",
    mode: str = "private_verbatim",
    max_public_overlap: int = 10,
) -> Tuple[dict, List[str]]:
    """Validate and sanitize a generated Kagi pack. Returns (cleaned_pack, warnings)."""
    warnings: List[str] = []
    raw_pack_id = str(pack.get("packId", "")).strip()
    pack_id = re.sub(r"[^a-zA-Z0-9_\-]", "_", raw_pack_id)[:128] or f"mainichi_{int(time.time())}"
    if pack_id == "builtin_core":
        pack_id = f"custom_{pack_id}"

    title = str(pack.get("title", "")).strip()[:120] or f"每日新聞題庫 {datetime.now().strftime('%m/%d')}"
    source_name = str(pack.get("sourceName", "")).strip()[:120]
    if not source_name:
        source_name = "毎日新聞（私人精讀）" if mode == "private_verbatim" else "時事原創改寫題庫"

    raw_stages = pack.get("stages")
    if not isinstance(raw_stages, list):
        return {}, ["stages 欄位不是陣列"]

    valid_stages: List[dict] = []
    seen_ids = set()

    for idx, st in enumerate(raw_stages, 1):
        if not isinstance(st, dict):
            warnings.append(f"第 {idx} 題格式錯誤，已略過")
            continue

        jlpt = str(st.get("jlptLevel", "N3")).strip().upper()
        if jlpt not in VALID_JLPT_LEVELS:
            warnings.append(f"第 {idx} 題 jlptLevel 無效（{jlpt}），已改為 N3")
            jlpt = "N3"

        qtype = str(st.get("questionType", "GRAMMAR")).strip().upper()
        if qtype not in VALID_QUESTION_TYPES:
            qtype = "GRAMMAR"

        before = str(st.get("sentenceBefore", ""))
        after = str(st.get("sentenceAfter", ""))
        raw_opts = st.get("options")
        if not isinstance(raw_opts, list) or len(raw_opts) != 4:
            warnings.append(f"第 {idx} 題選項數量不是 4 個，已略過")
            continue

        options: List[dict] = []
        opt_texts = set()
        bad_opt = False
        for oi, opt in enumerate(raw_opts):
            if not isinstance(opt, dict):
                bad_opt = True
                break
            otext = str(opt.get("text", "")).strip()
            oreading = str(opt.get("reading", "")).strip()
            if not otext or len(otext) > 14 or otext in opt_texts:
                bad_opt = True
                break
            opt_texts.add(otext)
            options.append({"id": chr(ord("a") + oi), "text": otext, "reading": oreading})
        if bad_opt:
            warnings.append(f"第 {idx} 題選項有重複、空白或超過轉盤長度上限（14 字），已略過")
            continue

        try:
            correct_idx = int(st.get("correctOptionIndex", -1))
        except (TypeError, ValueError):
            correct_idx = -1
        if not (0 <= correct_idx < 4):
            warnings.append(f"第 {idx} 題 correctOptionIndex 無效，已略過")
            continue

        full_sentence = f"{before}{options[correct_idx]['text']}{after}"
        if len(full_sentence) < 6:
            warnings.append(f"第 {idx} 題完整句子過短，已略過")
            continue
        if not _has_balanced_parens(full_sentence):
            warnings.append(f"第 {idx} 題括號未閉合（{full_sentence[:24]}…），已略過")
            continue
        if any(p.search(full_sentence) for p in FORBIDDEN_LEFTOVER_PATTERNS):
            warnings.append(f"第 {idx} 題含殘留廣告／圖說字樣，已略過")
            continue
        if LEFTOVER_FURIGANA_PATTERN.search(full_sentence):
            warnings.append(f"第 {idx} 題仍殘留內文括弧發音，已略過")
            continue

        if mode == "public_original" and source_clean_text:
            overlap = _longest_common_substring_len(full_sentence, source_clean_text)
            if overlap >= max_public_overlap:
                warnings.append(
                    f"第 {idx} 題與原文連續重疊達 {overlap} 字（原創改寫模式上限 {max_public_overlap - 1}），已攔截以保護版權"
                )
                continue

        stage_num = len(valid_stages) + 1
        sid = f"{pack_id}_q{stage_num:02d}"
        while sid in seen_ids:
            stage_num += 1
            sid = f"{pack_id}_q{stage_num:02d}"
        seen_ids.add(sid)

        category = str(st.get("category", "")).strip()[:40] or ("新聞詞彙" if qtype == "VOCAB" else "新聞語法")
        grammar_point = str(st.get("grammarPoint", "")).strip()[:120] or category
        furigana_hint = str(st.get("furiganaHint", "")).strip()
        translation_zh = str(st.get("translationZh", "")).strip()
        explanation_zh = str(st.get("explanationZh", "")).strip()
        source_title = "" if mode == "public_original" else str(st.get("sourceTitle", title)).strip()[:120]

        valid_stages.append(
            {
                "id": sid,
                "stageNumber": stage_num,
                "jlptLevel": jlpt,
                "questionType": qtype,
                "category": category,
                "grammarPoint": grammar_point,
                "sentenceBefore": before,
                "sentenceAfter": after,
                "furiganaHint": furigana_hint,
                "translationZh": translation_zh,
                "options": options,
                "correctOptionIndex": correct_idx,
                "explanationZh": explanation_zh,
                "packId": pack_id,
                "sourceTitle": source_title,
                "sourceUrl": "",
            }
        )

    if len(valid_stages) > 50:
        warnings.append(f"題數超過單包上限 50 題，已截保留前 50 題")
        valid_stages = valid_stages[:50]

    jlpt_levels = sorted(
        {s["jlptLevel"] for s in valid_stages},
        key=lambda lv: VALID_JLPT_LEVELS.index(lv),
    )

    cleaned_pack = {
        "packId": pack_id,
        "title": title,
        "version": int(pack.get("version", 1) or 1),
        "mode": mode,
        "sourceName": source_name,
        "jlptLevels": jlpt_levels,
        "questionCount": len(valid_stages),
        "publishedAtMillis": int(pack.get("publishedAtMillis") or int(time.time() * 1000)),
        "stages": valid_stages,
    }
    return cleaned_pack, warnings


def _build_generation_prompt(
    clean_result: CleanResult,
    target_levels: Sequence[str],
    total_questions: int,
    mode: str,
) -> str:
    levels_str = ", ".join(target_levels)
    furigana_block = (
        "\n".join(f"- {e.surface} → {e.reading}" for e in clean_result.furigana_entries[:40])
        if clean_result.furigana_entries
        else "（無括弧標音）"
    )

    if mode == "public_original":
        mode_instruction = (
            "【模式：原創改寫（可公開分享，嚴禁照抄原句）】\n"
            "請只從下方文章提取值得學習的日語語法點、詞彙與時事主題概念，"
            "每一題都必須「從零編寫全新的原創日文例句」，不可照抄原文句子（任意連續 8 字以上不得與原文相同）。"
        )
    else:
        mode_instruction = (
            "【模式：個人私人精讀】\n"
            "- N3 / N2 / N1 題目：優先直接改編／節錄下方已清洗的新聞原句來挖空核心書面語法與關鍵詞彙。\n"
            "- N5 / N4 題目：將同一篇新聞的事實改寫為簡短自然的「やさしい日本語（N5/N4 句型與基礎詞彙）」再挖空出題，讓初級學習者也能看懂整句。"
        )

    return f"""你是專業的 JLPT 日語測驗命題專家，正在為 Android 轉盤遊戲「語法開鎖 Kagi」建立題庫。

{mode_instruction}

【出題要求】
1. 總題數：{total_questions} 題，平均分配在這些 JLPT 等級：{levels_str}。
2. 同時包含 `GRAMMAR`（語法／助詞／接續／文型）與 `VOCAB`（核心詞彙／形近詞／搭配詞）兩種題型，比例大約各半。
3. 每題必須拆成 `sentenceBefore` + 空格 + `sentenceAfter`，拼回 `sentenceBefore + 正解選項text + sentenceAfter` 必須是 100% 通順、無括號殘留、無重複假名的自然日文句子。
4. 每題恰好 4 個選項（`id` 為 a/b/c/d），每個選項 `text` 不可超過 12 個字（避免轉盤擠爆），`reading` 填羅馬拼音或假名讀音。
5. 【關鍵品質】4 個選項中「有且僅有 1 個」在語法與語意上完全成立！其餘 3 個干擾項必須具備誘答性（詞性相近或語氣對比，如 おかげで vs せいで、によって vs に対して），但不可出現雙重正解。
6. `furiganaHint` 必須是整句的平假名讀音提示，空格處以 `（　）` 標示；請優先參考下方已從新聞抽出的正確讀音表。
7. `translationZh` 與 `explanationZh` 使用自然流暢的**繁體中文（台灣用語）**，解析要說明正解用法與為什麼主要干擾項不對。

【文章標題】
{clean_result.title}

【已從原文抽出的漢字發音對照表】
{furigana_block}

【清洗後的文章正文】
{clean_result.clean_text[:6000]}

請直接回傳合法 JSON（不要包 markdown 圍欄以外的多餘說明），格式如下：
{{
  "title": "簡短題庫標題（例如：每日新聞精讀：主題名）",
  "stages": [
    {{
      "jlptLevel": "N2",
      "questionType": "GRAMMAR",
      "category": "新聞語法",
      "grammarPoint": "「〜をめぐって」圍繞某議題",
      "sentenceBefore": "新法案",
      "sentenceAfter": "、与野党の議論が続いている。",
      "furiganaHint": "しんほうあん（　）、よやとうの ぎろんが つづいている。",
      "translationZh": "圍繞新法案，朝野政黨的討論仍在持續。",
      "options": [
        {{"id": "a", "text": "をめぐって", "reading": "o megutte"}},
        {{"id": "b", "text": "のおかげで", "reading": "no okage de"}},
        {{"id": "c", "text": "をはじめ", "reading": "o hajime"}},
        {{"id": "d", "text": "に反して", "reading": "ni hanshite"}}
      ],
      "correctOptionIndex": 0,
      "explanationZh": "「〜をめぐって」表示圍繞特定議題展開討論或爭議。...",
      "sourceTitle": "{clean_result.title}"
    }}
  ]
}}"""


def _call_gemini_json(prompt: str, api_key: str, model: str = "gemini-2.5-flash") -> dict:
    url = f"https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent?key={api_key}"
    body = {
        "contents": [{"role": "user", "parts": [{"text": prompt}]}],
        "generationConfig": {
            "temperature": 0.4,
            "responseMimeType": "application/json",
        },
    }
    req = urllib.request.Request(
        url,
        data=json.dumps(body).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    try:
        with urllib.request.urlopen(req, timeout=90) as resp:
            raw = resp.read().decode("utf-8")
    except urllib.error.HTTPError as e:
        detail = e.read().decode("utf-8", errors="replace")[:400]
        raise RuntimeError(f"Gemini API HTTP {e.code}: {detail}") from e
    except urllib.error.URLError as e:
        raise RuntimeError(f"無法連線至 Gemini API：{e.reason}") from e

    data = json.loads(raw)
    candidates = data.get("candidates") or []
    if not candidates:
        raise RuntimeError(f"Gemini API 未回傳候選內容：{raw[:300]}")
    parts = candidates[0].get("content", {}).get("parts", [])
    text = "".join(p.get("text", "") for p in parts).strip()
    # Strip optional code fences if model returned them
    if text.startswith("```"):
        text = re.sub(r"^```(?:json)?\s*", "", text)
        text = re.sub(r"\s*```$", "", text)
    return json.loads(text)


def verify_unique_answers(pack: dict, api_key: str, model: str = "gemini-2.5-flash") -> Tuple[dict, List[str]]:
    """Second-pass LLM check rejecting questions with ambiguous / multiple valid answers."""
    stages = pack.get("stages") or []
    if not stages:
        return pack, []

    compact = []
    for s in stages:
        compact.append(
            {
                "id": s["id"],
                "jlptLevel": s["jlptLevel"],
                "questionType": s["questionType"],
                "sentence": f"{s['sentenceBefore']}（＿＿＿）{s['sentenceAfter']}",
                "options": [o["text"] for o in s["options"]],
                "claimedCorrectIndex": s["correctOptionIndex"],
            }
        )

    prompt = (
        "你是嚴格的日語測驗審題員。請逐題檢查以下 4 選 1 題目：\n"
        "1. 宣稱的答案 `claimedCorrectIndex` 是否確實正確且自然？\n"
        "2. 其他 3 個選項中是否有任何一個也能合理填入造成雙重正解？\n"
        "請回傳 JSON：{\"results\": [{\"id\": \"...\", \"ok\": true/false, \"reason\": \"簡短說明\"}]}\n\n"
        + json.dumps(compact, ensure_ascii=False, indent=2)
    )
    review = _call_gemini_json(prompt, api_key=api_key, model=model)
    verdicts = {r.get("id"): r for r in (review.get("results") or []) if isinstance(r, dict)}

    kept = []
    warnings: List[str] = []
    for s in stages:
        v = verdicts.get(s["id"])
        if v is not None and v.get("ok") is False:
            warnings.append(f"二審淘汰 {s['id']}（{s['grammarPoint']}）：{v.get('reason', '可能存在雙重正解或語意不自然')}")
        else:
            kept.append(s)

    for idx, s in enumerate(kept, 1):
        s["stageNumber"] = idx
    pack = dict(pack)
    pack["stages"] = kept
    pack["questionCount"] = len(kept)
    pack["jlptLevels"] = sorted(
        {s["jlptLevel"] for s in kept},
        key=lambda lv: VALID_JLPT_LEVELS.index(lv),
    )
    return pack, warnings


def generate_kagi_pack(
    clean_result: CleanResult,
    api_key: Optional[str] = None,
    target_levels: Sequence[str] = VALID_JLPT_LEVELS,
    total_questions: int = 10,
    mode: str = "private_verbatim",
    model: str = "gemini-2.5-flash",
    run_second_pass_qa: bool = True,
    pack_id_prefix: str = "mainichi",
) -> Tuple[dict, List[str]]:
    """Generate, validate, and optionally double-check a Kagi JSON question pack."""
    if not clean_result.clean_text.strip():
        raise ValueError("清洗後的文章正文為空，無法出題。")

    resolved_key = (api_key or "").strip() or _load_env_key("GEMINI_API_KEY")
    if not resolved_key:
        raise ValueError("找不到 GEMINI_API_KEY。請在網頁介面輸入 API Key，或在專案根目錄 .env 設定 GEMINI_API_KEY。")

    levels = [lv.upper() for lv in target_levels if lv.upper() in VALID_JLPT_LEVELS] or list(VALID_JLPT_LEVELS)
    count = max(1, min(30, int(total_questions)))

    prompt = _build_generation_prompt(
        clean_result=clean_result,
        target_levels=levels,
        total_questions=count,
        mode=mode,
    )
    raw_pack = _call_gemini_json(prompt, api_key=resolved_key, model=model)

    date_tag = datetime.now().strftime("%Y%m%d_%H%M%S")
    mode_tag = "priv" if mode == "private_verbatim" else "orig"
    raw_pack["packId"] = f"{pack_id_prefix}_{mode_tag}_{date_tag}"
    raw_pack["version"] = 1
    raw_pack["sourceName"] = "毎日新聞（私人精讀）" if mode == "private_verbatim" else "時事原創改寫題庫"
    raw_pack["publishedAtMillis"] = int(time.time() * 1000)
    if not raw_pack.get("title"):
        raw_pack["title"] = f"每日新聞：{clean_result.title[:30]}"

    validated, warnings = validate_pack(
        raw_pack,
        source_clean_text=clean_result.clean_text,
        mode=mode,
    )

    if run_second_pass_qa and validated.get("stages"):
        try:
            validated, qa_warnings = verify_unique_answers(validated, api_key=resolved_key, model=model)
            warnings.extend(qa_warnings)
        except Exception as e:
            warnings.append(f"二審唯一正解檢查跳過（{e}），已保留初審通過題目")

    return validated, warnings
