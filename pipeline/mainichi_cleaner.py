"""Mainichi Shimbun (mainichi.jp) text & HTML cleaner for Kagi JLPT pipeline.

Handles:
1. Optional HTML cleanup (removes <figure>, <figcaption>, <aside>, ad blocks,
   and cleanly separates <ruby><rb>漢字</rb><rt>かな</rt></ruby> without duplicating text).
2. Paywall / membership prompt truncation (e.g. この記事は有料記事です, 残りXXX文字).
3. Photo caption removal (e.g. ＝東京都千代田区で2026年...撮影, ＝〇〇提供, 写真を見る, 拡大).
4. In-article ads, related links, UI chrome, header metadata, and reporter bylines.
5. Smart Japanese parenthetical reading extraction:
   - Extracts phonetic furigana such as 脆弱（ぜいじゃく） or 強い（つよい） into
     furigana_entries while removing the inline parentheses from body text.
   - Preserves non-reading parentheticals such as 山田さん（54）, 人工知能（AI）,
     東京都（港区）, （同）, （など） intact.
"""

from __future__ import annotations

import html
import re
from dataclasses import asdict, dataclass, field
from html.parser import HTMLParser
from typing import Dict, List, Optional, Tuple


@dataclass
class FuriganaEntry:
    surface: str
    reading: str


@dataclass
class RemovedItem:
    reason: str
    text: str


@dataclass
class CleanResult:
    title: str
    clean_text: str
    paragraphs: List[str] = field(default_factory=list)
    furigana_entries: List[FuriganaEntry] = field(default_factory=list)
    removed_items: List[RemovedItem] = field(default_factory=list)

    def to_dict(self) -> dict:
        return {
            "title": self.title,
            "clean_text": self.clean_text,
            "paragraphs": self.paragraphs,
            "furigana_entries": [asdict(e) for e in self.furigana_entries],
            "removed_items": [asdict(r) for r in self.removed_items],
        }


# Paywall cutoff markers: truncate everything from this line onward
PAYWALL_CUTOFF_PATTERNS = [
    re.compile(r"この記事は有料記事です"),
    re.compile(r"残り\s*[0-9０-９,]+\s*文字"),
    re.compile(r"ここから有料"),
    re.compile(r"有料会員になると"),
    re.compile(r"ログインして続きを読む"),
    re.compile(r"無料会員登録で"),
    re.compile(r"会員登録して続きを読む"),
    re.compile(r"毎日新聞デジタルに申し込む"),
]

# Photo credit lines that directly describe a preceding photo caption line
PHOTO_CREDIT_PATTERN = re.compile(
    r"[＝=][^。\n]{1,60}(撮影|提供|代表撮影|共同|ロイター|AP|AFP|時事|本社ヘリ)"
)

# Photo caption markers typical of mainichi.jp
CAPTION_PATTERNS = [
    PHOTO_CREDIT_PATTERN,
    re.compile(r"[（(]写真[＝=][^）)]*[）)]"),
    re.compile(r"^写真[：:]"),
    re.compile(r"^(拡大|写真を拡大|写真を見る|画像を拡大|フォトギャラリー|写真特集)$"),
    re.compile(r"^【(写真特集|図解|グラフ|動画|映像)】"),
]

# In-article ads, navigation, recommendation blocks, UI chrome
AD_AND_CHROME_PATTERNS = [
    re.compile(r"^(PR|広告|ADVERTISEMENT|Sponsored|スポンサーリンク|おすすめ記事|あわせて読みたい|関連記事|関連記事をもっと見る|注目記事|アクセスランキング|最新ニュース)$", re.IGNORECASE),
    re.compile(r"^(あわせて読みたい|関連記事|おすすめ|PR)[：:\s]"),
    re.compile(r"^【(あわせて読みたい|関連記事|PR|広告|お知らせ|キャンペーン)】"),
    re.compile(r"^(有料記事|無料記事|速報|スクラップ|印刷|シェア|ポスト|ツイート|LINEで送る|ブックマーク|コピー|リンクをコピー|文字サイズ|保存|フォローする)$"),
    re.compile(r"^毎日新聞\s*\d{4}/\d{1,2}/\d{1,2}"),
    re.compile(r"^最終更新\s*\d{1,4}/\d{1,2}"),
    re.compile(r"^\d{4}年\d{1,2}月\d{1,2}日\s*(\d{1,2}時\d{1,2}分)?(\s*更新)?$"),
    re.compile(r"^[0-9０-９,]+\s*文字$"),
    re.compile(r"^このニュースをシェア"),
    re.compile(r"^毎日新聞ニュース"),
    re.compile(r"^©\s*The Mainichi Newspapers", re.IGNORECASE),
]

# Reporter bylines / wire credits at end of article
BYLINE_LINE_PATTERN = re.compile(
    r"^(【[^】]{1,24}】|[（(](共同|時事|ロイター|AP|AFP|編集委員|論説委員)[）)])$"
)
TRAILING_BYLINE_PATTERN = re.compile(r"\s*【[^】]{1,24}】\s*$")

# Common pure-kana words placed inside parentheses that are NOT phonetic readings
NON_READING_KANA_WORDS = {
    "など",
    "ほか",
    "すべて",
    "いずれも",
    "うち",
    "めど",
    "から",
    "まで",
    "ため",
    "のみ",
    "だけ",
    "ほど",
    "ころ",
    "ごろ",
    "ぶり",
    "ずつ",
    "いわば",
    "つまり",
    "すなわち",
    "たとえば",
    "いわゆる",
    "ほぼ",
    "約",
    "およそ",
    "それぞれ",
    "ともに",
    "とも",
    "いずれも",
    "かり",
    "仮名",
    "けい",
    "計",
    "どう",
    "同",
    "ひらがな",
    "カタカナ",
}

# Match kanji run (+ optional okurigana) immediately followed by parenthetical pure kana
PAREN_READING_PATTERN = re.compile(
    r"([\u4e00-\u9fff々ヶ〆ヵ]+)([ぁ-ん]{0,3})([（(])([ぁ-んァ-ヶー・]+)([）)])"
)

SKIP_HTML_TAGS = {"script", "style", "noscript", "aside", "nav", "footer", "header", "figure", "figcaption", "iframe", "button", "form"}
BLOCK_HTML_TAGS = {"p", "div", "section", "article", "h1", "h2", "h3", "h4", "li", "br"}
AD_CLASS_HINT = re.compile(r"\b(ad|ads|advert|banner|caption|figcaption|photo-caption|related|recommend|paywall|share|sns|pr-|promo)\b", re.IGNORECASE)


class _MainichiHTMLParser(HTMLParser):
    """Lightweight stdlib HTML parser that strips ads/captions and separates <ruby>."""

    def __init__(self) -> None:
        super().__init__(convert_charrefs=True)
        self.skip_depth = 0
        self.in_ruby = False
        self.in_rt = False
        self.in_rp = False
        self.ruby_base: List[str] = []
        self.ruby_rt: List[str] = []
        self.furigana: List[FuriganaEntry] = []
        self.removed: List[RemovedItem] = []
        self.chunks: List[str] = []
        self._skip_stack: List[Tuple[str, str]] = []

    def handle_starttag(self, tag: str, attrs: List[Tuple[str, Optional[str]]]) -> None:
        tag_l = tag.lower()
        attr_map = {k.lower(): (v or "") for k, v in attrs}
        cls_id = f"{attr_map.get('class', '')} {attr_map.get('id', '')}".strip()

        if self.skip_depth > 0:
            self.skip_depth += 1
            return

        if tag_l in SKIP_HTML_TAGS or (cls_id and AD_CLASS_HINT.search(cls_id)):
            reason = "CAPTION" if tag_l in {"figure", "figcaption"} or "caption" in cls_id.lower() else "AD_OR_NOISE"
            self.skip_depth = 1
            self._skip_stack.append((tag_l, reason))
            return

        if tag_l == "ruby":
            self.in_ruby = True
            self.ruby_base = []
            self.ruby_rt = []
        elif tag_l == "rt" and self.in_ruby:
            self.in_rt = True
        elif tag_l == "rp" and self.in_ruby:
            self.in_rp = True
        elif tag_l == "br":
            self.chunks.append("\n")

    def handle_endtag(self, tag: str) -> None:
        tag_l = tag.lower()
        if self.skip_depth > 0:
            self.skip_depth -= 1
            if self.skip_depth == 0 and self._skip_stack:
                skipped_tag, reason = self._skip_stack.pop()
                self.removed.append(RemovedItem(reason=reason, text=f"<{skipped_tag}> 區塊已移除"))
            return

        if tag_l == "rt" and self.in_ruby:
            self.in_rt = False
        elif tag_l == "rp" and self.in_ruby:
            self.in_rp = False
        elif tag_l == "ruby" and self.in_ruby:
            base = "".join(self.ruby_base).strip()
            rt = "".join(self.ruby_rt).strip()
            if base:
                self.chunks.append(base)
                if rt and rt != base:
                    self.furigana.append(FuriganaEntry(surface=base, reading=rt))
            self.in_ruby = False
            self.in_rt = False
            self.in_rp = False
            self.ruby_base = []
            self.ruby_rt = []
        elif tag_l in BLOCK_HTML_TAGS:
            self.chunks.append("\n")

    def handle_data(self, data: str) -> None:
        if self.skip_depth > 0 or self.in_rp:
            return
        if self.in_ruby:
            if self.in_rt:
                self.ruby_rt.append(data)
            else:
                self.ruby_base.append(data)
        else:
            self.chunks.append(data)


def _looks_like_html(raw: str) -> bool:
    return bool(re.search(r"<(p|div|article|section|ruby|figure|figcaption|br|span)\b", raw, re.IGNORECASE))


def _extract_parenthetical_furigana(text: str, entries: List[FuriganaEntry], seen: Dict[str, str]) -> str:
    """Replace phonetic reading parentheses like 脆弱（ぜいじゃく） while keeping non-readings."""

    def _repl(match: re.Match) -> str:
        kanji = match.group(1)
        okurigana = match.group(2)
        reading = match.group(4)

        # If okurigana is present, the parenthetical reading must end with the same okurigana
        # (e.g. 強い（つよい） -> valid; 発表する（はっぴょう） -> keep okurigana outside if mismatch)
        if okurigana and not reading.endswith(okurigana):
            # Not a reading of kanji+okurigana; leave untouched
            return match.group(0)

        # Reject known non-reading kana annotations (e.g. （など）, （めど）, （ほか）)
        if reading in NON_READING_KANA_WORDS:
            return match.group(0)

        # Reject multi-part kana notes containing middle dot unless it matches a compound name
        plain_reading = reading.replace("・", "")
        surface = kanji + okurigana

        # Phonological length sanity check: typical Japanese kanji has 1-4 morae
        min_len = max(1, len(kanji) + len(okurigana))
        max_len = len(kanji) * 5 + len(okurigana) + 2
        if not (min_len <= len(plain_reading) <= max_len):
            return match.group(0)

        # Avoid stripping katakana glosses for foreign acronyms/loanwords unless kanji>=2
        # Katakana readings for kanji DO happen in on'yomi dictionaries, but in Mainichi news
        # phonetic furigana is almost always hiragana (rarely katakana for biology/names).
        has_hiragana = bool(re.search(r"[ぁ-ん]", plain_reading))
        has_katakana = bool(re.search(r"[ァ-ヶ]", plain_reading))
        if has_katakana and not has_hiragana:
            # Katakana inside parens after kanji in Mainichi is often an alias/brand/term (e.g. 企業（スタートアップ）),
            # EXCEPT short biological/animal kanji like 熊（クマ） or 鯨（クジラ）. Keep conservative!
            if len(plain_reading) > len(kanji) * 3 + 1:
                return match.group(0)

        if surface not in seen:
            seen[surface] = reading
            entries.append(FuriganaEntry(surface=surface, reading=reading))

        return surface

    return PAREN_READING_PATTERN.sub(_repl, text)


def _is_caption_line(line: str) -> bool:
    return any(p.search(line) for p in CAPTION_PATTERNS)


def _is_ad_or_chrome_line(line: str) -> bool:
    return any(p.search(line) for p in AD_AND_CHROME_PATTERNS)


def _is_paywall_cutoff(line: str) -> bool:
    return any(p.search(line) for p in PAYWALL_CUTOFF_PATTERNS)


def clean_mainichi_article(raw_input: str, explicit_title: str = "") -> CleanResult:
    """Clean a raw mainichi.jp article (copied text or HTML) into pure Japanese body text."""
    furigana_entries: List[FuriganaEntry] = []
    seen_furigana: Dict[str, str] = {}
    removed_items: List[RemovedItem] = []

    text = raw_input.replace("\r\n", "\n").replace("\r", "\n")

    if _looks_like_html(text):
        parser = _MainichiHTMLParser()
        parser.feed(text)
        parser.close()
        text = "".join(parser.chunks)
        for fe in parser.furigana:
            if fe.surface not in seen_furigana:
                seen_furigana[fe.surface] = fe.reading
                furigana_entries.append(fe)
        removed_items.extend(parser.removed)
    else:
        text = html.unescape(text)

    # Normalize full-width spaces at edges and break into non-empty lines
    raw_lines = [re.sub(r"[ \t\u3000]+", " ", ln).strip() for ln in text.split("\n")]
    raw_lines = [ln for ln in raw_lines if ln]

    # Pass 1: Paywall cutoff + line-level filtering (track raw_idx to avoid eating non-adjacent headlines)
    kept_indexed: List[Tuple[int, str]] = []
    for idx, line in enumerate(raw_lines):
        if _is_paywall_cutoff(line):
            remaining = raw_lines[idx:]
            removed_items.append(
                RemovedItem(
                    reason="PAYWALL",
                    text=f"截斷付費牆／會員推銷區（共 {len(remaining)} 行，起點：{line[:40]}）",
                )
            )
            break

        if _is_caption_line(line):
            # Only strip an immediately adjacent non-headline caption line right before a ＝...撮影/提供 credit
            if PHOTO_CREDIT_PATTERN.search(line) and kept_indexed:
                prev_idx, prev_line = kept_indexed[-1]
                if (
                    prev_idx == idx - 1
                    and prev_idx > 0
                    and len(prev_line) <= 60
                    and not prev_line.endswith(("。", "？", "！", "」"))
                ):
                    kept_indexed.pop()
                    removed_items.append(RemovedItem(reason="CAPTION", text=prev_line))
            removed_items.append(RemovedItem(reason="CAPTION", text=line))
            continue

        if _is_ad_or_chrome_line(line):
            removed_items.append(RemovedItem(reason="AD_OR_NOISE", text=line))
            continue

        if BYLINE_LINE_PATTERN.match(line):
            removed_items.append(RemovedItem(reason="BYLINE", text=line))
            continue

        kept_indexed.append((idx, line))

    kept_lines: List[str] = [ln for _, ln in kept_indexed]

    # Pass 2: Infer title if the first line is a headline (doesn't end with 。 and there are body lines after it)
    title = explicit_title.strip()
    if not title and len(kept_lines) >= 2:
        first = kept_lines[0]
        if len(first) <= 65 and not first.endswith("。"):
            title = first
            kept_lines = kept_lines[1:]
    if not title and kept_lines:
        title = kept_lines[0][:40]

    # Pass 3: Strip trailing reporter byline attached to final paragraph + extract parenthetical furigana
    cleaned_paragraphs: List[str] = []
    for i, para in enumerate(kept_lines):
        if i == len(kept_lines) - 1:
            m_byline = TRAILING_BYLINE_PATTERN.search(para)
            if m_byline:
                removed_items.append(RemovedItem(reason="BYLINE", text=m_byline.group(0).strip()))
                para = para[: m_byline.start()].strip()

        if not para:
            continue

        # Remove inline photo tags like （写真＝...） that appear inside a paragraph
        def _strip_inline_photo(m: re.Match) -> str:
            removed_items.append(RemovedItem(reason="CAPTION", text=m.group(0)))
            return ""

        para = re.sub(r"[（(]写真[＝=][^）)]*[）)]", _strip_inline_photo, para).strip()
        if not para:
            continue

        # Extract true phonetic parenthetical readings while preserving (54), (AI), (港区), etc.
        para = _extract_parenthetical_furigana(para, furigana_entries, seen_furigana)

        # Clean up accidental double spaces after inline removals
        para = re.sub(r"\s{2,}", " ", para).strip()
        if para:
            cleaned_paragraphs.append(para)

    # Also extract furigana from title if present (so title stays clean too)
    if title:
        title = _extract_parenthetical_furigana(title, furigana_entries, seen_furigana)

    clean_text = "\n\n".join(cleaned_paragraphs)
    return CleanResult(
        title=title,
        clean_text=clean_text,
        paragraphs=cleaned_paragraphs,
        furigana_entries=furigana_entries,
        removed_items=removed_items,
    )
