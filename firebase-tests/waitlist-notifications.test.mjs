import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

const project = "demo-waitlist-notifications";
const auth = "http://127.0.0.1:9109/identitytoolkit.googleapis.com/v1/accounts";
const root = `projects/${project}/databases/(default)/documents`;
const firestore = `http://127.0.0.1:8190/v1/${root}`;
const waitlistNotifications = "notifications/waitlist/items";
const fieldsFor = fields => Object.fromEntries(Object.entries(fields).map(([key, value]) => [key, encode(value)]));

function encode(value) {
  if (typeof value === "string") return { stringValue: value };
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") return { integerValue: String(value) };
  if (Array.isArray(value)) return { arrayValue: { values: value.map(encode) } };
  return value;
}

async function request(url, { token, body, status = 200 } = {}) {
  const method = body === undefined ? "GET" : "POST";
  const response = await fetch(url, {
    method,
    headers: {
      ...(token ? { Authorization: `Bearer ${token}` } : {}),
      ...(body ? { "Content-Type": "application/json" } : {})
    },
    body: body === undefined ? undefined : JSON.stringify(body)
  });
  const raw = await response.text();
  assert.equal(response.status, status, `${method} ${url}: ${raw}`);
  return JSON.parse(raw);
}

async function signIn({ email, password } = {}, newUser = true) {
  const action = newUser ? "signUp" : "signInWithPassword";
  const account = await request(`${auth}:${action}?key=demo`, {
    body: { email, password, returnSecureToken: true }
  });
  return { id: account.localId, token: account.idToken };
}

function update(path, values, { patch = false, sentAt = false } = {}) {
  return {
    update: { name: `${root}/${path}`, fields: fieldsFor(values) },
    ...(patch ? { updateMask: { fieldPaths: Object.keys(values) } } : {}),
    ...(sentAt ? { updateTransforms: [{ fieldPath: "sentAt", setToServerValue: "REQUEST_TIME" }] } : {})
  };
}

function commit(account, writes, status = 200) {
  return request(`${firestore}:commit`, { token: account?.token, body: { writes }, status });
}

function read(account, path, status = 200) {
  return request(`${firestore}/${path.split("/").map(encodeURIComponent).join("/")}`, {
    token: account?.token, status
  });
}

function queryWaitlistNotifications(account, query, status) {
  return request(`${firestore}/notifications/waitlist:runQuery`, {
    token: account?.token,
    body: {
      structuredQuery: {
        from: [{ collectionId: "items" }],
        ...query
      }
    },
    status
  });
}

function history(account, fieldPath, profileId, status) {
  const query = profileId ? {
    where: { fieldFilter: { field: { fieldPath }, op: "EQUAL", value: encode(profileId) } }
  } : {};
  return queryWaitlistNotifications(account, query, status);
}

function inbox(account, profileId, status = 200) {
  return history(account, "userId", profileId, status);
}

function sentBy(account, profileId, status = 200) {
  return history(account, "senderId", profileId, status);
}

function notices(rows) {
  return rows.flatMap(row => row.document ? [row.document.fields] : []);
}

test("waitlist notifications enforce live membership, ownership, and private durable delivery", async t => {
  const credentials = { email: `${randomUUID()}@example.test`, password: "test-password" };
  const [owner, otherOwner, entrant, outsider, admin, mapped] = await Promise.all([
    signIn(), signIn(), signIn(credentials), signIn(), signIn(), signIn()
  ]);
  const server = { token: "owner" };
  const mappedProfile = `legacy-${randomUUID()}`;
  const camp = `River Camp ${randomUUID()}`;
  const otherCamp = `Other Camp ${randomUUID()}`;
  const historicalCamp = `History Camp ${randomUUID()}`;
  const lottery = `lottery-${randomUUID()}`;
  const otherLottery = `lottery-${randomUUID()}`;
  const previous = `history-${randomUUID()}`;
  const path = `campsites/${camp}/lottery/current`;
  const otherPath = `campsites/${otherCamp}/lottery/current`;
  const historicalPath = `campsites/${historicalCamp}/lottery/history_${previous}`;
  const lotteryFields = (id, site, siteOwner, waitlist, rest = {}) => ({
    id, ownerId: siteOwner, createdById: siteOwner, campsiteOwnerId: siteOwner, campsiteIds: [site],
    waitlist, waitlistCapacity: 4, winners: [], drawn: false, ...rest
  });

  await commit(owner, [update(`users/${owner.id}`, { userType: "campsite owner" })]);
  await commit(otherOwner, [update(`users/${otherOwner.id}`, { userType: "campsite owner" })]);
  await commit(entrant, [update(`users/${entrant.id}`, { userType: "entrant", name: "Sam Camper" })]);
  await commit(outsider, [update(`users/${outsider.id}`, { userType: "entrant" })]);
  await commit(server, [
    update(`users/${admin.id}`, { userType: "admin" }),
    update(`profileAuth/${mapped.id}`, { profileId: mappedProfile }),
    update(`users/${mappedProfile}`, { userType: "entrant" }),
    update(`campsites/${historicalCamp}`, { name: historicalCamp, ownerID: owner.id }),
    update(historicalPath, lotteryFields(previous, historicalCamp, otherOwner.id, [entrant.id], {
      drawn: true, isHistorical: true
    }))
  ]);
  await commit(owner, [update(`campsites/${camp}`, { name: camp, ownerID: owner.id })]);
  await commit(otherOwner, [update(`campsites/${otherCamp}`, { name: otherCamp, ownerID: otherOwner.id })]);
  await commit(owner, [update(path, lotteryFields(lottery, camp, owner.id, []))]);
  await commit(otherOwner, [update(otherPath, lotteryFields(otherLottery, otherCamp, otherOwner.id, []))]);
  await commit(entrant, [update(path, { waitlist: [entrant.id] }, { patch: true })]);
  await commit(mapped, [update(path, { waitlist: [entrant.id, mappedProfile] }, { patch: true })]);
  await commit(outsider, [update(otherPath, { waitlist: [outsider.id] }, { patch: true })]);

  const draft = (overrides = {}) => ({
    id: randomUUID(), senderId: owner.id, userId: entrant.id, campsiteId: camp, lotteryId: lottery,
    type: "WAITLIST_MESSAGE", message: "The south gate opens at noon.", ...overrides
  });
  const ref = notice => `${waitlistNotifications}/${notice.id}`;
  const send = (account, notice, status = 200) =>
    commit(account, [update(ref(notice), { ...notice, read: false }, { sentAt: true })], status);

  const sent = draft({ recipientName: "Sam Camper" });
  let originalTimestamp;
  await t.test("a session resolves its own legacy binding without exposing other bindings", async () => {
    await read(owner, `profileAuth/${owner.id}`, 404);
    const binding = await read(mapped, `profileAuth/${mapped.id}`);
    assert.deepEqual(binding.fields.profileId, encode(mappedProfile));
    await read(owner, `profileAuth/${mapped.id}`, 403);
  });

  await t.test("sending stores exact metadata and preserves participant receipts and history", async () => {
    await send(owner, sent);
    const record = (await read(entrant, ref(sent))).fields;
    assert.deepEqual(record, {
      ...fieldsFor(sent), read: encode(false), sentAt: { timestampValue: record.sentAt.timestampValue }
    });
    originalTimestamp = record.sentAt.timestampValue;
    assert.ok(Number.isFinite(Date.parse(originalTimestamp)));
    assert.deepEqual(notices(await inbox(entrant, entrant.id)), [record]);
    assert.deepEqual(notices(await sentBy(owner, owner.id)), [record]);
    assert.deepEqual(notices(await sentBy(otherOwner, otherOwner.id)), []);
    assert.deepEqual(notices(await sentBy(admin, admin.id)), []);
    assert.deepEqual(notices(await inbox(mapped, mappedProfile)), []);
    await read(owner, ref(sent));
    await read(otherOwner, ref(sent), 403);
    await read(outsider, ref(sent), 403);
    await read(admin, ref(sent), 403);
    await read(null, ref(sent), 403);
    await inbox(outsider, entrant.id, 403);
    await inbox(entrant, null, 403);
    await sentBy(otherOwner, owner.id, 403);
    await sentBy(entrant, owner.id, 403);
    assert.deepEqual(notices(await sentBy(admin, owner.id)), [record]);
    await sentBy(null, owner.id, 403);
    await sentBy(owner, null, 403);
  });

  await t.test("a fresh authenticated session retrieves the same Firebase record", async () => {
    const reopened = await signIn(credentials, false);
    assert.equal(reopened.id, entrant.id);
    assert.equal(notices(await inbox(reopened, entrant.id))[0].sentAt.timestampValue, originalTimestamp);
  });

  await t.test("notification categories isolate private records and block legacy writes", async () => {
    const legacy = draft();
    await commit(owner, [update(`waitlistNotifications/${legacy.id}`, { ...legacy, read: false }, { sentAt: true })], 403);
    const result = {
      userId: entrant.id, lotteryId: lottery, type: "WIN", message: "You won!", read: false, createdAt: Date.now()
    };
    const pending = { remainingEntrantIds: [entrant.id], winnerIds: [entrant.id], campsiteName: camp };
    await commit(owner, [update(`notifications/${legacy.id}`, result)], 403);
    await commit(owner, [update(`lotteryDrawResults/${lottery}`, pending)], 403);
    await commit(owner, [update("notifications/waitlist", { label: "Waitlist notifications" })], 403);
    await commit(owner, [update(`notifications/waitlist/other/${legacy.id}`, result)], 403);

    const groupedResult = `notifications/system/items/${legacy.id}`;
    const groupedPending = `notifications/system/pendingDraws/${lottery}`;
    await commit(owner, [update(groupedResult, result), update(groupedPending, pending)]);
    assert.deepEqual((await read(entrant, groupedResult)).fields, fieldsFor(result));
    assert.deepEqual((await read(entrant, groupedPending)).fields, fieldsFor(pending));
    await read(null, groupedResult, 403);
    await read(null, groupedPending, 403);
    await commit(owner, [
      { delete: `${root}/${groupedResult}` },
      { delete: `${root}/${groupedPending}` }
    ]);
  });

  await t.test("repeat send preserves the original write and honors recipient-only read status", async () => {
    await commit(entrant, [update(ref(sent), { read: true }, { patch: true })]);
    await commit(entrant, [update(`users/${entrant.id}`, { name: "Sam Rivers" }, { patch: true })]);
    await send(owner, sent, 403);
    const { recipientName, ...confirmation } = sent;
    await commit(owner, [update(ref(sent), confirmation, { patch: true })]);
    await commit(owner, [update(ref(sent), { message: "Changed" }, { patch: true })], 403);
    await commit(owner, [update(ref(sent), { recipientName: "Sam Rivers" }, { patch: true })], 403);
    await commit(owner, [update(ref(sent), { read: false }, { patch: true })], 403);
    await commit(entrant, [update(ref(sent), { message: "Changed" }, { patch: true })], 403);
    await commit(outsider, [update(ref(sent), { read: true }, { patch: true })], 403);
    const records = notices(await inbox(entrant, entrant.id));
    assert.equal(records.length, 1);
    assert.deepEqual(records[0].read, encode(true));
    assert.equal(records[0].sentAt.timestampValue, originalTimestamp);
    assert.deepEqual(records[0].recipientName, encode(recipientName));
  });

  await t.test("a sender must retain an authorized role to read sent history", async () => {
    await commit(server, [update(`users/${owner.id}`, { userType: "entrant" }, { patch: true })]);
    try {
      await read(owner, ref(sent), 403);
      await sentBy(owner, owner.id, 403);
      await read(entrant, ref(sent));
    } finally {
      await commit(server, [update(`users/${owner.id}`, { userType: "campsite owner" }, { patch: true })]);
    }
  });

  await t.test("rules reject nonowners, impersonation, other campsites, and invalid messages", async () => {
    await send(null, draft(), 403);
    await send(entrant, draft(), 403);
    await send(otherOwner, draft({ senderId: otherOwner.id }), 403);
    await send(owner, draft({ senderId: otherOwner.id, campsiteId: otherCamp, lotteryId: otherLottery, userId: outsider.id }), 403);
    await send(owner, draft({ userId: outsider.id }), 403);
    await send(owner, draft({ lotteryId: otherLottery }), 403);
    await send(owner, draft({ message: " \t\n\u00a0\u2003 " }), 403);
    await send(owner, draft({ message: "a".repeat(2001) }), 403);
    await send(owner, draft({ userId: "missing-profile" }), 403);
    await send(owner, draft({ recipientName: "Forged name" }), 403);
    await send(owner, draft({ recipientName: true }), 403);
    assert.deepEqual(notices(await inbox(outsider, outsider.id)), []);
  });

  await t.test("an admin can send to an actual waitlist member at a campsite they do not own", async () => {
    const adminNotice = draft({ senderId: admin.id, recipientName: "Sam Rivers" });
    await send(admin, adminNotice);
    const record = (await read(entrant, ref(adminNotice))).fields;
    assert.deepEqual(notices(await sentBy(admin, admin.id)), [record]);
    await read(admin, ref(adminNotice));
    await read(owner, ref(adminNotice), 403);
    await sentBy(owner, admin.id, 403);
    await send(admin, draft({ senderId: admin.id, userId: outsider.id }), 403);
    await send(admin, draft({ senderId: admin.id, lotteryId: otherLottery }), 403);
    const orphaned = `missing-${randomUUID()}`;
    await commit(server, [update(`campsites/${orphaned}/lottery/current`,
      lotteryFields(lottery, orphaned, owner.id, [entrant.id]))]);
    await send(admin, draft({ senderId: admin.id, campsiteId: orphaned }), 403);
    await send(admin, draft({ senderId: owner.id }), 403);
  });

  await t.test("a campsite owner can join and leave another owner's lottery and receive its notice", async () => {
    const membership = { mapValue: { fields: fieldsFor({ lotteryId: otherLottery, campsiteName: otherCamp }) } };
    const mine = `users/${owner.id}`;
    await commit(owner, [
      update(otherPath, { waitlist: [outsider.id, owner.id] }, { patch: true }),
      update(mine, { joinedLotteries: [membership] }, { patch: true })
    ]);
    assert.deepEqual((await read(owner, otherPath)).fields.waitlist, encode([outsider.id, owner.id]));
    assert.deepEqual((await read(owner, mine)).fields.joinedLotteries, encode([membership]));

    const notice = draft({
      senderId: otherOwner.id, userId: owner.id, campsiteId: otherCamp, lotteryId: otherLottery
    });
    await send(otherOwner, notice);
    await read(owner, ref(notice));
    await read(outsider, ref(notice), 403);

    await commit(owner, [
      update(otherPath, { waitlist: [outsider.id] }, { patch: true }),
      update(mine, { joinedLotteries: [] }, { patch: true })
    ]);
    assert.deepEqual((await read(owner, otherPath)).fields.waitlist, encode([outsider.id]));
    assert.deepEqual((await read(owner, mine)).fields.joinedLotteries.arrayValue.values ?? [], []);
    await send(otherOwner, { ...notice, id: randomUUID() }, 403);
  });

  await t.test("shared lotteries exclude owners of any participating site", async () => {
    const guestOwner = await signIn();
    await commit(guestOwner, [update(`users/${guestOwner.id}`, { userType: "campsite owner" })]);
    const sites = [`Shared primary ${randomUUID()}`, `Shared secondary ${randomUUID()}`];
    const owners = [otherOwner, owner];
    const shared = `shared-${randomUUID()}`;
    const copies = sites.map(site => `campsites/${site}/lottery/current`);
    await Promise.all(sites.map((site, index) =>
      commit(owners[index], [update(`campsites/${site}`, { name: site, ownerID: owners[index].id })])));
    await commit(admin, copies.map((copy, index) => update(copy,
      lotteryFields(shared, sites[index], owners[0].id, [], {
        campsiteIds: sites, campsiteOwnerId: owners[index].id, createdById: admin.id
      }))));

    // The secondary owner's profile can omit the campsite, which does not change its live owner.
    await commit(owner, [update(`users/${owner.id}`, { campsiteIds: [] }, { patch: true })]);
    const join = (copy, account) => update(copy, { waitlist: [account.id] }, { patch: true });
    await commit(owner, [join(copies[0], owner)], 403);
    await commit(owner, [join(copies[1], owner)], 403);
    await commit(owner, copies.map(copy => join(copy, owner)), 403);
    await commit(guestOwner, [join(copies[1], guestOwner)], 403);
    await commit(guestOwner, copies.map(copy => join(copy, guestOwner)));
    for (const copy of copies) {
      assert.deepEqual((await read(guestOwner, copy)).fields.waitlist, encode([guestOwner.id]));
    }
    await commit(guestOwner, copies.map(copy => update(copy, { waitlist: [] }, { patch: true })));
  });

  await t.test("the shared ownership check allows eight sites and fails closed beyond that", async () => {
    const guest = await signIn();
    const guestProfile = `legacy-owner-${randomUUID()}`;
    await commit(server, [
      update(`profileAuth/${guest.id}`, { profileId: guestProfile }),
      update(`users/${guestProfile}`, { userType: "campsite owner" })
    ]);

    for (const [size, status] of [[8, 200], [9, 403]]) {
      const sites = Array.from({ length: size }, () => `Shared ${randomUUID()}`);
      const shared = `shared-${randomUUID()}`;
      const copies = sites.map(site => `campsites/${site}/lottery/current`);
      await commit(server, sites.flatMap((site, index) => [
        update(`campsites/${site}`, { name: site, ownerID: owner.id }),
        update(copies[index], lotteryFields(shared, site, owner.id, [], { campsiteIds: sites }))
      ]));
      await commit(guest, copies.map(copy => update(copy, {
        waitlist: [guestProfile]
      }, { patch: true })), status);
    }
  });

  await t.test("owner cannot forge membership or reuse a prior owner's historical roster", async () => {
    await commit(owner, [update(path, { waitlist: [entrant.id, outsider.id] }, { patch: true })], 403);
    await commit(outsider, [update(path, { waitlist: [entrant.id] }, { patch: true })], 403);
    await commit(outsider, [update(`users/${outsider.id}`, { userType: "admin" }, { patch: true })], 403);
    await commit(otherOwner, [update(`campsites/${camp}`, { ownerID: otherOwner.id }, { patch: true })], 403);
    await commit(otherOwner, [update(`profileAuth/${otherOwner.id}`, { profileId: owner.id })], 403);
    await send(owner, draft({ campsiteId: historicalCamp, lotteryId: previous }), 403);
    await commit(entrant, [update(path, { waitlist: [mappedProfile] }, { patch: true })]);
    await send(owner, draft(), 403);
  });

  await t.test("owners cannot send to a drawn or archived waitlist but retain existing sent history", async () => {
    const toLegacyProfile = draft({ userId: mappedProfile });
    await send(owner, toLegacyProfile);
    const racingDraft = draft({ userId: mappedProfile });
    await commit(owner, [
      update(path, { drawn: true, winners: [mappedProfile] }, { patch: true }),
      update(ref(racingDraft), { ...racingDraft, read: false }, { sentAt: true })
    ], 403);
    await commit(owner, [update(path, { drawn: true, winners: [mappedProfile] }, { patch: true })]);
    await read(owner, path);
    await send(owner, draft({ userId: mappedProfile }), 403);
    const adminCurrent = draft({ senderId: admin.id, userId: mappedProfile });
    await send(admin, adminCurrent);
    const archive = `campsites/${camp}/lottery/history_${lottery}`;
    await commit(owner, [
      update(archive, lotteryFields(lottery, camp, owner.id, [mappedProfile], {
        drawn: true, winners: [mappedProfile], isHistorical: true
      })),
      update(path, lotteryFields(`new-${lottery}`, camp, owner.id, []))
    ]);
    await read(owner, archive);
    await send(owner, draft({ userId: mappedProfile }), 403);
    await commit(owner, [update(ref(toLegacyProfile), toLegacyProfile, { patch: true })]);
    const adminArchived = draft({ senderId: admin.id, userId: mappedProfile });
    await send(admin, adminArchived);
    assert.deepEqual(new Set(notices(await inbox(mapped, mappedProfile)).map(record => record.id.stringValue)),
      new Set([toLegacyProfile.id, adminCurrent.id, adminArchived.id]));
    const legacy = (await read(mapped, ref(toLegacyProfile))).fields;
    assert.equal("recipientName" in legacy, false);
    const history = notices(await sentBy(owner, owner.id));
    assert.equal(history.length, 2);
    assert.ok(history.some(record => record.id.stringValue === toLegacyProfile.id));
    await read(entrant, ref(toLegacyProfile), 403);
  });

  await t.test("a stale secondary copy cannot reopen a drawn or archived primary waitlist", async () => {
    const primary = `Primary ${randomUUID()}`;
    const secondary = `Secondary ${randomUUID()}`;
    const shared = `shared-${randomUUID()}`;
    const primaryPath = `campsites/${primary}/lottery/current`;
    const secondaryPath = `campsites/${secondary}/lottery/current`;
    const fields = { campsiteIds: [primary, secondary] };
    await commit(server, [
      update(`campsites/${primary}`, { name: primary, ownerID: otherOwner.id }),
      update(`campsites/${secondary}`, { name: secondary, ownerID: owner.id }),
      update(primaryPath, lotteryFields(shared, primary, otherOwner.id, [mappedProfile], fields)),
      update(secondaryPath, lotteryFields(shared, secondary, owner.id, [mappedProfile], fields))
    ]);
    const notice = () => draft({ userId: mappedProfile, campsiteId: secondary, lotteryId: shared });
    await send(owner, notice());
    await commit(otherOwner, [update(primaryPath, { drawn: true, winners: [mappedProfile] }, { patch: true })]);
    await send(owner, notice(), 403);
    await commit(otherOwner, [
      update(`campsites/${primary}/lottery/history_${shared}`,
        lotteryFields(shared, primary, otherOwner.id, [mappedProfile], { ...fields, drawn: true, winners: [mappedProfile], isHistorical: true })),
      update(primaryPath, lotteryFields(`new-${shared}`, primary, otherOwner.id, []))
    ]);
    await send(owner, notice(), 403);
  });

  await t.test("only admins can list recent waitlist notifications across recipients", async () => {
    const newer = draft({
      senderId: otherOwner.id, userId: outsider.id, campsiteId: otherCamp, lotteryId: otherLottery
    });
    await send(otherOwner, newer);

    const query = {
      orderBy: [{ field: { fieldPath: "sentAt" }, direction: "DESCENDING" }],
      limit: 200
    };
    const records = notices(await queryWaitlistNotifications(admin, query));
    const knownIds = records.map(record => record.id.stringValue)
      .filter(id => id === sent.id || id === newer.id);
    assert.deepEqual(knownIds, [newer.id, sent.id]);
    for (const account of [entrant, owner, null]) {
      await queryWaitlistNotifications(account, query, 403);
    }

    await read(admin, ref(newer), 403);
    await commit(admin, [update(ref(newer), { read: true }, { patch: true })], 403);
    await commit(admin, [{ delete: `${root}/${ref(newer)}` }], 403);
    assert.deepEqual((await read(outsider, ref(newer))).fields.read, encode(false));
  });

  await t.test("sent history keeps the recorded name after the recipient profile is deleted", async () => {
    await commit(entrant, [{ delete: `${root}/users/${entrant.id}` }]);
    const persisted = (await read(owner, ref(sent))).fields;
    assert.deepEqual(persisted.recipientName, encode("Sam Camper"));
    assert.ok(notices(await sentBy(owner, owner.id)).some(record => record.id.stringValue === sent.id));
    await read(entrant, ref(sent), 403);
  });
});
