const {
  initializeTestEnvironment,
  assertFails,
  assertSucceeds,
} = require("@firebase/rules-unit-testing");
const { test, before, after, beforeEach } = require("node:test");
const fs = require("node:fs");

let testEnv;
const PROJECT_ID = process.env.GCP_PROJECT || "demo-no-project";
const ALICE_UID = "alice_owner_01";
const BOB_UID = "bob_intruder_02";

const [emulatorHost, emulatorPortStr] = (
  process.env.FIRESTORE_EMULATOR_HOST || "127.0.0.1:8085"
).split(":");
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

test("Unauthenticated user cannot read or write any FinOS collection", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  await assertFails(unauthDb.collection("users").doc(ALICE_UID).get());
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );
  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("accounts").doc("acc_1").set({
      userId: ALICE_UID,
      institution: "Kotak Mahindra Bank",
      accountName: "Kotak Savings",
      accountType: "SAVINGS",
      maskedSuffix: "X323",
      aliases: ["323"],
      balancePaise: 500000,
      creditLimitPaise: 0,
      availableLimitPaise: 0,
      archived: false,
      createdAt: new Date(Date.now() - 2000),
      updatedAt: new Date(Date.now() - 2000),
    })
  );
});

test("Owner can create and update profile; cross-user read and ghost fields fail", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const now = new Date(Date.now() - 5000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).set({
      userId: ALICE_UID,
      displayName: "Owner",
      currency: "INR",
      salaryCycleDay: 1,
      themeMode: "AMOLED",
      onboardingCompleted: false,
      axioImportCompleted: false,
      incomeLockEnabled: true,
      appLockEnabled: true,
      locationCaptureEnabled: false,
      createdAt: now,
      updatedAt: now,
    })
  );

  // Partial update succeeds
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).update({
      onboardingCompleted: true,
      axioImportCompleted: true,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Shadow update with ghost field fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).update({
      isAdmin: true,
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Cross-user read fails
  await assertFails(bobDb.collection("users").doc(ALICE_UID).get());
});

test("Ledger transactions allow valid Kotlin payloads, partial category updates, and reject cross-user/tampered writes", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_001").set({
      userId: ALICE_UID,
      accountId: "acc_kotak_cc",
      direction: "DR",
      kind: "EXPENSE",
      amountPaise: 40000,
      currency: "INR",
      transactionTimeMs: Date.now() - 60000,
      displayMerchant: "Amazon",
      rawDescription: "INR 400.00 spent at AMAZON",
      channel: "CARD_ONLINE",
      categoryId: "shopping",
      status: "CORROBORATED",
      sourceCount: 2,
      expectedRewardPointsScaled: 200,
      expectedRewardValuePaise: 200,
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Category update works while preserving createdAt
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_001").update({
      categoryId: "groceries",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Future tampered timestamp fails
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_future").set({
      userId: ALICE_UID,
      accountId: "acc_kotak_cc",
      direction: "DR",
      kind: "EXPENSE",
      amountPaise: 40000,
      currency: "INR",
      transactionTimeMs: Date.now(),
      displayMerchant: "Amazon",
      rawDescription: "test",
      channel: "CARD_ONLINE",
      categoryId: "shopping",
      status: "MANUAL",
      archived: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // @DocumentId `id` field inside payload must fail
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").doc("tx_with_id").set({
      id: "tx_with_id",
      userId: ALICE_UID,
      accountId: "acc_kotak_cc",
      direction: "DR",
      kind: "EXPENSE",
      amountPaise: 40000,
      currency: "INR",
      transactionTimeMs: Date.now(),
      displayMerchant: "Amazon",
      rawDescription: "test",
      channel: "CARD_ONLINE",
      categoryId: "shopping",
      status: "MANUAL",
      archived: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Owner list query succeeds; intruder list fails
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );
  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("transactions").get()
  );
});

test("Raw sources and historical reward rules enforce immutability", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_sms_1").set({
      userId: ALICE_UID,
      sourceType: "SMS",
      externalUniqueId: "sms_hash_001",
      sender: "VK-KOTAKB",
      receivedAtMs: Date.now() - 20000,
      rawPayload: "INR 400.00 spent on Kotak Credit Card x007",
      parserVersion: "1.0.0",
      confidence: 0.95,
      transactionIds: ["tx_001"],
      createdAt: created,
      updatedAt: created,
    })
  );

  // Linking another transaction ID is allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_sms_1").update({
      transactionIds: ["tx_001", "tx_002"],
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Mutating rawPayload or deleting raw source is strictly forbidden
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_sms_1").update({
      rawPayload: "Tampered SMS text",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("sources").doc("src_sms_1").delete()
  );

  // Reward rule immutability
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("rewardRules").doc("rule_v1").set({
      userId: ALICE_UID,
      cardAccountId: "acc_kotak_cc",
      cardName: "Kotak Cashback+",
      versionTag: "v1.0",
      effectiveFromMs: 1735689600000,
      active: true,
      ruleJson: "{\"pointValuePaise\":100}",
      sourceReference: "Kotak Official MITC",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Deactivating old version is allowed
  await assertSucceeds(
    aliceDb.collection("users").doc(ALICE_UID).collection("rewardRules").doc("rule_v1").update({
      active: false,
      effectiveToMs: 1767225600000,
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Overwriting historical ruleJson or deleting historical version is forbidden
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("rewardRules").doc("rule_v1").update({
      ruleJson: "{\"pointValuePaise\":25}",
      updatedAt: new Date(Date.now() - 1000),
    })
  );
  await assertFails(
    aliceDb.collection("users").doc(ALICE_UID).collection("rewardRules").doc("rule_v1").delete()
  );
});
