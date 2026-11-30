import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

const project = "demo-waitlist-notifications";
const auth = "http://127.0.0.1:9109/identitytoolkit.googleapis.com/v1/accounts:signUp?key=demo";
const documents = `projects/${project}/databases/(default)/documents`;
const firestore = `http://127.0.0.1:8190/v1/${documents}`;
const messageNotifications = "notifications/messages/items";

async function request(url, { token, body, status = 200 } = {}) {
  const response = await fetch(url, {
    method: body ? "POST" : "GET",
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body ? { "Content-Type": "application/json" } : {})
    },
    body: body ? JSON.stringify(body) : undefined
  });
  const raw = await response.text();
  assert.equal(response.status, status, `${url}: ${raw}`);
  return JSON.parse(raw);
}

async function signIn() {
  const account = await request(auth, { body: { returnSecureToken: true } });
  return { id: account.localId, token: account.idToken };
}

function encode(value) {
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") return { integerValue: String(value) };
  return { stringValue: value };
}

function write(path, data, { patch = false, serverTime = false } = {}) {
  const fields = Object.fromEntries(Object.entries(data).map(([key, value]) => [key, encode(value)]));
  return {
    update: { name: `${documents}/${path}`, fields },
    ...(patch ? { updateMask: { fieldPaths: Object.keys(fields) } } : {}),
    ...(serverTime ? { updateTransforms: [{ fieldPath: "sentAt", setToServerValue: "REQUEST_TIME" }] } : {})
  };
}

function commit(account, writes, status = 200) {
  return request(`${firestore}:commit`, { token: account.token, body: { writes }, status });
}

function read(account, path, status = 200) {
  return request(`${firestore}/${path}`, { token: account.token, status });
}

async function inbox(account, recipientId, status = 200) {
  const rows = await request(`${firestore}/notifications/messages:runQuery`, {
    token: account.token,
    body: {
      structuredQuery: {
        from: [{ collectionId: "items" }],
        ...(recipientId ? {
          where: { fieldFilter: { field: { fieldPath: "userId" }, op: "EQUAL", value: encode(recipientId) } }
        } : {})
      }
    },
    status
  });
  return status === 200 ? rows.flatMap(row => row.document ? [row.document] : []) : [];
}

test("only admins can change dates on an already confirmed reservation", async () => {
  const [entrant, admin] = await Promise.all([signIn(), signIn()]);
  await commit(entrant, [write(`users/${entrant.id}`, { userType: "entrant" })]);
  await commit({ token: "owner" }, [write(`users/${admin.id}`, { userType: "admin" })]);

  const reservation = `reservations/${randomUUID()}`;
  await commit(entrant, [write(reservation, { entrantId: entrant.id, status: "INVITED" })]);
  await commit(entrant, [write(reservation, {
    status: "RESERVED", bookingStart: "2032-06-01T00:00", bookingEnd: "2032-06-02T00:00"
  }, { patch: true })]);

  const editedDates = { bookingStart: "2032-06-02T15:30", bookingEnd: "2032-06-03T11:00" };
  await commit(entrant, [write(reservation, editedDates, { patch: true })], 403);
  await commit(admin, [write(reservation, editedDates, { patch: true })]);
  const saved = await read(entrant, reservation);
  assert.equal(saved.fields.bookingStart.stringValue, editedDates.bookingStart);
  assert.equal(saved.fields.bookingEnd.stringValue, editedDates.bookingEnd);
});

test("reservation messages create private notifications for the opposite participant", async t => {
  const [owner, entrant, outsider] = await Promise.all([signIn(), signIn(), signIn()]);
  await Promise.all([
    commit(owner, [write(`users/${owner.id}`, { userType: "campsite owner" })]),
    commit(entrant, [write(`users/${entrant.id}`, { userType: "entrant" })]),
    commit(outsider, [write(`users/${outsider.id}`, { userType: "entrant" })])
  ]);

  const reservationId = randomUUID();
  const reservation = `reservations/${reservationId}`;
  await commit(owner, [write(reservation, {
    id: reservationId, ownerId: owner.id, entrantId: entrant.id, status: "INVITED"
  })]);

  function draft(sender, recipient) {
    const id = randomUUID();
    const messagePath = `messages/${id}`;
    const noticePath = `${messageNotifications}/${id}`;
    return {
      id,
      messagePath,
      noticePath,
      message: write(messagePath, {
        id, reservationId, senderId: sender.id, recipientId: recipient.id,
        senderIsOwner: sender.id === owner.id, text: "Meet me at the gate.", sentAt: Date.now(), read: false
      }),
      touchReservation: write(reservation, { lastMessageId: id }, { patch: true }),
      notice: (overrides = {}, path = noticePath) => write(path, {
        reservationId, senderId: sender.id, userId: recipient.id, read: false, ...overrides
      }, { serverTime: true })
    };
  }

  const ownerMessage = draft(owner, entrant);
  await t.test("the camper receives the owner message notification and can acknowledge it", async () => {
    await commit(owner, [ownerMessage.message, ownerMessage.touchReservation, ownerMessage.notice()]);
    const record = await read(entrant, ownerMessage.noticePath);
    assert.deepEqual(record.fields, {
      senderId: encode(owner.id), userId: encode(entrant.id), reservationId: encode(reservationId),
      read: encode(false), sentAt: { timestampValue: record.fields.sentAt.timestampValue }
    });
    assert.ok(Number.isFinite(Date.parse(record.fields.sentAt.timestampValue)));
    assert.deepEqual(await inbox(entrant, entrant.id), [record]);
    assert.deepEqual(await inbox(owner, owner.id), []);
    await read(owner, ownerMessage.noticePath, 403);
    await read(outsider, ownerMessage.noticePath, 403);
    await inbox(outsider, entrant.id, 403);
    await inbox(entrant, undefined, 403);

    await commit(owner, [write(ownerMessage.noticePath, { read: true }, { patch: true })], 403);
    await commit(entrant, [write(ownerMessage.noticePath, { senderId: entrant.id, read: true }, { patch: true })], 403);
    await commit(entrant, [write(ownerMessage.noticePath, { read: true }, { patch: true })]);
    await commit(entrant, [write(ownerMessage.noticePath, { read: false }, { patch: true })], 403);
    const acknowledged = await read(entrant, ownerMessage.noticePath);
    assert.deepEqual(acknowledged.fields, { ...record.fields, read: encode(true) });
  });

  await t.test("the owner receives a message notification for the camper's reply", async () => {
    const reply = draft(entrant, owner);
    await commit(entrant, [reply.message, reply.touchReservation, reply.notice()]);
    const [record] = await inbox(owner, owner.id);
    assert.ok(record.name.endsWith(`/${reply.noticePath}`));
    assert.deepEqual(record.fields.senderId, encode(entrant.id));
    assert.deepEqual(record.fields.read, encode(false));
    await read(entrant, reply.noticePath, 403);
    const booking = await read(owner, reservation);
    assert.deepEqual(booking.fields.lastMessageId, encode(reply.id));
  });

  await t.test("an unpaired or mismatched notification cannot save any part of the send", async () => {
    const pending = draft(owner, entrant);
    const before = await read(owner, reservation);
    await commit(owner, [pending.touchReservation, pending.notice()], 403);
    await commit(owner, [pending.message, pending.notice()], 403);
    await commit(owner, [pending.message, pending.touchReservation, pending.notice({ userId: outsider.id })], 403);
    await commit(owner, [pending.message, pending.touchReservation, pending.notice({ text: "Copied chat" })], 403);
    await read(owner, pending.messagePath, 404);
    assert.deepEqual(await read(owner, reservation), before);
  });

  await t.test("the sender cannot impersonate or substitute the reservation participants", async () => {
    const spoof = draft(entrant, owner);
    await commit(outsider, [spoof.message, spoof.touchReservation, spoof.notice()], 403);
    const misdirected = draft(owner, outsider);
    await commit(owner, [misdirected.message, misdirected.touchReservation, misdirected.notice()], 403);
    const takeover = draft(outsider, entrant);
    await commit(outsider, [takeover.message, write(reservation, {
      ownerId: outsider.id, lastMessageId: takeover.id
    }, { patch: true }), takeover.notice()], 403);
  });

  await t.test("legacy alert writes are blocked and chat writes cannot be replayed to create alerts", async () => {
    const legacy = draft(owner, entrant);
    await commit(owner, [legacy.message, legacy.touchReservation, legacy.notice({}, `messageNotifications/${legacy.id}`)], 403);
    await read(owner, legacy.messagePath, 404);
    await commit(owner, [legacy.message, legacy.touchReservation]);
    await commit(owner, [legacy.touchReservation, legacy.notice()], 403);
    await commit(owner, [ownerMessage.message, ownerMessage.touchReservation, ownerMessage.notice()], 403);
    const alerts = await inbox(entrant, entrant.id);
    assert.equal(alerts.length, 1);
    assert.ok(alerts[0].name.endsWith(`/${ownerMessage.noticePath}`));
  });
});
