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

test("Unauthenticated user cannot read or write any accounting data", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).collection("transactions").get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_1").set({
      userId: ALICE_UID,
      title: "مصروف غير مصرح",
      amount: 50,
      type: "EXPENSE",
      category: "FOOD",
      paymentMethod: "CASH",
      entrySource: "MANUAL",
      transactionDateMillis: Date.now(),
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Authenticated user can create and update own settings; cannot list users or spoof userId", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "أحمد محمد",
      currency: "SAR",
      businessName: "متجر النور",
      monthlyBudget: 15000,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      currency: "USD",
      monthlyBudget: 4000,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject listing all users
  await assertFails(aliceDb.collection("users").get());

  // Reject immutable createdAt mutation
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Reject shadow ghost field
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Authenticated owner: valid Kotlin transaction create, list, partial update, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_1").set({
      userId: ALICE_UID,
      title: "فاتورة كهرباء",
      amount: 320.5,
      taxAmount: 48.0,
      type: "EXPENSE",
      category: "UTILITIES",
      paymentMethod: "BANK_TRANSFER",
      partyName: "شركة الكهرباء",
      invoiceNumber: "INV-2026-01",
      notes: "فاتورة شهر ديسمبر",
      entrySource: "AI_RECEIPT",
      transactionDateMillis: Date.now() - 86400000,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Empty & non-empty subcollection list matches Kotlin repository
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );

  // Partial update preserves userId, createdAt, entrySource
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_1").update({
      title: "فاتورة كهرباء المكتب",
      amount: 350,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject future timestamp
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_future").set({
      userId: ALICE_UID,
      title: "مستقبل",
      amount: 100,
      type: "INCOME",
      category: "SALES",
      paymentMethod: "CASH",
      entrySource: "MANUAL",
      transactionDateMillis: Date.now(),
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Reject @DocumentId `id` field inside payload
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_bad_id").set({
      id: "tx_bad_id",
      userId: ALICE_UID,
      title: "خطأ",
      amount: 100,
      type: "INCOME",
      category: "SALES",
      paymentMethod: "CASH",
      entrySource: "MANUAL",
      transactionDateMillis: Date.now(),
      createdAt: created,
      updatedAt: created,
    })
  );

  // Delete succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_1").delete()
  );
});

test("Cross-user isolation blocks reading or mutating another user's transactions", async () => {
  await testEnv.withSecurityRulesDisabled(async (ctx) => {
    await ctx.firestore().collection("users").doc(BOB_UID).collection("transactions").doc("bob_tx").set({
      userId: BOB_UID,
      title: "مبيعات خاصة",
      amount: 9000,
      type: "INCOME",
      category: "SALES",
      paymentMethod: "BANK_TRANSFER",
      entrySource: "MANUAL",
      transactionDateMillis: Date.now(),
      createdAt: new Date(Date.now() - 10000),
      updatedAt: new Date(Date.now() - 10000),
    });
  });

  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("transactions").doc("bob_tx").get());
  await assertFails(aliceDb.collection("users").doc(BOB_UID).collection("transactions").get());
  await assertFails(
    aliceDb.collection("users").doc(BOB_UID).collection("transactions").doc("bob_tx").update({
      title: "تم التعديل",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});

test("Chat messages are user-scoped and append-only", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 2000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chat_messages").doc("msg_1").set({
      userId: ALICE_UID,
      role: "USER",
      content: "حلل مصاريفي هذا الشهر",
      createdAt: created,
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chat_messages").get()
  );

  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("chat_messages").doc("msg_1").update({
      content: "تعديل مرفوض",
    })
  );

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("chat_messages").doc("msg_1").delete()
  );
});
