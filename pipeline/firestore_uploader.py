"""Optional Firestore uploader for Kagi packs (works on 100% free Firebase Spark plan).

Copyright safety guardrail:
- `--target personal --uid <FIREBASE_UID>`: Uploads to `/users/<UID>/customPacks/<packId>`
  (owner-only private pack synced across your own phones via Google Sign-In).
- `--target public`: Uploads to `/curriculumPacks/<packId>` + updates `/curriculumMeta/current`.
  Strictly REFUSES packs whose `mode` is not `public_original` so verbatim news sentences
  are never accidentally published to the public read-only catalog.
"""

from __future__ import annotations

import argparse
import json
import os
import sys
from datetime import datetime, timezone
from typing import Optional

DEFAULT_DATABASE_ID = "ai-studio-android-kagi-e03c6130-5c24-421d-9379-7a62263ce4b4"


def _get_firestore_client(service_account_path: str, database_id: str = DEFAULT_DATABASE_ID):
    try:
        import firebase_admin
        from firebase_admin import credentials, firestore
    except ImportError as e:
        raise RuntimeError(
            "尚未安裝 firebase-admin。如需直接上傳至 Firestore，請先執行：\n"
            "  pip install firebase-admin\n"
            "（若不想裝 firebase-admin，也可直接將產出的 .json 透過手機「匯入本機題庫（.json）」或 adb push 匯入！）"
        ) from e

    if not os.path.isfile(service_account_path):
        raise FileNotFoundError(f"找不到 Firebase Service Account 金鑰檔：{service_account_path}")

    if not firebase_admin._apps:
        cred = credentials.Certificate(service_account_path)
        firebase_admin.initialize_app(cred)

    return firestore.client(database_id=database_id)


def upload_pack_to_firestore(
    pack: dict,
    service_account_path: str,
    target: str = "personal",
    uid: Optional[str] = None,
    database_id: str = DEFAULT_DATABASE_ID,
) -> str:
    """Upload a validated Kagi pack dict to Firestore."""
    from firebase_admin import firestore

    pack_id = pack["packId"]
    stages = pack.get("stages") or []
    if not stages:
        raise ValueError("題庫包沒有任何有效題目，取消上傳。")
    if len(stages) > 50:
        raise ValueError("單包題數超過 50 題上限，請分包後再上傳。")

    mode = pack.get("mode", "private_verbatim")
    if target == "public" and mode != "public_original":
        raise PermissionError(
            "版權安全防護已攔截：此題庫包為「私人原句精讀（private_verbatim）」模式，"
            "禁止上傳至公開 /curriculumPacks！請改上傳至個人私人區（--target personal --uid <UID>），"
            "或改用「原創改寫（public_original）」模式重新出題。"
        )

    db = _get_firestore_client(service_account_path, database_id=database_id)
    published_ms = int(pack.get("publishedAtMillis") or 0)
    published_dt = (
        datetime.fromtimestamp(published_ms / 1000.0, tz=timezone.utc)
        if published_ms > 0
        else datetime.now(timezone.utc)
    )

    if target == "personal":
        if not uid or not uid.strip():
            raise ValueError("上傳至私人題庫區必須提供您的 Firebase UID（--uid）。")
        uid = uid.strip()
        doc_ref = db.collection("users").document(uid).collection("customPacks").document(pack_id)
        existing = doc_ref.get()
        created_at = existing.to_dict().get("createdAt") if existing.exists else firestore.SERVER_TIMESTAMP

        payload = {
            "packId": pack_id,
            "title": pack["title"],
            "version": int(pack.get("version", 1)),
            "sourceName": pack.get("sourceName", "毎日新聞（私人精讀）"),
            "jlptLevels": pack.get("jlptLevels", ["N3"]),
            "questionCount": len(stages),
            "stages": stages,
            "publishedAt": published_dt,
            "createdAt": created_at,
            "updatedAt": firestore.SERVER_TIMESTAMP,
        }
        doc_ref.set(payload)
        return f"users/{uid}/customPacks/{pack_id}"

    if target == "public":
        pack_ref = db.collection("curriculumPacks").document(pack_id)
        pack_payload = {
            "packId": pack_id,
            "title": pack["title"],
            "version": int(pack.get("version", 1)),
            "sourceName": pack.get("sourceName", "時事原創改寫題庫"),
            "publishedAt": published_dt,
            "stages": stages,
        }
        pack_ref.set(pack_payload)

        meta_ref = db.collection("curriculumMeta").document("current")
        meta_snap = meta_ref.get()
        meta_data = meta_snap.to_dict() if meta_snap.exists else {}
        next_ver = int(meta_data.get("version", 0)) + 1
        existing_packs = [p for p in (meta_data.get("packs") or []) if p.get("packId") != pack_id]
        now_utc = datetime.now(timezone.utc)
        existing_packs.insert(
            0,
            {
                "packId": pack_id,
                "title": pack["title"],
                "jlptLevels": pack.get("jlptLevels", ["N3"]),
                "questionCount": len(stages),
                "updatedAt": now_utc,
            },
        )
        meta_ref.set(
            {
                "version": next_ver,
                "updatedAt": now_utc,
                "packs": existing_packs,
            }
        )
        return f"curriculumPacks/{pack_id} (catalog v{next_ver})"

    raise ValueError(f"不支援的 target：{target}（請用 personal 或 public）")


def main() -> int:
    parser = argparse.ArgumentParser(description="Upload Kagi JSON pack to Firestore.")
    parser.add_argument("json_file", help="Path to generated Kagi .json pack")
    parser.add_argument("--key", required=True, help="Path to Firebase Admin Service Account JSON")
    parser.add_argument("--target", choices=["personal", "public"], default="personal")
    parser.add_argument("--uid", default="", help="Your Firebase UID (required for --target personal)")
    parser.add_argument("--database", default=DEFAULT_DATABASE_ID)
    args = parser.parse_args()

    with open(args.json_file, "r", encoding="utf-8") as f:
        pack = json.load(f)

    dest = upload_pack_to_firestore(
        pack=pack,
        service_account_path=args.key,
        target=args.target,
        uid=args.uid,
        database_id=args.database,
    )
    print(f"Upload succeeded -> {dest}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
