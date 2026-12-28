const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_kagi_123";
const BOB_UID = "bob_kagi_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

function validUserProgress(uid, ts) {
  return {
    userId: uid,
    highestUnlockedStage: 1,
    completedStageIds: [],
    unlockedBadgeIds: [],
    currentStreak: 0,
    bestStreak: 0,
    totalUnlocks: 0,
    totalAttempts: 0,
    hapticEnabled: true,
    continuousVibrationEnabled: false,
    hapticHintMode: "FREQUENCY_GUIDE",
    furiganaEnabled: true,
    createdAt: ts,
    updatedAt: ts,
  };
}

before(async () => {
  const rules = fs.readFileSync("./firestore.rules", "utf8");
  testEnv = await initializeTestEnvironment({
    projectId: PROJECT_ID,
    firestore: {
      rules,
      host: emulatorHost,
      port: emulatorPort,
    },
  });
});

after(async () => {
  if (testEnv) {
    await testEnv.cleanup();
  }
});

beforeEach(async () => {
  if (testEnv) {
    await testEnv.clearFirestore();
  }
});

test("Public curriculumMeta and curriculumPacks are read-only for all clients (unauth & auth)", async () => {
  const now = new Date(Date.now() - 1000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("curriculumMeta").doc("current").set({
      version: 2,
      updatedAt: now,
      packs: [
        {
          packId: "news_20261228",
          title: "每日新聞精選 12/28",
          jlptLevels: ["N2", "N1"],
          questionCount: 15,
          updatedAt: now,
        },
      ],
    });
    await db.collection("curriculumPacks").doc("news_20261228").set({
      packId: "news_20261228",
      title: "每日新聞精選 12/28",
      version: 1,
      sourceName: "NHK News",
      publishedAt: now,
      stages: [],
    });
  });

  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();

  // Read allowed for both unauthenticated and authenticated users
  await assertSucceeds(unauthDb.collection("curriculumMeta").doc("current").get());
  await assertSucceeds(unauthDb.collection("curriculumPacks").doc("news_20261228").get());
  await assertSucceeds(aliceDb.collection("curriculumMeta").doc("current").get());
  await assertSucceeds(aliceDb.collection("curriculumPacks").doc("news_20261228").get());

  // Writes strictly denied for both unauthenticated and authenticated clients
  await assertFails(
    unauthDb.collection("curriculumMeta").doc("current").set({ version: 99, updatedAt: now, packs: [] })
  );
  await assertFails(
    aliceDb.collection("curriculumMeta").doc("current").update({ version: 99 })
  );
  await assertFails(
    unauthDb.collection("curriculumPacks").doc("news_20261228").set({ packId: "news_20261228" })
  );
  await assertFails(
    aliceDb.collection("curriculumPacks").doc("news_20261228").update({ title: "Tampered" })
  );
  await assertFails(
    aliceDb.collection("curriculumPacks").doc("news_20261228").delete()
  );
});

test("Unauthenticated user cannot read or write user progress or stage records", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).set(validUserProgress(ALICE_UID, now))
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("stageRecords").get()
  );
});

test("Owner can create progress, update unlock progress, and update PULSE_PATTERN & continuousVibrationEnabled", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserProgress(ALICE_UID, created))
  );

  // Action 1: Progress unlock & badges update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      highestUnlockedStage: 2,
      completedStageIds: ["stage_01"],
      unlockedBadgeIds: ["first_unlock"],
      currentStreak: 1,
      bestStreak: 1,
      totalUnlocks: 1,
      totalAttempts: 1,
      updatedAt: new Date(Date.now() - 3000),
    })
  );

  // Action 2: Preferences update with PULSE_PATTERN & continuousVibrationEnabled = true
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      hapticEnabled: true,
      continuousVibrationEnabled: true,
      hapticHintMode: "PULSE_PATTERN",
      furiganaEnabled: false,
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Action 2: Switch to EXAM_CHALLENGE & continuousVibrationEnabled = false
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      hapticEnabled: true,
      continuousVibrationEnabled: false,
      hapticHintMode: "EXAM_CHALLENGE",
      furiganaEnabled: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner cannot inject ghost fields, spoof userId, tamper timestamps, or send invalid continuousVibrationEnabled", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Ghost field rejected on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      ...validUserProgress(ALICE_UID, created),
      isAdmin: true,
    })
  );

  // Missing continuousVibrationEnabled rejected on create
  const missingContinuous = validUserProgress(ALICE_UID, created);
  delete missingContinuous.continuousVibrationEnabled;
  await assertFails(aliceDb.collection("users").doc(ALICE_UID).set(missingContinuous));

  // Wrong type for continuousVibrationEnabled rejected on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      ...validUserProgress(ALICE_UID, created),
      continuousVibrationEnabled: "true",
    })
  );

  // Spoofed userId rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserProgress(BOB_UID, created))
  );

  // Future timestamp rejected
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .set(validUserProgress(ALICE_UID, new Date(Date.now() + 60000)))
  );

  // Create valid doc first
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set(validUserProgress(ALICE_UID, created))
  );

  // Mutating immutable createdAt rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Invalid enum value rejected
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      hapticHintMode: "INVALID_MODE",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Non-boolean continuousVibrationEnabled rejected on update
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      continuousVibrationEnabled: 1,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Cross-user access to progress and stageRecords is strictly denied", async () => {
  const created = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await db.collection("users").doc(BOB_UID).set(validUserProgress(BOB_UID, created));
    await db
      .collection("users")
      .doc(BOB_UID)
      .collection("stageRecords")
      .doc("stage_01")
      .set({
        stageNumber: 1,
        grammarPoint: "〜は〜です",
        attempts: 1,
        perfectUnlock: true,
        createdAt: created,
        updatedAt: created,
      });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).update({
      totalUnlocks: 99,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("stageRecords").get()
  );
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("stageRecords").doc("stage_01").get()
  );
  // Top-level users list is always blocked
  await assertFails(aliceDb.collection("users").get());
});

test("Owner can record built-in and unlimited cloud news stageRecords (stageNumber > 100)", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Empty subcollection list succeeds (matches Kotlin snapshots() listener)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("stageRecords").get()
  );

  // Built-in stage create without redundant @DocumentId `id` field
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("stageRecords").doc("stage_01").set({
      stageNumber: 1,
      grammarPoint: "助詞「は」vs「が」",
      attempts: 1,
      perfectUnlock: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Cloud news stage with stageNumber > 100 (e.g. 2500) and custom news stageId succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("stageRecords")
      .doc("news_20261228_n1_vocab_2500")
      .set({
        stageNumber: 2500,
        grammarPoint: "N1 新聞詞彙「抜本的（ばっぽんてき）」",
        attempts: 1,
        perfectUnlock: true,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Boundary stageNumber = 1000000 succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("stageRecords")
      .doc("news_pack_max_id")
      .set({
        stageNumber: 1000000,
        grammarPoint: "〜を余儀なくされる",
        attempts: 2,
        perfectUnlock: false,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Exceeding 1000000 fails
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("stageRecords")
      .doc("news_pack_overflow")
      .set({
        stageNumber: 1000001,
        grammarPoint: "overflow",
        attempts: 1,
        perfectUnlock: true,
        createdAt: created,
        updatedAt: created,
      })
  );

  // Reject redundant `id` key on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("stageRecords").doc("stage_02").set({
      id: "stage_02",
      stageNumber: 2,
      grammarPoint: "助詞「に」vs「で」",
      attempts: 1,
      perfectUnlock: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update on cloud stageRecord succeeds
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("stageRecords")
      .doc("news_20261228_n1_vocab_2500")
      .update({
        attempts: 2,
        perfectUnlock: true,
        updatedAt: new Date(Date.now() - 1000),
      })
  );

  // Mutating stageNumber fails
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("stageRecords")
      .doc("news_20261228_n1_vocab_2500")
      .update({
        stageNumber: 9,
        updatedAt: new Date(Date.now() - 1000),
      })
  );
});

function validCustomPack(packId, ts, stageCount = 1) {
  const stages = [];
  for (let i = 1; i <= stageCount; i++) {
    stages.push({
      id: `${packId}_q${i}`,
      stageNumber: i,
      jlptLevel: "N2",
      questionType: "GRAMMAR",
      category: "新聞語法",
      grammarPoint: "〜をめぐって",
      sentenceBefore: "新法案",
      sentenceAfter: "議論が続いている。",
      furiganaHint: "しんほうあん（　）ぎろんが つづいている。",
      translationZh: "圍繞新法案的討論仍在持續。",
      options: [
        { id: "a", text: "をめぐって", reading: "o megutte" },
        { id: "b", text: "に反して", reading: "ni hanshite" },
        { id: "c", text: "をはじめ", reading: "o hajime" },
        { id: "d", text: "のおかげで", reading: "no okage de" },
      ],
      correctOptionIndex: 0,
      explanationZh: "「〜をめぐって」表示圍繞某議題展開討論或爭議。",
      packId,
      sourceTitle: "毎日新聞 練習包",
      sourceUrl: "",
    });
  }
  return {
    packId,
    title: "每日新聞私人精讀 12/28",
    version: 1,
    sourceName: "毎日新聞（私人精讀）",
    jlptLevels: ["N2"],
    questionCount: stageCount,
    stages,
    publishedAt: ts,
    createdAt: ts,
    updatedAt: ts,
  };
}

test("Private customPacks are strictly owner-only and enforce size/schema guards", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const created = new Date(Date.now() - 10000);
  const packId = "mainichi_20261228_private";

  // Owner can list empty collection and create a valid private pack
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).collection("customPacks").get());
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("customPacks")
      .doc(packId)
      .set(validCustomPack(packId, created, 2))
  );

  // Unauthenticated and other users are strictly denied read/list/write/delete
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("customPacks").doc(packId).get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("customPacks").doc(packId).get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("customPacks").get()
  );
  await assertFails(
    bobDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("customPacks")
      .doc(packId)
      .delete()
  );

  // Reject reserved builtin_core id
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("customPacks")
      .doc("builtin_core")
      .set(validCustomPack("builtin_core", created, 1))
  );

  // Reject > 50 stages per pack
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("customPacks")
      .doc("too_large_pack")
      .set(validCustomPack("too_large_pack", created, 51))
  );

  // Reject mismatched questionCount vs stages.length
  const badCount = validCustomPack("bad_count_pack", created, 2);
  badCount.questionCount = 5;
  await assertFails(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("customPacks")
      .doc("bad_count_pack")
      .set(badCount)
  );

  // Owner can update while keeping createdAt immutable, and delete
  const updatedPack = validCustomPack(packId, created, 3);
  updatedPack.version = 2;
  updatedPack.updatedAt = new Date(Date.now() - 1000);
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("customPacks")
      .doc(packId)
      .set(updatedPack)
  );
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("customPacks")
      .doc(packId)
      .delete()
  );
});
