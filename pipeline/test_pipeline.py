"""Unit tests for mainichi.jp cleaner and Kagi question pack QA validator."""

from __future__ import annotations

import os
import sys
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

from mainichi_cleaner import clean_mainichi_article
from question_generator import validate_pack


SAMPLE_MAINICHI_RAW = """政府、新たなデジタル施策を発表
毎日新聞 2026/12/28 10:30（最終更新 12/28 11:05）
有料記事
1250文字
シェア
ポスト
LINEで送る

記者会見で説明する山田太郎さん（54）
＝東京都千代田区で2026年12月28日、佐藤花子撮影
写真を拡大

　政府は28日、行政手続きの脆弱（ぜいじゃく）な基盤を改めるため、人工知能（AI）を活用した新たなデジタル施策を発表した。
あわせて読みたい
PR
　関係者は「従来の仕組みには忖度（そんたく）や縦割り（たてわり）の弊害が根強い（ねづよい）」と指摘している。東京都（港区）などの自治体で試験導入を始める方針（など）を示した。【東京・鈴木一郎】

この記事は有料記事です
残り800文字
ログインして続きを読む
無料会員登録で全文閲覧できます
"""

SAMPLE_HTML_WITH_RUBY = """
<article>
  <figure><img src="a.jpg"/><figcaption>会見の様子＝東京都で撮影</figcaption></figure>
  <aside class="ad-banner">PR おすすめ記事</aside>
  <p><ruby><rb>政府</rb><rt>せいふ</rt></ruby>は<ruby>新<rt>あたら</rt></ruby>しい<ruby>法案<rt>ほうあん</rt></ruby>を提出した。</p>
</article>
"""


class TestMainichiCleaner(unittest.TestCase):
    def test_removes_ads_captions_paywall_and_extracts_true_readings(self) -> None:
        res = clean_mainichi_article(SAMPLE_MAINICHI_RAW)

        self.assertEqual(res.title, "政府、新たなデジタル施策を発表")
        # Ads, chrome, photo captions, byline, paywall must all be gone
        for forbidden in [
            "毎日新聞 2026",
            "有料記事",
            "佐藤花子撮影",
            "記者会見で説明する山田太郎さん（54）",
            "写真を拡大",
            "あわせて読みたい",
            "PR",
            "鈴木一郎",
            "この記事は有料記事です",
            "残り800文字",
            "ログインして続きを読む",
        ]:
            self.assertNotIn(forbidden, res.clean_text)

        # True phonetic readings removed from body and recorded in furigana_entries
        self.assertIn("脆弱な基盤", res.clean_text)
        self.assertNotIn("（ぜいじゃく）", res.clean_text)
        self.assertIn("忖度や縦割りの弊害が根強い", res.clean_text)
        self.assertNotIn("（そんたく）", res.clean_text)
        self.assertNotIn("（ねづよい）", res.clean_text)

        furigana_map = {e.surface: e.reading for e in res.furigana_entries}
        self.assertEqual(furigana_map.get("脆弱"), "ぜいじゃく")
        self.assertEqual(furigana_map.get("忖度"), "そんたく")
        self.assertEqual(furigana_map.get("縦割り"), "たてわり")
        self.assertEqual(furigana_map.get("根強い"), "ねづよい")

        # Non-reading parentheticals MUST be preserved
        self.assertIn("人工知能（AI）", res.clean_text)
        self.assertIn("東京都（港区）", res.clean_text)
        self.assertIn("方針（など）", res.clean_text)

        # Audit log recorded all categories
        reasons = {r.reason for r in res.removed_items}
        self.assertIn("PAYWALL", reasons)
        self.assertIn("CAPTION", reasons)
        self.assertIn("AD_OR_NOISE", reasons)
        self.assertIn("BYLINE", reasons)

    def test_preserves_age_parentheses_in_body_text(self) -> None:
        raw = "タイトル\n\n田中花子さん（45）は「技術革新は不可欠だ」と述べた。"
        res = clean_mainichi_article(raw)
        self.assertIn("田中花子さん（45）", res.clean_text)
        self.assertEqual(res.furigana_entries, [])

    def test_html_ruby_and_figure_stripping(self) -> None:
        res = clean_mainichi_article(SAMPLE_HTML_WITH_RUBY, explicit_title="法案提出")
        self.assertEqual(res.clean_text, "政府は新しい法案を提出した。")
        self.assertNotIn("せいふ", res.clean_text)
        self.assertNotIn("会見の様子", res.clean_text)
        self.assertNotIn("PR", res.clean_text)
        fmap = {e.surface: e.reading for e in res.furigana_entries}
        self.assertEqual(fmap.get("政府"), "せいふ")
        self.assertEqual(fmap.get("法案"), "ほうあん")


class TestPackValidator(unittest.TestCase):
    def test_validates_good_stage_and_rejects_bad_ones(self) -> None:
        raw_pack = {
            "packId": "builtin_core",  # reserved -> should be renamed safely
            "title": "每日新聞測試包",
            "stages": [
                # Good stage
                {
                    "jlptLevel": "N2",
                    "questionType": "GRAMMAR",
                    "category": "新聞語法",
                    "grammarPoint": "〜をめぐって",
                    "sentenceBefore": "新法案",
                    "sentenceAfter": "議論が続いている。",
                    "furiganaHint": "しんほうあん（　）ぎろんが つづいている。",
                    "translationZh": "圍繞新法案的討論仍在持續。",
                    "options": [
                        {"id": "a", "text": "をめぐって", "reading": "o megutte"},
                        {"id": "b", "text": "に反して", "reading": "ni hanshite"},
                        {"id": "c", "text": "をはじめ", "reading": "o hajime"},
                        {"id": "d", "text": "のおかげで", "reading": "no okage de"},
                    ],
                    "correctOptionIndex": 0,
                    "explanationZh": "圍繞某議題展開討論。",
                },
                # Bad stage: leftover furigana parentheses
                {
                    "jlptLevel": "N1",
                    "questionType": "VOCAB",
                    "category": "新聞詞彙",
                    "grammarPoint": "脆弱",
                    "sentenceBefore": "基盤が脆弱（ぜいじゃく）",
                    "sentenceAfter": "だ。",
                    "furiganaHint": "",
                    "translationZh": "",
                    "options": [
                        {"id": "a", "text": "な状態", "reading": "na joutai"},
                        {"id": "b", "text": "な結果", "reading": "na kekka"},
                        {"id": "c", "text": "な目的", "reading": "na mokuteki"},
                        {"id": "d", "text": "な手段", "reading": "na shudan"},
                    ],
                    "correctOptionIndex": 0,
                    "explanationZh": "",
                },
                # Bad stage: unbalanced parenthesis
                {
                    "jlptLevel": "N3",
                    "questionType": "GRAMMAR",
                    "category": "助詞",
                    "grammarPoint": "に",
                    "sentenceBefore": "東京都（港区",
                    "sentenceAfter": "住んでいる。",
                    "furiganaHint": "",
                    "translationZh": "",
                    "options": [
                        {"id": "a", "text": "に", "reading": "ni"},
                        {"id": "b", "text": "を", "reading": "o"},
                        {"id": "c", "text": "が", "reading": "ga"},
                        {"id": "d", "text": "へ", "reading": "e"},
                    ],
                    "correctOptionIndex": 0,
                    "explanationZh": "",
                },
            ],
        }
        cleaned, warnings = validate_pack(raw_pack, mode="private_verbatim")
        self.assertNotEqual(cleaned["packId"], "builtin_core")
        self.assertEqual(cleaned["questionCount"], 1)
        self.assertEqual(len(warnings), 2)

    def test_public_original_mode_blocks_verbatim_overlap(self) -> None:
        source_text = "政府は行政手続きの脆弱な基盤を改めるため、新たなデジタル施策を発表した。"
        raw_pack = {
            "packId": "pub_test",
            "title": "原創測試",
            "stages": [
                {
                    "jlptLevel": "N2",
                    "questionType": "GRAMMAR",
                    "category": "目的",
                    "grammarPoint": "〜ため",
                    "sentenceBefore": "政府は行政手続きの脆弱な基盤を改める",
                    "sentenceAfter": "、新たなデジタル施策を発表した。",
                    "furiganaHint": "",
                    "translationZh": "",
                    "options": [
                        {"id": "a", "text": "ため", "reading": "tame"},
                        {"id": "b", "text": "のに", "reading": "noni"},
                        {"id": "c", "text": "ほど", "reading": "hodo"},
                        {"id": "d", "text": "きり", "reading": "kiri"},
                    ],
                    "correctOptionIndex": 0,
                    "explanationZh": "",
                }
            ],
        }
        cleaned, warnings = validate_pack(
            raw_pack,
            source_clean_text=source_text,
            mode="public_original",
            max_public_overlap=10,
        )
        self.assertEqual(cleaned["questionCount"], 0)
        self.assertTrue(any("重疊" in w for w in warnings))


if __name__ == "__main__":
    unittest.main(verbosity=2)
