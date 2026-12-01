import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

const project = "demo-lottery-co-hosting";
const auth = "http://127.0.0.1:9109/identitytoolkit.googleapis.com/v1/accounts";
const root = `projects/${project}/databases/(default)/documents`;
const firestore = `http://127.0.0.1:8190/v1/${root}`;
const server = "owner";
const bookingStart = "2030-07-10T15:00";
const bookingEnd = "2030-07-12T10:00";

function encode(value) {
  if (typeof value === "string") return { stringValue: value };
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") return { integerValue: String(value) };
  if (Array.isArray(value)) return { arrayValue: value.length ? { values: value.map(encode) } : {} };
  return value;
}

const map = values => ({
  mapValue: { fields: Object.fromEntries(Object.entries(values).map(([key, value]) => [key, encode(value)])) }
});

function set(path, values, patch = false) {
  return {
    update: {
      name: `${root}/${path}`,
      fields: Object.fromEntries(Object.entries(values).map(([key, value]) => [key, encode(value)]))
    },
    ...(patch ? { updateMask: { fieldPaths: Object.keys(values) } } : {})
  };
}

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

function commit(token, writes, status = 200) {
  return request(`${firestore}:commit`, { token, body: { writes }, status });
}

async function signIn(userType = "campsite owner", legacy = false) {
  const account = await request(`${auth}:signUp?key=demo`, { body: { returnSecureToken: true } });
  const profileId = legacy ? `legacy-${randomUUID()}` : account.localId;
  if (legacy) {
    await commit(server, [
      set(`users/${profileId}`, { userType }),
      set(`profileAuth/${account.localId}`, { profileId })
    ]);
  } else {
    await commit(account.idToken, [set(`users/${profileId}`, { userType })]);
  }
  return { id: profileId, token: account.idToken };
}

function get(token, path, status = 200) {
  return request(`${firestore}/${path}`, { token, status });
}

const campsitePath = id => `campsites/${id}`;
const current = id => `${campsitePath(id)}/lottery/current`;
const schedule = id => `bookingSchedules/${id}`;
const inbox = id => `notifications/system/items/${id}`;
const timestamp = hours => ({ timestampValue: new Date(Date.now() + hours * 3_600_000).toISOString() });
const registrationTime = hours => new Date(Date.now() + (hours - 6) * 3_600_000).toISOString().slice(0, 16);

function campsite(id, owner, occupancy = 4) {
  return set(campsitePath(id), { name: id, ownerID: owner.id, inLottery: false, occupancy });
}

function makeLottery(host, campsiteIds, invitedCampsiteIds, allowsCustomCoHostPeriods = false) {
  const id = randomUUID();
  return {
    id, bookingScheduleId: id, ownerId: host.id, createdById: host.id, campsiteIds,
    acceptsCoHosts: true, registrationStartAt: timestamp(1), registrationEndAt: timestamp(2),
    registrationStart: registrationTime(1), registrationEnd: registrationTime(2), allowsCustomCoHostPeriods,
    numWinners: 2, waitlistCapacity: 10, waitlist: [], winners: [], drawn: false,
    coHostedCampsiteIds: [], invitedCampsiteIds
  };
}

function createWrites(lottery) {
  const { id, campsiteIds, ownerId } = lottery;
  return [
    ...campsiteIds.flatMap((site, index) => [
      set(current(site), { ...lottery, isPrimary: index === 0, campsiteOwnerId: ownerId }),
      set(campsitePath(site), { inLottery: true }, true)
    ]),
    set(schedule(id), { lotteryId: id, ownerId, campsiteIds, bookingStart, bookingEnd,
      coHostPrimaryCampsiteId: campsiteIds[0] })
  ];
}

function makeInvitation(lottery, campsiteId, owner) {
  const primaryCampsiteId = lottery.campsiteIds[0];
  return {
    id: `cohost_${lottery.id}_${campsiteId}`,
    userId: owner.id,
    lotteryId: lottery.id,
    type: "CO_HOST_INVITATION",
    message: `The owner of ${primaryCampsiteId} invited ${campsiteId} to co-host.`,
    read: false,
    createdAt: Date.now(),
    campsiteId,
    primaryCampsiteId,
    bookingStart,
    bookingEnd,
    registrationStart: lottery.registrationStart,
    registrationEnd: lottery.registrationEnd,
    allowsCustomCoHostPeriods: lottery.allowsCustomCoHostPeriods,
    inviteStatus: "PENDING"
  };
}

const send = notice => set(inbox(notice.id), notice);
const respond = (notice, inviteStatus) => set(inbox(notice.id), { read: true, inviteStatus }, true);
const remove = path => ({ delete: `${root}/${path}` });

function contribute(lottery, campsiteId, owner, periods = {}) {
  const campsiteIds = [...lottery.campsiteIds, campsiteId];
  const changes = { campsiteIds, coHostedCampsiteIds: [campsiteId], coHostChangeCampsiteId: campsiteId };
  return [
    ...lottery.campsiteIds.map(id => set(current(id), changes, true)),
    set(current(campsiteId), { ...lottery, ...changes, isPrimary: false, campsiteOwnerId: owner.id }),
    set(campsitePath(campsiteId), { inLottery: true }, true),
    set(schedule(lottery.id), { campsiteIds, ...periods }, true)
  ];
}

test("co-host invitation notifications are sent with a new lottery and can only be answered by recipients", async t => {
  const [host, firstOwner, secondOwner, entrant] = await Promise.all([
    signIn(), signIn(), signIn(), signIn("entrant")
  ]);
  const prefix = randomUUID();
  const primary = `primary-${prefix}`;
  const first = `first-${prefix}`;
  const second = `second-${prefix}`;
  const small = `small-${prefix}`;
  const busy = `busy-${prefix}`;
  await commit(server, [
    campsite(primary, host), campsite(first, firstOwner), campsite(second, secondOwner),
    campsite(small, secondOwner, 1), campsite(busy, secondOwner), set(current(busy), { drawn: false })
  ]);
  const listing = makeLottery(host, [primary], [first, second]);
  const firstInvite = makeInvitation(listing, first, firstOwner);
  const secondInvite = makeInvitation(listing, second, secondOwner);
  const create = createWrites(listing);

  await t.test("a pending invitation must describe a real new lottery and an eligible campsite", async () => {
    await commit(host.token, [send(firstInvite)], 403);
    await commit(host.token, [...create, send({ ...firstInvite, bookingEnd: "2030-07-11T10:00" })], 403);
    await commit(host.token, [...create, send({ ...firstInvite, registrationStart: "2030-07-11T10:00" })], 403);
    await commit(host.token, [...create, send({ ...firstInvite, allowsCustomCoHostPeriods: true })], 403);
    await commit(host.token, [...create, send({ ...firstInvite, userId: secondOwner.id })], 403);
    await commit(host.token, [...create, send({ ...firstInvite, message: "Arbitrary text" })], 403);
    await commit(host.token, [...createWrites({ ...listing, invitedCampsiteIds: [small] }),
      send(makeInvitation(listing, small, secondOwner))], 403);
    await commit(host.token, [...createWrites({ ...listing, invitedCampsiteIds: [busy] }),
      send(makeInvitation(listing, busy, secondOwner))], 403);
    await commit(host.token, [...createWrites({ ...listing, invitedCampsiteIds: [second] }), send(firstInvite)], 403);
    await commit(entrant.token, [...create, send(firstInvite)], 403);
  });

  await t.test("two recipients receive notifications while only the host's campsite enters the lottery", async () => {
    await commit(host.token, [...create, send(firstInvite), send(secondInvite)]);
    const firstNotice = await get(firstOwner.token, inbox(firstInvite.id));
    const secondNotice = await get(secondOwner.token, inbox(secondInvite.id));
    assert.deepEqual(firstNotice.fields.inviteStatus, encode("PENDING"));
    assert.deepEqual(secondNotice.fields.inviteStatus, encode("PENDING"));
    assert.deepEqual(firstNotice.fields.bookingStart, encode(bookingStart));
    assert.deepEqual(firstNotice.fields.registrationStart, encode(listing.registrationStart));
    assert.deepEqual(firstNotice.fields.registrationEnd, encode(listing.registrationEnd));
    assert.deepEqual(firstNotice.fields.allowsCustomCoHostPeriods, encode(false));
    assert.deepEqual((await get(host.token, current(primary))).fields.campsiteIds, encode([primary]));
    await get(firstOwner.token, current(first), 404);
    await commit(host.token, [send(makeInvitation(listing, busy, secondOwner))], 403);
  });

  await t.test("recipient read updates and declines are permitted without changing membership", async () => {
    await commit(host.token, [respond(secondInvite, "DECLINED")], 403);
    await commit(firstOwner.token, [respond(secondInvite, "DECLINED")], 403);
    await commit(secondOwner.token, [set(inbox(secondInvite.id), { read: true }, true)]);
    await commit(secondOwner.token, [respond(secondInvite, "DECLINED")]);
    await commit(secondOwner.token, [respond(secondInvite, "PENDING")], 403);
    await get(secondOwner.token, current(second), 404);
  });

  await t.test("an acceptance verifies the unchanged stay dates and committed campsite contribution", async () => {
    await commit(firstOwner.token, [respond(firstInvite, "ACCEPTED")], 403);
    await commit(firstOwner.token, [set(inbox(firstInvite.id), { bookingEnd: "2030-07-15T10:00" }, true)], 403);
    await commit(firstOwner.token, [set(inbox(firstInvite.id), { type: "WIN", read: true }, true)], 403);
    await commit(server, [set(schedule(listing.id), { bookingEnd: "2030-07-13T10:00" }, true)]);
    await commit(firstOwner.token, [...contribute(listing, first, firstOwner), respond(firstInvite, "ACCEPTED")], 403);
    await commit(server, [set(schedule(listing.id), { bookingEnd }, true)]);
    const custom = map({ [first]: map({ start: bookingStart, end: "2030-07-13T10:00" }) });
    await commit(firstOwner.token, [
      ...contribute(listing, first, firstOwner, { campsitePeriods: custom }), respond(firstInvite, "ACCEPTED")
    ], 403);
    await commit(firstOwner.token, [...contribute(listing, first, firstOwner), respond(firstInvite, "ACCEPTED")]);
    await commit(firstOwner.token, [
      set(schedule(listing.id), { campsitePeriods: custom, coHostPeriodEditCampsiteId: first }, true)
    ], 403);
    assert.deepEqual((await get(firstOwner.token, inbox(firstInvite.id))).fields.inviteStatus, encode("ACCEPTED"));
    assert.deepEqual((await get(firstOwner.token, current(first))).fields.campsiteIds, encode([primary, first]));
  });
});

test("flexible co-hosts can supply and edit only their campsite's booking period before registration", async () => {
  const [host, owner, other, admin] = await Promise.all([signIn(), signIn(), signIn(), signIn("admin", true)]);
  const suffix = randomUUID();
  const primary = `host-${suffix}`;
  const guest = `guest-${suffix}`;
  await commit(server, [campsite(primary, host), campsite(guest, owner)]);
  const listing = makeLottery(host, [primary], [guest], true);
  const notice = makeInvitation(listing, guest, owner);
  await commit(host.token, [...createWrites(listing), send(notice)]);

  const window = map({ start: "2030-07-13T15:00", end: "2030-07-15T10:00" });
  const editedWindow = map({ start: "2030-07-14T15:00", end: "2030-07-16T10:00" });
  const priorToClose = map({ start: "2020-07-14T15:00", end: "2030-07-16T10:00" });
  const inverted = map({ start: "2030-07-17T15:00", end: "2030-07-16T10:00" });
  const acceptance = periods => [
    ...contribute(listing, guest, owner, { campsitePeriods: map(periods) }),
    respond(notice, "ACCEPTED")
  ];
  await commit(owner.token, acceptance({ [guest]: priorToClose }), 403);
  await commit(owner.token, acceptance({ [guest]: inverted }), 403);
  await commit(owner.token, acceptance({ [guest]: window, [primary]: window }), 403);
  await commit(owner.token, acceptance({ [guest]: window }));

  const edit = (periods, site = guest, extra = {}) => set(schedule(listing.id), {
    campsitePeriods: map(periods), coHostPeriodEditCampsiteId: site, ...extra
  }, true);
  await commit(other.token, [edit({ [guest]: editedWindow })], 403);
  await commit(admin.token, [edit({ [guest]: editedWindow })], 403);
  await commit(admin.token, [set(schedule(listing.id), { bookingStart: "2030-07-13T10:00" }, true)], 403);
  await commit(owner.token, [edit({ [guest]: window, [primary]: editedWindow }, primary)], 403);
  await commit(owner.token, [edit({ [guest]: editedWindow }, guest, { bookingStart: "2030-07-13T10:00" })], 403);
  await commit(owner.token, [edit({ [guest]: priorToClose })], 403);
  await commit(owner.token, [edit({ [guest]: inverted })], 403);
  await commit(owner.token, [edit({ [guest]: editedWindow })]);
  await commit(owner.token, [set(schedule(listing.id), { bookings: [] }, true)]);
  assert.deepEqual((await get(owner.token, schedule(listing.id))).fields.campsitePeriods, map({ [guest]: editedWindow }));

  await commit(server, [set(current(primary), { registrationStartAt: timestamp(-1) }, true)]);
  await commit(owner.token, [edit({ [guest]: window })], 403);

  await commit(admin.token, [
    set(current(primary), { campsiteIds: [primary], coHostedCampsiteIds: [] }, true),
    remove(current(guest)),
    remove(campsitePath(guest)),
    remove(`users/${owner.id}`),
    set(schedule(listing.id), { campsiteIds: [primary], campsitePeriods: map({}) }, true)
  ]);
  assert.deepEqual((await get(admin.token, schedule(listing.id))).fields.campsiteIds, encode([primary]));
});

test("a previous contribution cannot accept an invitation after registration opens", async () => {
  const [host, owner] = await Promise.all([signIn(), signIn()]);
  const prefix = randomUUID();
  const hostSite = `host-${prefix}`;
  const guestSite = `guest-${prefix}`;
  await commit(server, [campsite(hostSite, host), campsite(guestSite, owner)]);
  const listing = makeLottery(host, [hostSite], [guestSite]);
  const notice = makeInvitation(listing, guestSite, owner);
  await commit(host.token, [...createWrites(listing), send(notice)]);
  await commit(owner.token, contribute(listing, guestSite, owner));
  await commit(server, [set(current(hostSite), { registrationStartAt: timestamp(-1) }, true)]);
  await commit(owner.token, [respond(notice, "ACCEPTED")], 403);
  await commit(owner.token, [respond(notice, "DECLINED")]);
});

test("an invited administrator can accept or decline only invitations for their own site", async () => {
  const [host, admin, otherAdmin] = await Promise.all([signIn(), signIn("admin", true), signIn("admin", true)]);
  const suffix = randomUUID();
  const primary = `host-${suffix}`;
  const first = `admin-accepts-${suffix}`;
  const second = `admin-declines-${suffix}`;
  await commit(server, [campsite(primary, host), campsite(first, admin), campsite(second, admin)]);
  const listing = makeLottery(host, [primary], [first, second]);
  const firstInvite = makeInvitation(listing, first, admin);
  const secondInvite = makeInvitation(listing, second, admin);
  await commit(host.token, [...createWrites(listing), send(firstInvite), send(secondInvite)]);

  const contribution = contribute(listing, first, admin);
  const acceptance = [...contribution, respond(firstInvite, "ACCEPTED")];
  await commit(otherAdmin.token, acceptance, 403);
  await commit(otherAdmin.token, [respond(secondInvite, "DECLINED")], 403);
  await commit(admin.token, contribution, 403);
  await commit(admin.token, [respond(firstInvite, "ACCEPTED")], 403);
  await commit(admin.token, acceptance);
  await commit(admin.token, [respond(secondInvite, "DECLINED")]);
  assert.deepEqual((await get(admin.token, inbox(firstInvite.id))).fields.inviteStatus, encode("ACCEPTED"));
  assert.deepEqual((await get(admin.token, inbox(secondInvite.id))).fields.inviteStatus, encode("DECLINED"));
  assert.deepEqual((await get(admin.token, current(first))).fields.campsiteIds, encode([primary, first]));
  await get(admin.token, current(second), 404);

  const withdrawal = [
    set(current(primary), { campsiteIds: [primary], coHostedCampsiteIds: [], coHostChangeCampsiteId: first }, true),
    remove(current(first)),
    set(campsitePath(first), { inLottery: false }, true),
    set(schedule(listing.id), { campsiteIds: [primary] }, true)
  ];
  await commit(otherAdmin.token, withdrawal, 403);
  await commit(admin.token, withdrawal);
  await get(admin.token, current(first), 404);
  assert.deepEqual((await get(admin.token, inbox(firstInvite.id))).fields.inviteStatus, encode("ACCEPTED"));
});

test("seven invitations and one host campsite fit in a single valid create transaction", async () => {
  const [host, recipient] = await Promise.all([signIn("campsite owner", true), signIn()]);
  const suffix = randomUUID();
  const hostSite = `host-${suffix}`;
  const guestSites = Array.from({ length: 7 }, (_, i) => `guest-${i}-${suffix}`);
  const previous = { ...makeLottery(host, [hostSite], []), isPrimary: true, campsiteOwnerId: host.id, drawn: true };
  await commit(server, [
    campsite(hostSite, host), set(current(hostSite), previous),
    ...guestSites.flatMap(site => [
      campsite(site, recipient),
      set(current(site), { ...makeLottery(recipient, [site], []), drawn: true })
    ])
  ]);
  const listing = makeLottery(host, [hostSite], guestSites);
  const invitations = guestSites.map(site => makeInvitation(listing, site, recipient));
  const overflow = { ...listing, invitedCampsiteIds: [...guestSites, "eighth-invite"] };
  const archive = set(`${campsitePath(hostSite)}/lottery/history_${previous.id}`, { ...previous, isHistorical: true });
  await commit(host.token, [archive, ...createWrites(overflow)], 403);
  await commit(host.token, [archive, ...createWrites(listing), ...invitations.map(send)]);
  for (const notice of invitations) {
    assert.deepEqual((await get(recipient.token, inbox(notice.id))).fields.inviteStatus, encode("PENDING"));
  }
});

for (const role of ["campsite owner", "admin"]) {
  test(`an invited ${role} can accept as the eighth participant`, async () => {
    const [host, recipient] = await Promise.all([signIn(), signIn(role, role === "admin")]);
    const suffix = randomUUID();
    const hostSites = Array.from({ length: 7 }, (_, i) => `host-${i}-${suffix}`);
    const guest = `guest-${suffix}`;
    await commit(server, [...hostSites.map(site => campsite(site, host)), campsite(guest, recipient)]);
    const listing = makeLottery(host, hostSites, [guest]);
    const notice = makeInvitation(listing, guest, recipient);
    await commit(host.token, [...createWrites(listing), send(notice)]);
    await commit(recipient.token, [...contribute(listing, guest, recipient), respond(notice, "ACCEPTED")]);
    assert.deepEqual((await get(recipient.token, inbox(notice.id))).fields.inviteStatus, encode("ACCEPTED"));
    assert.deepEqual((await get(recipient.token, current(guest))).fields.campsiteIds, encode([...hostSites, guest]));
  });
}
