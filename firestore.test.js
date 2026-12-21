const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_123";
const BOB_UID = "bob_456";

const [emulatorHost, emulatorPortStr] = (process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085").split(":");
const emulatorPort = parseInt(emulatorPortStr, 10);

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

function validPrefsPayload(uid, createdAt = new Date(Date.now() - 5000)) {
  return {
    userId: uid,
    assistantName: "JARVIS",
    userAddressName: "Krishna",
    language: "HINGLISH",
    voicePersona: "AANYA",
    hdHumanVoiceEnabled: true,
    friendlyCompanionMode: true,
    conciseReplies: true,
    createdAt,
    updatedAt: createdAt,
  };
}

function validMemoryPayload(uid, createdAt = new Date(Date.now() - 5000)) {
  return {
    userId: uid,
    category: "EDITING",
    title: "CapCut Export",
    content: "Always export reels in 1080p 60fps.",
    createdAt,
    updatedAt: createdAt,
  };
}

function validLogPayload(uid, createdAt = new Date(Date.now() - 5000)) {
  return {
    userId: uid,
    userUtterance: "Brightness 50% karo",
    jarvisReply: "Done Krishna, brightness 50% kar di.",
    stepsSummary: "SET_BRIGHTNESS(50)",
    status: "SUCCESS",
    createdAt,
  };
}

test("Unauthenticated users are denied on all paths", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).set(validPrefsPayload(ALICE_UID)));
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("memories").get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("commandLogs").get());
});

test("User preferences: owner create, partial update, immutable createdAt, cross-user denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).set(validPrefsPayload(ALICE_UID, created)));
  await assertSucceeds(aliceDb.collection("users").doc(ALICE_UID).get());

  // Partial update allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      assistantName: "Aanya",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Cannot mutate createdAt or spoof userId or add ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      language: "FRENCH",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cannot list /users collection or read/write another user's profile
  await assertFails(aliceDb.collection("users").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).update({ assistantName: "Hijack" }));
});

test("Memories subcollection: Kotlin-aligned CRUD, list, @DocumentId 'id' rejection, cross-user denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  const aliceMemories = aliceDb.collection("users").doc(ALICE_UID).collection("memories");

  // Empty list query succeeds
  await assertSucceeds(aliceMemories.get());

  // Create without 'id' field succeeds
  await assertSucceeds(aliceMemories.doc("mem_1").set(validMemoryPayload(ALICE_UID, created)));

  // Create with 'id' field fails (matches @DocumentId invariant)
  await assertFails(
    aliceMemories.doc("mem_2").set({
      ...validMemoryPayload(ALICE_UID, created),
      id: "mem_2",
    })
  );

  // Tampered future timestamp fails
  await assertFails(
    aliceMemories.doc("mem_3").set(validMemoryPayload(ALICE_UID, new Date(Date.now() + 60000)))
  );

  // Update mutable fields succeeds
  await assertSucceeds(
    aliceMemories.doc("mem_1").update({
      content: "Export reels at 4K 60fps.",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Ordered query matching repository
  await assertSucceeds(aliceMemories.orderBy("createdAt", "desc").get());

  // Cross-user read/write/delete denied
  const bobMemories = bobDb.collection("users").doc(ALICE_UID).collection("memories");
  await assertFails(bobMemories.get());
  await assertFails(bobMemories.doc("mem_1").get());
  await assertFails(bobMemories.doc("mem_1").delete());

  // Owner delete succeeds
  await assertSucceeds(aliceMemories.doc("mem_1").delete());
});

test("Command logs: append-only, ordered list, no update, cross-user denial", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceLogs = aliceDb.collection("users").doc(ALICE_UID).collection("commandLogs");

  await assertSucceeds(aliceLogs.doc("log_1").set(validLogPayload(ALICE_UID)));
  await assertSucceeds(aliceLogs.orderBy("createdAt", "desc").limit(50).get());

  // Immutable: update rejected
  await assertFails(
    aliceLogs.doc("log_1").update({ jarvisReply: "Tampered" })
  );

  // Invalid status rejected
  await assertFails(
    aliceLogs.doc("log_2").set({ ...validLogPayload(ALICE_UID), status: "UNKNOWN" })
  );

  // Cross-user denied
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("commandLogs").get());
  await assertFails(bobDb.collection("users").doc(ALICE_UID).collection("commandLogs").doc("log_1").delete());

  // Owner delete allowed
  await assertSucceeds(aliceLogs.doc("log_1").delete());
});
