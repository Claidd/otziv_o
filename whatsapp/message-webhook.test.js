"use strict";

const test = require("node:test");
const assert = require("node:assert/strict");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const {
  DeliveredMessageCache,
  FileDeliveryIdempotencyStore,
  MemoryDeliveryIdempotencyStore,
  ParticipantPhoneResolver,
  RecentOutboundRegistry,
  createEditHandler,
  createMessageHandler,
  deriveGroupId,
  generatedOutboundKey,
  reconciliationPayloads,
  trackedBody,
} = require("./message-webhook");

test("revocations and empty album headers use distinct durable control IDs in live and history", async () => {
  const groupId = "12001@g.us";
  const incoming = (key, type, body = "") => ({
    id: `false_${groupId}_${key}`, from: groupId, author: "7@c.us", timestamp: 100, type, body,
  });
  const question = incoming("q", "chat", "Можно добавить фото?");
  const deleted = { ...incoming("notice", "revoked"), protocolMessageKey: { _serialized: question.id } };
  const messages = [question, deleted, incoming("a", "album"), incoming("p", "image"),
    incoming("f", "chat", "[Вложение: revoked]"), incoming("c", "album", "С подписью")];
  const calls = [];
  const handle = createMessageHandler({ clientId: "test", postWebhook: async (_, data) => calls.push(data) });
  for (const m of messages) await handle(m);
  const history = await reconciliationPayloads({ groupId, messages, clientId: "test", afterTimestamp: 0 });
  assert.deepEqual(calls.map(m => m.control), history.map(m => m.control));
  assert.deepEqual(history[1].control, { kind: "REVOKED", sourceId: deleted.id, originalId: question.id });
  assert.equal(history[2].control.kind, "ALBUM_HEADER");
  assert.notEqual(history[2].messageId, messages[2].id);
  assert.equal(history[3].message, "[Вложение: image]");
  assert.equal(history.slice(3).some(m => m.control), false);
  assert.equal(trackedBody(deleted), "");
  const reuse = await reconciliationPayloads({ groupId, messages: [question, { ...question, type: "revoked" }] });
  assert.equal(reuse.length, 2);
  assert.notEqual(reuse[0].messageId, reuse[1].messageId);
});

test("reports a group message edit as its own event pointing at the original message", async () => {
  const calls = [];
  const handler = createEditHandler({
    clientId: "whatsapp_lika",
    postWebhook: async (route, payload) => { calls.push({ route, payload }); return { queued: true }; },
    now: () => 1_700_000_999_000,
  });

  const result = await handler({
    from: "12001@g.us",
    author: "79834636568@c.us",
    fromMe: true,
    body: "Следующая публикация будет 22.10",
    latestEditSenderTimestampMs: 1_700_000_123_456,
    id: { _serialized: "true_12001@g.us_3EB0REPLY" },
  }, "Здравствуйте. Даты задаются системой. Следующая публикация будет 22.10");

  assert.deepEqual(result, { queued: true, edit: true });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].route, "/webhook/whatsapp-group-edit");
  assert.equal(calls[0].payload.editOf, "true_12001@g.us_3EB0REPLY");
  assert.equal(calls[0].payload.messageId, "true_12001@g.us_3EB0REPLY:edit:1700000123456");
  assert.equal(calls[0].payload.editedAt, 1_700_000_123);
  assert.equal(calls[0].payload.timestamp, 1_700_000_123);
  assert.equal(calls[0].payload.message, "Здравствуйте. Даты задаются системой. Следующая публикация будет 22.10");
  assert.equal(calls[0].payload.fromMe, true);
});

test("ignores edits outside groups, empty edits and disabled group webhooks", async () => {
  const calls = [];
  const postWebhook = async (route, payload) => calls.push({ route, payload });
  const handler = createEditHandler({ clientId: "whatsapp_lika", postWebhook });
  const disabled = createEditHandler({ clientId: "whatsapp_lika", postWebhook, groupWebhookEnabled: false });
  const groupMessage = { from: "12001@g.us", author: "7@c.us", id: { _serialized: "m1" } };

  assert.deepEqual(await handler({ from: "79990001122@c.us", id: { _serialized: "p1" } }, "Личное"), { ignored: true });
  assert.deepEqual(await handler(groupMessage, "   "), { ignored: true });
  assert.deepEqual(await disabled(groupMessage, "Новый текст"), { ignored: true });
  assert.equal(calls.length, 0);
});

test("derives group id without loading chat metadata", () => {
  assert.equal(deriveGroupId({ from: "12001@g.us" }), "12001@g.us");
  assert.equal(deriveGroupId({ from: "100@c.us", to: "12002@g.us" }), "12002@g.us");
});

test("resolves WhatsApp participant LID to a phone id and caches the mapping", async () => {
  let lookups = 0;
  const resolver = new ParticipantPhoneResolver({
    lookup: async (ids) => {
      lookups += 1;
      return [{ lid: ids[0], pn: "79991112233@c.us" }];
    },
  });

  assert.equal(await resolver.resolve("240161736638694@lid"), "79991112233@c.us");
  assert.equal(await resolver.resolve("240161736638694@lid"), "79991112233@c.us");
  assert.equal(await resolver.resolve("70000000000@c.us"), "70000000000@c.us");
  assert.equal(lookups, 1);
});

test("sends the resolved participant phone to the backend for group classification", async () => {
  const calls = [];
  const participantResolver = new ParticipantPhoneResolver({
    lookup: async (ids) => [{ lid: ids[0], pn: "79991112233@c.us" }],
  });
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    participantResolver,
    postWebhook: async (path, payload) => calls.push(payload),
  });

  await handler({
    from: "12001@g.us",
    author: "240161736638694@lid",
    body: "Сообщение владельца",
    id: { _serialized: "owner-message-1" },
  });

  assert.equal(calls[0].from, "79991112233@c.us");
});

test("delivers group webhook when getChat throws", async () => {
  const calls = [];
  const logs = [];
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    postWebhook: async (path, payload) => calls.push({ path, payload }),
    log: (level, message, extra) => logs.push({ level, message, extra }),
  });

  await handler({
    from: "12001@g.us",
    author: "79990001122@c.us",
    body: "Отключить уведомления",
    id: { _serialized: "message-1" },
    getChat: async () => { throw new Error("r"); },
  });

  assert.equal(calls.length, 1);
  assert.equal(calls[0].payload.groupId, "12001@g.us");
  assert.equal(calls[0].payload.groupName, "");
  assert.equal(calls[0].payload.message, "Отключить уведомления");
  assert.equal(logs[0].level, "info");
  assert.equal(logs[0].message, "WhatsApp chat metadata fallback used; delivery continuing");
  assert.equal(logs[0].extra.stage, "get_chat");
});

test("delivers a group reply when WhatsApp chat metadata hangs", async () => {
  const calls = [];
  const handler = createMessageHandler({
    clientId: "whatsapp_lika",
    metadataTimeoutMs: 5,
    postWebhook: async (route, payload) => calls.push({ route, payload }),
  });
  await handler({
    from: "12001@g.us",
    author: "79990001122@c.us",
    body: "Большое спасибо, оплату получили!",
    id: { _serialized: "manual-reply-1" },
    getChat: () => new Promise(() => {}),
  });
  assert.equal(calls.length, 1);
  assert.equal(calls[0].payload.groupId, "12001@g.us");
  assert.equal(calls[0].payload.messageId, "manual-reply-1");
});

test("outreach controller ignores groups before loading chat metadata", async () => {
  let webhookCalls = 0;
  let metadataCalls = 0;
  const handler = createMessageHandler({
    clientId: "outreach_client",
    groupWebhookEnabled: false,
    postWebhook: async () => { webhookCalls += 1; },
  });

  const result = await handler({
    from: "12001@g.us",
    body: "Сообщение группы",
    getChat: async () => {
      metadataCalls += 1;
      throw new Error("must not load metadata");
    },
  });

  assert.deepEqual(result, { ignored: true, group: true, reason: "group_webhook_disabled" });
  assert.equal(metadataCalls, 0);
  assert.equal(webhookCalls, 0);
});

test("marks gateway generated group messages without marking manual messages", async () => {
  const calls = [];
  const registry = new RecentOutboundRegistry();
  registry.begin("12001@g.us", "Автоматический отчёт");
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    outboundRegistry: registry,
    postWebhook: async (path, payload) => calls.push(payload),
  });

  await handler({ from: "12001@g.us", body: "Автоматический отчёт", fromMe: true });
  await handler({ from: "12001@g.us", body: "Ответ менеджера", fromMe: true });

  assert.equal(calls[0].systemGenerated, true);
  assert.equal(calls[1].systemGenerated, false);
});

test("routes personal replies to the isolated outreach webhook", async () => {
  const calls = [];
  const handler = createMessageHandler({
    clientId: "outreach_client",
    postWebhook: async (path, payload) => calls.push({ path, payload }),
  });

  await handler({
    from: "79990001122@c.us",
    body: "Да, расскажите подробнее",
    id: { _serialized: "personal-1" },
  });

  assert.equal(calls[0].path, "/webhook/outreach-reply");
  assert.equal(calls[0].payload.clientId, "outreach_client");
  assert.equal(calls[0].payload.messageId, "personal-1");
});

test("deduplicates concurrent and repeated deliveries by message id", async () => {
  const cache = new DeliveredMessageCache();
  let calls = 0;
  let release;
  const pending = new Promise((resolve) => { release = resolve; });
  const payload = { clientId: "vika", groupId: "group", messageId: "same" };
  const sender = async () => { calls += 1; await pending; return { ok: true }; };

  const first = cache.deliver("/group", payload, sender);
  const second = cache.deliver("/group", payload, sender);
  release();
  await Promise.all([first, second]);
  const third = await cache.deliver("/group", payload, sender);

  assert.equal(calls, 1);
  assert.equal(third.duplicate, true);
});

test("persists delivery idempotency across gateway process instances", async (context) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "whatsapp-delivery-test-"));
  context.after(() => fs.rmSync(directory, { recursive: true, force: true }));
  const filePath = path.join(directory, "delivered.json");
  const payload = { clientId: "vika", groupId: "group", messageId: "durable" };
  let calls = 0;

  const first = new DeliveredMessageCache(
    60_000,
    () => 1_000,
    new FileDeliveryIdempotencyStore(filePath, () => 1_000),
  );
  await first.deliver("/group", payload, async () => { calls += 1; return { ok: true }; });

  const afterRestart = new DeliveredMessageCache(
    60_000,
    () => 2_000,
    new FileDeliveryIdempotencyStore(filePath, () => 2_000),
  );
  const result = await afterRestart.deliver("/group", payload, async () => { calls += 1; });

  assert.equal(calls, 1);
  assert.equal(result.duplicate, true);
  if (process.platform !== "win32") {
    assert.equal(fs.statSync(filePath).mode & 0o777, 0o600);
  }
});

test("migrates the legacy delivery cache and bounds durable entries", async (context) => {
  const directory = fs.mkdtempSync(path.join(os.tmpdir(), "whatsapp-delivery-migration-"));
  context.after(() => fs.rmSync(directory, { recursive: true, force: true }));
  const filePath = path.join(directory, "delivered.json");
  fs.writeFileSync(filePath, JSON.stringify({
    version: 1,
    entries: { legacy: 60_000 },
  }));

  const store = new FileDeliveryIdempotencyStore(filePath, () => 1_000, 3);
  assert.equal(await store.has("legacy"), true);
  await store.mark("one", 60_000);
  await store.mark("two", 60_000);
  await store.mark("three", 60_000);

  const afterRestart = new FileDeliveryIdempotencyStore(filePath, () => 2_000, 3);
  assert.equal(await afterRestart.has("legacy"), false);
  assert.equal(await afterRestart.has("one"), true);
  assert.equal(await afterRestart.has("three"), true);
  assert.equal(JSON.parse(fs.readFileSync(filePath, "utf8")).version, 2);
});

test("delivers media-only group messages with a stable placeholder", async () => {
  const calls = [];
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    postWebhook: async (path, payload) => calls.push({ path, payload }),
  });

  await handler({
    from: "12001@g.us",
    id: { _serialized: "media-1" },
    type: "ptt",
    hasMedia: true,
    body: "",
  });

  assert.equal(trackedBody({ type: "ptt", hasMedia: true }), "[Вложение: ptt]");
  assert.equal(calls.length, 1);
  assert.equal(calls[0].payload.message, "[Вложение: ptt]");
});

test("ignores WhatsApp system notifications instead of tracking them as attachments", async () => {
  const calls = [];
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    postWebhook: async (path, payload) => calls.push({ path, payload }),
  });

  for (const type of [
    "broadcast_notification",
    "ciphertext",
    "debug",
    "e2e_notification",
    "gp2",
    "group_notification",
    "notification",
    "notification_template",
    "protocol",
  ]) {
    const result = await handler({
      from: "12001@g.us",
      id: { _serialized: `system-${type}` },
      type,
      hasMedia: false,
      body: "",
    });
    assert.equal(result.ignored, true);
    assert.equal(trackedBody({ type, body: "" }), "");
  }

  const flaggedResult = await handler({
    from: "12001@g.us",
    id: { _serialized: "system-flagged" },
    type: "chat",
    body: "WhatsApp service text",
    _data: { isNotification: true },
  });
  assert.equal(flaggedResult.ignored, true);
  assert.equal(calls.length, 0);
});

test("does not forward reactions as client replies during live tracking or reconciliation", async () => {
  const calls = [];
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    postWebhook: async (route, payload) => calls.push({ route, payload }),
  });
  const reaction = {
    from: "12001@g.us",
    id: { _serialized: "reaction-1" },
    timestamp: 110,
    fromMe: true,
    type: "reaction",
    body: "👌",
  };
  assert.equal(trackedBody(reaction), "");
  assert.equal((await handler(reaction)).ignored, true);
  assert.deepEqual(calls, []);
  const payloads = await reconciliationPayloads({
    clientId: "whatsapp_vika",
    groupId: "12001@g.us",
    groupName: "Клиент",
    afterTimestamp: 100,
    messages: [reaction],
  });
  assert.deepEqual(payloads, []);
});

test("reconciliation excludes WhatsApp system notifications", async () => {
  const payloads = await reconciliationPayloads({
    clientId: "whatsapp_vika",
    groupId: "120363000000000000@g.us",
    groupName: "Клиент",
    afterTimestamp: 100,
    messages: [{
      id: { _serialized: "system-e2e" },
      timestamp: 110,
      from: "120363000000000000@g.us",
      type: "e2e_notification",
      body: "",
    }],
  });

  assert.deepEqual(payloads, []);
});

test("reconciliation returns incoming and outgoing messages with generated-message evidence", async () => {
  const outboundRegistry = new RecentOutboundRegistry();
  outboundRegistry.begin("120363000000000000@g.us", "Автоматическое сообщение");
  const payloads = await reconciliationPayloads({
    clientId: "whatsapp_vika",
    groupId: "120363000000000000@g.us",
    groupName: "Клиент",
    afterTimestamp: 100,
    outboundRegistry,
    messages: [
      {
        id: { _serialized: "old" },
        timestamp: 100,
        author: "70000000001@c.us",
        body: "Старое сообщение",
      },
      {
        id: { _serialized: "bot" },
        timestamp: 110,
        author: "70000000002@c.us",
        body: "Автоматическое сообщение",
        fromMe: true,
      },
      {
        id: { _serialized: "reply" },
        timestamp: 120,
        author: "70000000003@c.us",
        body: "Ответ сотрудника",
        fromMe: false,
      },
      {
        id: { _serialized: "manual" },
        timestamp: 130,
        body: "Ручной ответ менеджера",
        fromMe: true,
      },
    ],
  });

  assert.equal(payloads.length, 3);
  assert.equal(payloads[0].messageId, "bot");
  assert.equal(payloads[0].systemGenerated, true);
  assert.equal(payloads[1].messageId, "reply");
  assert.equal(payloads[1].fromMe, false);
  assert.equal(payloads[2].messageId, "manual");
  assert.equal(payloads[2].fromMe, true);
  assert.equal(payloads[2].systemGenerated, false);
});

test("reconciliation normalizes timestamps and removes duplicate message ids", async () => {
  const payloads = await reconciliationPayloads({
    clientId: "whatsapp_vika",
    groupId: "120363000000000000@g.us",
    groupName: " Клиент ",
    afterTimestamp: "100.9",
    messages: [
      { id: { _serialized: "same" }, timestamp: "101.8", body: "Первый" },
      { id: { _serialized: "same" }, timestamp: 102, body: "Дубликат" },
      { id: { _serialized: "invalid-time" }, timestamp: "not-a-number", body: "Ошибка" },
    ],
  });

  assert.equal(payloads.length, 1);
  assert.equal(payloads[0].messageId, "same");
  assert.equal(payloads[0].timestamp, 101);
  assert.equal(payloads[0].groupName, "Клиент");
});

test("reconciliation preserves generated-message identity after the recent registry expires", async () => {
  const generatedMessageStore = new MemoryDeliveryIdempotencyStore(() => 1_000);
  await generatedMessageStore.mark(generatedOutboundKey("durable-bot"), 60_000);

  const payloads = await reconciliationPayloads({
    clientId: "whatsapp_vika",
    groupId: "120363000000000000@g.us",
    groupName: "Клиент",
    afterTimestamp: 100,
    generatedMessageStore,
    messages: [{
      id: { _serialized: "durable-bot" },
      timestamp: 101,
      body: "Автоматический отчёт",
      fromMe: true,
    }],
  });

  assert.equal(payloads.length, 1);
  assert.equal(payloads[0].systemGenerated, true);
});

test("reconciliation resolves participant LID before redelivering an existing message", async () => {
  const participantResolver = new ParticipantPhoneResolver({
    lookup: async (ids) => [{ lid: ids[0], pn: "79991112233@c.us" }],
  });
  const payloads = await reconciliationPayloads({
    clientId: "whatsapp_vika",
    groupId: "120363000000000000@g.us",
    groupName: "Клиент",
    afterTimestamp: 100,
    participantResolver,
    messages: [{
      id: { _serialized: "owner-message-1" },
      timestamp: 101,
      author: "240161736638694@lid",
      body: "Сообщение владельца",
    }],
  });

  assert.equal(payloads[0].from, "79991112233@c.us");
});

test("tracks a captioned attachment with the marker in front of the caption", async () => {
  assert.equal(trackedBody({ type: "image", hasMedia: true, body: " Спасибо 🙏 " }), "[Вложение: image] Спасибо 🙏");
  assert.equal(trackedBody({ type: "document", hasMedia: true, body: "Счёт.pdf" }), "[Вложение: document] Счёт.pdf");
  assert.equal(trackedBody({ type: "video", hasMedia: false, body: "Отзыв" }), "[Вложение: video] Отзыв");
  // Attachment-only messages, plain text and non-media types keep their exact previous form.
  assert.equal(trackedBody({ type: "image", hasMedia: true, body: "" }), "[Вложение: image]");
  assert.equal(trackedBody({ type: "chat", body: "Спасибо" }), "Спасибо");
  assert.equal(trackedBody({ type: "chat", hasMedia: true, body: "Спасибо" }), "Спасибо");
  assert.equal(trackedBody({ body: "Спасибо" }), "Спасибо");
  assert.equal(trackedBody({ type: "location", body: "Офис на Ленина" }), "Офис на Ленина");

  const calls = [];
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    postWebhook: async (route, payload) => calls.push({ route, payload }),
  });
  await handler({
    from: "12001@g.us",
    id: { _serialized: "media-2" },
    type: "image",
    hasMedia: true,
    body: "Спасибо 🙏",
  });

  assert.equal(calls.length, 1);
  assert.equal(calls[0].payload.message, "[Вложение: image] Спасибо 🙏");
});

test("recognises the gateway's own captioned document by the caption it registered", async () => {
  const calls = [];
  const registry = new RecentOutboundRegistry();
  registry.begin("12001@g.us", "Счёт на оплату");
  const handler = createMessageHandler({
    clientId: "whatsapp_vika",
    outboundRegistry: registry,
    postWebhook: async (path, payload) => calls.push(payload),
  });

  await handler({ from: "12001@g.us", type: "document", hasMedia: true, body: "Счёт на оплату", fromMe: true });
  await handler({ from: "12001@g.us", type: "document", hasMedia: true, body: "Другой файл", fromMe: true });

  assert.equal(calls[0].message, "[Вложение: document] Счёт на оплату");
  assert.equal(calls[0].systemGenerated, true);
  assert.equal(calls[1].message, "[Вложение: document] Другой файл");
  assert.equal(calls[1].systemGenerated, false);
});

test("reconciliation tracks captioned attachments with the marker and keeps generated-message evidence", async () => {
  const outboundRegistry = new RecentOutboundRegistry();
  outboundRegistry.begin("120363000000000000@g.us", "Счёт на оплату");
  const payloads = await reconciliationPayloads({
    clientId: "whatsapp_vika",
    groupId: "120363000000000000@g.us",
    groupName: "Клиент",
    afterTimestamp: 100,
    outboundRegistry,
    messages: [
      {
        id: { _serialized: "invoice" },
        timestamp: 110,
        type: "document",
        hasMedia: true,
        body: "Счёт на оплату",
        fromMe: true,
      },
      {
        id: { _serialized: "receipt" },
        timestamp: 120,
        author: "70000000001@c.us",
        type: "image",
        hasMedia: true,
        body: "Спасибо 🙏",
      },
    ],
  });

  assert.equal(payloads.length, 2);
  assert.equal(payloads[0].message, "[Вложение: document] Счёт на оплату");
  assert.equal(payloads[0].systemGenerated, true);
  assert.equal(payloads[1].message, "[Вложение: image] Спасибо 🙏");
  assert.equal(payloads[1].systemGenerated, false);
});

test("an edited caption keeps the attachment marker of the original message", async () => {
  const calls = [];
  const handler = createEditHandler({
    clientId: "whatsapp_lika",
    postWebhook: async (route, payload) => { calls.push({ route, payload }); return { queued: true }; },
    now: () => 1_700_000_999_000,
  });

  await handler({
    from: "12001@g.us",
    author: "79834636568@c.us",
    type: "image",
    hasMedia: true,
    body: "Спасибо",
    id: { _serialized: "false_12001@g.us_3EB0RECEIPT" },
  }, "Спасибо, оплатила");
  await handler({
    from: "12001@g.us",
    author: "79834636568@c.us",
    type: "chat",
    body: "Текст",
    id: { _serialized: "false_12001@g.us_3EB0TEXT" },
  }, "Исправленный текст");

  assert.equal(calls.length, 2);
  assert.equal(calls[0].payload.message, "[Вложение: image] Спасибо, оплатила");
  assert.equal(calls[1].payload.message, "Исправленный текст");
});
