import { isDeepStrictEqual, parseArgs } from "node:util";

const categories = ["system", "waitlist", "messages"];
const collections = [
  ["notifications", "notifications/system/items"],
  ["lotteryDrawResults", "notifications/system/pendingDraws"],
  ["waitlistNotifications", "notifications/waitlist/items"],
  ["messageNotifications", "notifications/messages/items"]
];

const help = `Usage: node scripts/migrate-notifications.mjs --project PROJECT [--copy | --cleanup]

The default is a dry run. Use --copy to create category documents and copy records.
Pause legacy writers and new clients during the copy and cleanup so pending draws
are processed once. Use --cleanup after verifying the copies. It deletes legacy
documents only when their destination still has the same Firestore fields.

Use FIRESTORE_EMULATOR_HOST=127.0.0.1:8190 for a demo emulator project. For a live
project, set GOOGLE_OAUTH_ACCESS_TOKEN to an OAuth access token with Firestore IAM access.`;

class FirestoreError extends Error {
  constructor(status, code, message) {
    super(`${status} ${code || ""}: ${message}`);
    this.status = status;
  }
}

function firestore(project, env) {
  const emulator = env.FIRESTORE_EMULATOR_HOST;
  if (emulator && (!/^127\.0\.0\.1:\d{1,5}$/.test(emulator) || !project.startsWith("demo-"))) {
    throw new Error("Use a loopback emulator address and a demo project ID.");
  }
  const token = emulator ? "owner" : env.GOOGLE_OAUTH_ACCESS_TOKEN?.trim();
  if (!token) throw new Error("GOOGLE_OAUTH_ACCESS_TOKEN is required for a live project.");
  const endpoint = emulator ? `http://${emulator}` : "https://firestore.googleapis.com";
  const root = `projects/${project}/databases/(default)/documents`;
  const resource = path => `${root}/${path}`;

  async function request(path, { body, allowMissing = false } = {}) {
    const response = await fetch(`${endpoint}/v1/${root}${path}`, {
      method: body === undefined ? "GET" : "POST",
      headers: { Authorization: `Bearer ${token}`, "Content-Type": "application/json" },
      body: body === undefined ? undefined : JSON.stringify(body),
      signal: AbortSignal.timeout(30_000)
    });
    if (allowMissing && response.status === 404) return null;
    const result = await response.json();
    if (!response.ok) throw new FirestoreError(response.status, result.error?.status, result.error?.message || path);
    return result;
  }

  const encodePath = path => path.split("/").map(encodeURIComponent).join("/");

  async function get(path) {
    return request(`/${encodePath(path)}`, { allowMissing: true });
  }

  async function list(collection) {
    const documents = [];
    let pageToken;
    do {
      const query = new URLSearchParams({ pageSize: "200" });
      if (pageToken) query.set("pageToken", pageToken);
      const page = await request(`/${encodePath(collection)}?${query}`);
      documents.push(...(page.documents ?? []));
      pageToken = page.nextPageToken;
    } while (pageToken);
    return documents;
  }

  async function commit(writes, transaction) {
    return request(":commit", { body: { writes, ...(transaction ? { transaction } : {}) } });
  }

  async function inTransaction(paths, decide) {
    for (let attempt = 0; ; attempt++) {
      const { transaction } = await request(":beginTransaction", { body: { options: { readWrite: {} } } });
      try {
        const names = paths.map(resource);
        const rows = await request(":batchGet", { body: { documents: names, transaction } });
        const documents = new Map(rows.map(row => [row.found?.name ?? row.missing, row.found ?? null]));
        if (names.some(name => !documents.has(name))) throw new Error("Firestore returned an incomplete transaction read.");
        const { status, writes } = decide(...names.map(name => documents.get(name)));
        if (writes?.length) await commit(writes, transaction);
        else await request(":rollback", { body: { transaction } });
        return status;
      } catch (error) {
        // Firestore may already have ended the transaction after a rejected or completed commit.
        await request(":rollback", { body: { transaction } }).catch(() => {});
        if (attempt >= 2 || !(error instanceof FirestoreError) || ![409, 412].includes(error.status)) throw error;
      }
    }
  }

  return { get, list, resource, commit, inTransaction };
}

function groupFields(category) {
  return { category: { stringValue: category } };
}

function fields(document) {
  return document.fields ?? {};
}

async function verifyGroups(db) {
  const missing = [];
  for (const category of categories) {
    const path = `notifications/${category}`;
    const existing = await db.get(path);
    if (!existing) missing.push(category);
    else if (!isDeepStrictEqual(fields(existing), groupFields(category))) {
      throw new Error(`Category document ${path} already contains different data. Resolve the conflict before migrating.`);
    }
  }
  return missing;
}

function compare(source, destination) {
  if (!source) return "sourceMissing";
  if (!destination) return "needsCopy";
  return isDeepStrictEqual(fields(source), fields(destination)) ? "identical" : "conflicts";
}

async function main() {
  const { values } = parseArgs({ options: { project: { type: "string" }, copy: { type: "boolean" }, cleanup: { type: "boolean" }, help: { type: "boolean" } } });
  if (values.help) {
    console.log(help);
    return;
  }
  if (!/^[a-z][a-z0-9-]*[a-z0-9]$/.test(values.project ?? "") || (values.copy && values.cleanup)) {
    throw new Error(help);
  }
  const db = firestore(values.project, process.env);
  const mode = values.copy ? "copy" : values.cleanup ? "cleanup" : "dry run";
  console.log(`Notification migration ${mode} for ${values.project}`);
  const missingGroups = await verifyGroups(db);
  if (values.cleanup && missingGroups.length) throw new Error("Create and verify the destination categories with --copy first.");

  // Collect the legacy paths before any delete so changing the collection cannot affect paging.
  const pairs = [];
  for (const [legacy, target] of collections) {
    for (const source of await db.list(legacy)) {
      const id = source.name.split("/").at(-1);
      if (legacy === "notifications" && categories.includes(id)) continue;
      pairs.push({ legacy, source, destination: `${target}/${id}`, sourcePath: `${legacy}/${id}` });
    }
  }

  const counts = Object.fromEntries(collections.map(([legacy]) => [legacy, {
    needsCopy: 0, identical: 0, copied: 0, deleted: 0, sourceMissing: 0, conflicts: 0
  }]));
  if (!values.copy) {
    for (const { source, destination, legacy } of pairs) counts[legacy][compare(source, await db.get(destination))]++;
    if (values.cleanup && Object.values(counts).some(count => count.needsCopy || count.conflicts)) {
      console.table(counts);
      throw new Error("Cleanup requires an identical destination for every legacy record. No records were deleted.");
    }
  } else if (missingGroups.length) {
    await db.commit(missingGroups.map(category => ({
      update: { name: db.resource(`notifications/${category}`), fields: groupFields(category) },
      currentDocument: { exists: false }
    })));
  }

  if (values.copy || values.cleanup) {
    for (const { sourcePath, destination, legacy } of pairs) {
      const status = await db.inTransaction([sourcePath, destination], (source, target) => {
        const state = compare(source, target);
        if (values.copy && state === "needsCopy") {
          return { status: "copied", writes: [{
            update: { name: db.resource(destination), fields: fields(source) },
            currentDocument: { exists: false }
          }] };
        }
        if (values.cleanup && state === "identical") {
          return { status: "deleted", writes: [{ delete: source.name, currentDocument: { updateTime: source.updateTime } }] };
        }
        return { status: state };
      });
      counts[legacy][status]++;
    }
  }
  console.table(counts);
  if (Object.values(counts).some(count => count.conflicts || (values.cleanup && count.needsCopy))) {
    throw new Error("Some records had no matching destination or contained different data. Those records were left untouched.");
  }
}

main().catch(error => {
  console.error(error.message);
  process.exitCode = 1;
});
