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

test("Unauthenticated user: denied read and write on conversations and messages", async () => {
  const unauthDb = testEnv.unauthenticatedContext().firestore();
  const now = new Date(Date.now() - 1000);

  await assertFails(
    unauthDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );

  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .set({
        userId: ALICE_UID,
        title: "Unauthorized",
        modelId: "gemini-3.8-flash",
        personaId: "assistant",
        lastMessagePreview: "",
        messageCount: 0,
        pinned: false,
        createdAt: now,
        updatedAt: now,
      })
  );

  await assertFails(
    unauthDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("conv_1")
      .collection("messages")
      .get()
  );
});

test("Owner: Kotlin-mirrored conversation create, partial update, list, and delete succeed", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const updated = new Date(Date.now() - 1000);

  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_1");

  // Create without @DocumentId `id` field
  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "Kotlin Coroutines Help",
      modelId: "gemini-3.8-flash",
      personaId: "coder",
      lastMessagePreview: "Explain StateFlow vs SharedFlow",
      messageCount: 2,
      pinned: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Partial update: rename & pin
  await assertSucceeds(
    convRef.update({
      title: "Coroutines Deep Dive",
      pinned: true,
      updatedAt: updated,
    })
  );

  // List query matching Kotlin repository
  await assertSucceeds(
    aliceDb
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .orderBy("updatedAt", "desc")
      .get()
  );

  await assertSucceeds(convRef.delete());
});

test("Owner: conversation rejects ghost fields, id field, invalid model/persona, immutable edits, future timestamps", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);

  const convs = aliceDb.collection("users").doc(ALICE_UID).collection("conversations");

  // Reject `@DocumentId` `id` inside payload
  await assertFails(
    convs.doc("conv_bad_id").set({
      id: "conv_bad_id",
      userId: ALICE_UID,
      title: "Bad ID",
      modelId: "gemini-3.8-flash",
      personaId: "assistant",
      lastMessagePreview: "",
      messageCount: 0,
      pinned: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject ghost field
  await assertFails(
    convs.doc("conv_ghost").set({
      userId: ALICE_UID,
      title: "Ghost",
      modelId: "gemini-3.8-flash",
      personaId: "assistant",
      lastMessagePreview: "",
      messageCount: 0,
      pinned: false,
      isAdmin: true,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject invalid modelId
  await assertFails(
    convs.doc("conv_bad_model").set({
      userId: ALICE_UID,
      title: "Bad Model",
      modelId: "gpt-4",
      personaId: "assistant",
      lastMessagePreview: "",
      messageCount: 0,
      pinned: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Reject future timestamp
  await assertFails(
    convs.doc("conv_future").set({
      userId: ALICE_UID,
      title: "Future",
      modelId: "gemini-3.8-flash",
      personaId: "assistant",
      lastMessagePreview: "",
      messageCount: 0,
      pinned: false,
      createdAt: new Date(Date.now() + 60000),
      updatedAt: new Date(Date.now() + 60000),
    })
  );

  // Valid create, then reject immutable createdAt update
  await assertSucceeds(
    convs.doc("conv_immutable").set({
      userId: ALICE_UID,
      title: "Valid",
      modelId: "gemini-3.8-flash",
      personaId: "assistant",
      lastMessagePreview: "",
      messageCount: 0,
      pinned: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  await assertFails(
    convs.doc("conv_immutable").update({
      createdAt: new Date(Date.now() - 500),
      updatedAt: new Date(Date.now() - 500),
    })
  );
});

test("Owner: messages require parent conversation, validate schema, allow optional fields omitted or set, and enforce immutability", async () => {
  const aliceDb = testEnv.authenticatedContext(ALICE_UID).firestore();
  const created = new Date(Date.now() - 10000);
  const convRef = aliceDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("conv_msg");

  // Orphan message before parent conversation exists must fail
  await assertFails(
    convRef.collection("messages").doc("msg_orphan").set({
      userId: ALICE_UID,
      conversationId: "conv_msg",
      role: "user",
      text: "Hello",
      hasAttachment: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Create parent conversation
  await assertSucceeds(
    convRef.set({
      userId: ALICE_UID,
      title: "Message Test",
      modelId: "gemini-3.8-flash",
      personaId: "assistant",
      lastMessagePreview: "Hello",
      messageCount: 1,
      pinned: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Create user message with optional attachmentLabel and without modelUsed
  await assertSucceeds(
    convRef.collection("messages").doc("msg_1").set({
      userId: ALICE_UID,
      conversationId: "conv_msg",
      role: "user",
      text: "What is in this photo?",
      hasAttachment: true,
      attachmentLabel: "Photo attached",
      createdAt: created,
      updatedAt: created,
    })
  );

  // Create model message with modelUsed and without attachmentLabel
  await assertSucceeds(
    convRef.collection("messages").doc("msg_2").set({
      userId: ALICE_UID,
      conversationId: "conv_msg",
      role: "model",
      text: "It looks like a circuit board.",
      modelUsed: "gemini-3.8-flash",
      hasAttachment: false,
      createdAt: created,
      updatedAt: created,
    })
  );

  // Update model message text (e.g. regenerate)
  await assertSucceeds(
    convRef.collection("messages").doc("msg_2").update({
      text: "Updated detailed explanation.",
      modelUsed: "gemini-3.8-flash",
      updatedAt: new Date(Date.now() - 1000),
    })
  );

  // Reject role mutation on update
  await assertFails(
    convRef.collection("messages").doc("msg_2").update({
      role: "user",
      updatedAt: new Date(Date.now() - 500),
    })
  );

  // Query matching Kotlin repository
  await assertSucceeds(
    convRef.collection("messages").orderBy("createdAt", "asc").get()
  );
});

test("Cross-user isolation: Bob cannot access or mutate Alice's conversations or messages", async () => {
  const created = new Date(Date.now() - 10000);
  await testEnv.withSecurityRulesDisabled(async (context) => {
    const db = context.firestore();
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("alice_conv")
      .set({
        userId: ALICE_UID,
        title: "Private Thoughts",
        modelId: "gemini-3.8-flash",
        personaId: "assistant",
        lastMessagePreview: "Secret",
        messageCount: 1,
        pinned: false,
        createdAt: created,
        updatedAt: created,
      });
    await db
      .collection("users")
      .doc(ALICE_UID)
      .collection("conversations")
      .doc("alice_conv")
      .collection("messages")
      .doc("alice_msg")
      .set({
        userId: ALICE_UID,
        conversationId: "alice_conv",
        role: "user",
        text: "Secret question",
        hasAttachment: false,
        createdAt: created,
        updatedAt: created,
      });
  });

  const bobDb = testEnv.authenticatedContext(BOB_UID).firestore();
  const aliceConv = bobDb
    .collection("users")
    .doc(ALICE_UID)
    .collection("conversations")
    .doc("alice_conv");

  await assertFails(
    bobDb.collection("users").doc(ALICE_UID).collection("conversations").get()
  );
  await assertFails(aliceConv.get());
  await assertFails(
    aliceConv.update({ title: "Hijacked", updatedAt: new Date(Date.now() - 1000) })
  );
  await assertFails(aliceConv.delete());
  await assertFails(aliceConv.collection("messages").get());
  await assertFails(aliceConv.collection("messages").doc("alice_msg").get());
  await assertFails(
    aliceConv.collection("messages").doc("bob_inject").set({
      userId: BOB_UID,
      conversationId: "alice_conv",
      role: "user",
      text: "Injected",
      hasAttachment: false,
      createdAt: new Date(Date.now() - 1000),
      updatedAt: new Date(Date.now() - 1000),
    })
  );
});
