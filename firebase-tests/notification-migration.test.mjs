import assert from "node:assert/strict";
import { execFile } from "node:child_process";
import { randomBytes } from "node:crypto";
import { test } from "node:test";
import { fileURLToPath } from "node:url";
import { promisify } from "node:util";

const run = promisify(execFile);
const script = fileURLToPath(new URL("../scripts/migrate-notifications.mjs", import.meta.url));
const host = "127.0.0.1:8190";

function emulator() {
  const project = `demo-notice-migrate-${randomBytes(3).toString("hex")}`;
  const root = `projects/${project}/databases/(default)/documents`;
  const endpoint = `http://${host}/v1/${root}`;
  const headers = { Authorization: "Bearer owner", "Content-Type": "application/json" };

  async function get(path) {
    const encoded = path.split("/").map(encodeURIComponent).join("/");
    const response = await fetch(`${endpoint}/${encoded}`, { headers });
    if (response.status === 404) return null;
    assert.equal(response.status, 200);
    return response.json();
  }

  async function set(path, fields) {
    const response = await fetch(`${endpoint}:commit`, {
      method: "POST",
      headers,
      body: JSON.stringify({ writes: [{ update: { name: `${root}/${path}`, fields } }] })
    });
    assert.equal(response.status, 200, await response.text());
  }

  function migrate(...args) {
    return run(process.execPath, [script, "--project", project, ...args], {
      env: { ...process.env, FIRESTORE_EMULATOR_HOST: host },
      timeout: 60_000
    });
  }

  return { get, set, migrate };
}

test("notification migration preserves fields, refuses conflicts, and cleans only verified copies", async () => {
  const { get, set, migrate } = emulator();
  const shared = { read: { booleanValue: true }, userId: { stringValue: "recipient" } };
  const pendingFields = {
    campsiteName: { stringValue: "River campsite" },
    remainingEntrantIds: { arrayValue: { values: [{ stringValue: "recipient" }] } }
  };
  const records = [
    ["notifications/lottery result", "notifications/system/items/lottery result", {
      ...shared, type: { stringValue: "WIN" }, createdAt: { integerValue: "9007199254740993" },
      extra: { mapValue: { fields: { nullable: { nullValue: null } } } }
    }],
    ["lotteryDrawResults/pending", "notifications/system/pendingDraws/pending", pendingFields],
    ["waitlistNotifications/waitlist", "notifications/waitlist/items/waitlist", {
      ...shared, senderId: { stringValue: "owner" }, recipientName: { stringValue: "Recipient" },
      sentAt: { timestampValue: "2026-11-29T19:58:25.123456Z" }
    }],
    ["messageNotifications/message", "notifications/messages/items/message", {
      ...shared, reservationId: { stringValue: "reservation" },
      sentAt: { timestampValue: "2026-11-29T19:58:25Z" }
    }]
  ];
  for (const [source, , fields] of records) await set(source, fields);

  const dryRun = await migrate();
  assert.match(dryRun.stdout, /dry run/);
  assert.equal(await get("notifications/system"), null);
  for (const [, destination] of records) assert.equal(await get(destination), null);

  await migrate("--copy");
  const copies = [];
  for (const [source, destination] of records) {
    const original = await get(source);
    const copy = await get(destination);
    assert.deepEqual(copy?.fields, original?.fields, source);
    copies.push(copy);
  }
  assert.equal(copies[0].fields.createdAt.integerValue, "9007199254740993");

  await migrate("--copy");
  for (const [index, [, destination]] of records.entries()) {
    assert.equal((await get(destination)).updateTime, copies[index].updateTime);
  }

  const conflictPath = records[0][1];
  const conflict = { read: { booleanValue: false } };
  await set(conflictPath, conflict);
  await assert.rejects(migrate("--copy"), /contained different data/);
  assert.deepEqual((await get(conflictPath)).fields, conflict);
  await assert.rejects(migrate("--cleanup"), /No records were deleted/);
  for (const [source] of records) assert.ok(await get(source), source);

  await set(conflictPath, copies[0].fields);
  await migrate("--cleanup");
  for (const [index, [source, destination]] of records.entries()) {
    assert.equal(await get(source), null);
    assert.deepEqual((await get(destination)).fields, copies[index].fields);
  }
  for (const category of ["system", "waitlist", "messages"]) {
    assert.deepEqual((await get(`notifications/${category}`)).fields, { category: { stringValue: category } });
  }
});

test("migration refuses a legacy document that conflicts with a category name", async () => {
  const { get, set, migrate } = emulator();
  const legacy = { type: { stringValue: "WIN" }, userId: { stringValue: "recipient" } };
  await set("notifications/system", legacy);
  await assert.rejects(migrate("--copy"), /Category document notifications\/system already contains different data/);
  assert.deepEqual((await get("notifications/system")).fields, legacy);
  assert.equal(await get("notifications/waitlist"), null);
});
