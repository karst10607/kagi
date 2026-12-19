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

test("Owner can create progress, update unlock progress, and update settings", async () => {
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
      updatedAt: new Date(Date.now() - 2000),
    })
  );

  // Action 2: Preferences update
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      hapticEnabled: true,
      hapticHintMode: "EXAM_CHALLENGE",
      furiganaEnabled: false,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Owner cannot inject ghost fields, spoof userId, tamper timestamps, or mutate createdAt", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Ghost field rejected on create
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).set({
      ...validUserProgress(ALICE_UID, created),
      isAdmin: true,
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

test("Owner can list, create, and update stageRecords with Kotlin-aligned payloads", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  // Empty subcollection list succeeds (matches Kotlin snapshots() listener)
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("stageRecords").get()
  );

  // Create without redundant @DocumentId `id` field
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

  // Partial update on stageRecord succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("stageRecords").doc("stage_01").update({
      attempts: 2,
      perfectUnlock: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Mutating stageNumber fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("stageRecords").doc("stage_01").update({
      stageNumber: 9,
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});
