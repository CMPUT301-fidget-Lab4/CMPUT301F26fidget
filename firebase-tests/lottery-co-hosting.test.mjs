import assert from "node:assert/strict";
import { randomUUID } from "node:crypto";
import { test } from "node:test";

const project = "demo-lottery-co-hosting";
const auth = "http://127.0.0.1:9109/identitytoolkit.googleapis.com/v1/accounts";
const root = `projects/${project}/databases/(default)/documents`;
const firestore = `http://127.0.0.1:8190/v1/${root}`;
const server = "owner";

function encode(value) {
  if (typeof value === "string") return { stringValue: value };
  if (typeof value === "boolean") return { booleanValue: value };
  if (typeof value === "number") return { integerValue: String(value) };
  if (Array.isArray(value)) return { arrayValue: value.length ? { values: value.map(encode) } : {} };
  return value;
}

const fieldsFor = values => Object.fromEntries(Object.entries(values).map(([key, value]) => [key, encode(value)]));
const map = values => ({ mapValue: { fields: fieldsFor(values) } });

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

async function signIn(userType) {
  const account = await request(`${auth}:signUp?key=demo`, { body: { returnSecureToken: true } });
  await commit(account.idToken, [set(`users/${account.localId}`, { userType })]);
  return { id: account.localId, token: account.idToken };
}

function set(path, values, patch = false) {
  return {
    update: { name: `${root}/${path}`, fields: fieldsFor(values) },
    ...(patch ? { updateMask: { fieldPaths: Object.keys(values) } } : {})
  };
}

function commit(token, writes, status = 200) {
  return request(`${firestore}:commit`, { token, body: { writes }, status });
}

function remove(path) {
  return { delete: `${root}/${path}` };
}

function get(token, path, status = 200) {
  return request(`${firestore}/${path}`, { token, status });
}

const campsitePath = id => `campsites/${id}`;
const current = id => `${campsitePath(id)}/lottery/current`;
const schedule = id => `bookingSchedules/${id}`;
const timestamp = hours => ({ timestampValue: new Date(Date.now() + hours * 3_600_000).toISOString() });

function campsite(id, owner, inLottery = false, occupancy = 4) {
  return set(campsitePath(id), { name: id, ownerID: owner.id, inLottery, occupancy });
}

async function createLottery(host, ids, overrides = {}, token = host.token) {
  const data = {
    id: randomUUID(), ownerId: host.id, createdById: host.id, campsiteIds: ids,
    acceptsCoHosts: true, registrationStartAt: timestamp(1), registrationEndAt: timestamp(2),
    numWinners: 2, waitlistCapacity: 10, waitlist: [], winners: [], drawn: false,
    coHostedCampsiteIds: [],
    ...overrides
  };
  data.bookingScheduleId = data.id;
  await commit(token, [
    ...ids.map((id, index) => set(current(id), {
      ...data, campsiteOwnerId: host.id, isPrimary: index === 0
    })),
    set(schedule(data.id), { campsiteIds: ids, bookingStart: "2027-07-10", bookingEnd: "2027-07-12" })
  ]);
  return data;
}

function contribution(data, site, owner, adding = true) {
  const campsiteIds = adding ? [...data.campsiteIds, site] : data.campsiteIds.filter(id => id !== site);
  const coHostedCampsiteIds = adding
    ? [...data.coHostedCampsiteIds, site]
    : data.coHostedCampsiteIds.filter(id => id !== site);
  const changes = { campsiteIds, coHostedCampsiteIds, coHostChangeCampsiteId: site };
  const next = { ...data, ...changes };
  const existing = campsiteIds.filter(id => id !== site).map(id => set(current(id), changes, true));
  const target = adding
    ? set(current(site), { ...next, campsiteOwnerId: owner.id, isPrimary: false })
    : remove(current(site));
  const writes = [
    ...existing,
    target,
    set(campsitePath(site), { inLottery: adding }, true),
    set(schedule(data.id), { campsiteIds }, true)
  ];
  return { next, writes };
}

test("campsite owners contribute their own sites to one lottery before registration", async t => {
  const [host, coHost, otherHost, entrant] = await Promise.all([
    signIn("campsite owner"), signIn("campsite owner"), signIn("campsite owner"), signIn("entrant")
  ]);
  const suffix = randomUUID();
  const primary = `primary-${suffix}`;
  const secondary = `secondary-${suffix}`;
  const contributed = `contributed-${suffix}`;
  const contributed2 = `contributed2-${suffix}`;
  const small = `small-${suffix}`;
  const hostSpare = `host-spare-${suffix}`;
  const prior = {
    id: `prior-${suffix}`, ownerId: coHost.id, createdById: coHost.id, campsiteOwnerId: coHost.id,
    campsiteIds: [contributed], waitlist: [], winners: [], drawn: true, isPrimary: true
  };
  await commit(server, [
    campsite(primary, host, true), campsite(secondary, host, true), campsite(contributed, coHost),
    campsite(contributed2, otherHost), campsite(small, coHost, false, 1), campsite(hostSpare, host),
    set(current(contributed), prior)
  ]);
  const listing = await createLottery(host, [primary, secondary]);
  const adding = contribution(listing, contributed, coHost);
  const archived = set(`${campsitePath(contributed)}/lottery/history_${prior.id}`, { ...prior, isHistorical: true });

  await t.test("contributors cannot alter shared settings or nominate someone else's campsite", async () => {
    await commit(coHost.token, [set(current(primary), { numWinners: 3 }, true)], 403);
    await commit(otherHost.token, [...adding.writes, archived], 403);
    await commit(entrant.token, contribution(listing, contributed2, otherHost).writes, 403);
    await commit(host.token, contribution(listing, hostSpare, host).writes, 403);
    await commit(coHost.token, contribution(listing, small, coHost).writes, 403);
    await commit(entrant.token, [set(current(primary), { waitlist: [entrant.id] }, true)], 403);
  });

  await t.test("one transaction must update the parent, all copies, and the schedule", async () => {
    await commit(coHost.token, adding.writes, 403);
    await commit(coHost.token, [...adding.writes.slice(1), archived], 403);
    await commit(coHost.token, [adding.writes[0], ...adding.writes.slice(2), archived], 403);
    await commit(coHost.token, [...adding.writes.slice(0, -1), archived], 403);
    await commit(coHost.token, [
      ...adding.writes.slice(0, -1),
      set(schedule(listing.id), { campsiteIds: adding.next.campsiteIds, bookingStart: "different date" }, true),
      archived
    ], 403);
    await commit(coHost.token, [...adding.writes, archived]);
    await get(host.token, `${campsitePath(contributed)}/lottery/history_${prior.id}`);
    for (const id of adding.next.campsiteIds) {
      const { fields } = await get(host.token, current(id));
      assert.deepEqual(fields.campsiteIds, encode(adding.next.campsiteIds));
    }
  });

  await t.test("another owner can join and each contributor may withdraw their own campsite", async () => {
    const second = contribution(adding.next, contributed2, otherHost);
    await commit(otherHost.token, second.writes);
    await commit(coHost.token, [set(current(contributed), { numWinners: 3 }, true)], 403);
    await commit(host.token, second.next.campsiteIds.map(id => set(current(id), { numWinners: 3 }, true)));
    const withdrawal = contribution(second.next, contributed, coHost, false);
    const period = map({ start: "2027-07-10", end: "2027-07-11" });
    await commit(server, [set(schedule(listing.id), {
      campsitePeriods: map({ [contributed]: period, [contributed2]: period })
    }, true)]);
    const withdrawingWithPeriod = campsitePeriods => [
      ...withdrawal.writes.slice(0, -1),
      set(schedule(listing.id), { campsiteIds: withdrawal.next.campsiteIds, campsitePeriods }, true)
    ];
    const validWithdrawal = withdrawingWithPeriod(map({ [contributed2]: period }));
    await commit(otherHost.token, validWithdrawal, 403);
    await commit(coHost.token, withdrawal.writes, 403);
    await commit(coHost.token, withdrawingWithPeriod(map({})), 403);
    await commit(coHost.token, validWithdrawal);
    await get(host.token, current(contributed), 404);
    const { fields } = await get(host.token, schedule(listing.id));
    assert.deepEqual(fields.campsiteIds, encode([primary, secondary, contributed2]));
    assert.deepEqual(fields.campsitePeriods, map({ [contributed2]: period }));
    const afterCampsite = await get(host.token, campsitePath(contributed));
    assert.deepEqual(afterCampsite.fields.inLottery, encode(false));
  });

  await t.test("registration freezes contributions and the host cannot reopen the contribution window", async () => {
    await commit(host.token, [primary, secondary, contributed2]
      .map(id => set(current(id), { registrationStartAt: timestamp(-1) }, true)));
    await commit(host.token, [set(current(primary), { registrationStartAt: timestamp(1) }, true)], 403);
    const { fields } = await get(host.token, current(primary));
    assert.deepEqual(fields.coHostedCampsiteIds, encode([contributed2]));
    const closed = { ...listing, campsiteIds: [primary, secondary, contributed2], coHostedCampsiteIds: [contributed2] };
    await commit(coHost.token, contribution(closed, contributed, coHost).writes, 403);
    await commit(otherHost.token, contribution(closed, contributed2, otherHost, false).writes, 403);
    await commit(entrant.token, closed.campsiteIds
      .map(id => set(current(id), { waitlist: [entrant.id] }, true)));
    const entered = await get(host.token, current(contributed2));
    assert.deepEqual(entered.fields.waitlist, encode([entrant.id]));
  });

  await t.test("direct campsite deletion cannot orphan a copy, but profile cleanup can remove both", async () => {
    await commit(otherHost.token, [remove(campsitePath(contributed2))], 403);
    const campsiteIds = [primary, secondary];
    const cleanup = [
      ...campsiteIds.map(id => set(current(id), { campsiteIds, coHostedCampsiteIds: [] }, true)),
      set(schedule(listing.id), { campsiteIds, campsitePeriods: map({}) }, true),
      remove(campsitePath(contributed2)),
      remove(current(contributed2)),
      remove(`users/${otherHost.id}`)
    ];
    await commit(otherHost.token, cleanup);
    await get(host.token, campsitePath(contributed2), 404);
    await get(host.token, current(contributed2), 404);
    const { fields } = await get(host.token, current(primary));
    assert.deepEqual(fields.coHostedCampsiteIds, encode([]));
  });
});

test("the eight-site lottery limit keeps each contribution within Firestore rule access limits", async () => {
  const [host, coHost] = await Promise.all([signIn("campsite owner"), signIn("campsite owner")]);
  const suffix = randomUUID();
  const hostSites = Array.from({ length: 7 }, (_, index) => `host-${index}-${suffix}`);
  const contributed = `contributed-${suffix}`;
  const overflow = `overflow-${suffix}`;
  await commit(server, [...hostSites.map(id => campsite(id, host, true)), campsite(contributed, coHost), campsite(overflow, coHost)]);
  const listing = await createLottery(host, hostSites);
  const eighth = contribution(listing, contributed, coHost);
  await commit(coHost.token, eighth.writes);
  await commit(coHost.token, contribution(eighth.next, overflow, coHost).writes, 403);
  const withdrawal = contribution(eighth.next, contributed, coHost, false);
  await commit(coHost.token, withdrawal.writes);
  const previous = {
    id: `old-draw-${suffix}`, ownerId: coHost.id, createdById: coHost.id, campsiteOwnerId: coHost.id,
    campsiteIds: [overflow], waitlist: [], winners: [], drawn: true, isPrimary: true
  };
  await commit(server, [set(current(overflow), previous)]);
  await commit(coHost.token, [
    ...contribution(withdrawal.next, overflow, coHost).writes,
    set(`${campsitePath(overflow)}/lottery/history_${previous.id}`, { ...previous, isHistorical: true })
  ]);
});
