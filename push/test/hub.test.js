import assert from "node:assert/strict";
import { generateKeyPairSync, verify } from "node:crypto";
import { beforeEach, test } from "node:test";

import { APNs } from "../src/apns.js";
import { Hub, NotFollowable } from "../src/hub.js";

const START = 1_800_000_000;
const { privateKey, publicKey } = generateKeyPairSync("ec", { namedCurve: "P-256" });

class Storage {
  records = new Map();
  alarm = null;
  async get(key) { return structuredClone(this.records.get(key)); }
  async put(key, value) { this.records.set(key, structuredClone(value)); }
  async delete(key) { this.records.delete(key); }
  async list({ prefix }) { return new Map([...this.records].filter(([key]) => key.startsWith(prefix)).sort()); }
  async getAlarm() { return this.alarm; }
  async setAlarm(time) { this.alarm = time; }
}

let now, storage, hub, match, headers, apnsAnswer, sent;
const calls = (method, path) => sent.filter((call) => call.method === method && call.url.includes(path));

beforeEach(() => {
  now = START;
  storage = new Storage();
  headers = {};
  sent = [];
  apnsAnswer = () => null;
  match = {
    id: 7, status: "live", starts_at: new Date(START * 1000).toISOString(),
    teams: [{ score: 0 }, { score: 0 }],
    games: [{ number: 1, map_name: "Haven", status: "in_progress", score: { team1: 1, team2: 0 } }],
  };
  const fetch = async (url, { method = "GET", headers: asked = {}, body } = {}) => {
    if (url.startsWith("https://api.test")) return Response.json({ data: { ...match } }, { headers });
    const call = { url, method, headers: asked, body: body && JSON.parse(body) };
    sent.push(call);
    const answer = apnsAnswer(call);
    if (answer) return answer;
    if (url.endsWith("/channels") && method === "POST") {
      return new Response(null, { status: 201, headers: { "apns-channel-id": `channel-${sent.length}` } });
    }
    return new Response(null, { status: method === "DELETE" ? 204 : 200 });
  };
  const key = privateKey.export({ type: "pkcs8", format: "pem" });
  const apns = new APNs({
    keys: { production: { key, keyID: "KEY" }, sandbox: { key, keyID: "TEST" } }, teamID: "TEAM", bundleID: "app",
    storage, fetch, now: () => now,
  });
  hub = new Hub({ storage, apns, apiHost: "https://api.test", fetch, now: () => now, log: () => {} });
});

const pass = async (seconds) => {
  now += seconds;
  await hub.run();
};

test("everyone who follows a match gets the same channel", async () => {
  const [a, b] = await Promise.all([hub.channel("production", 7), hub.channel("production", 7)]);
  assert.equal(a, b);
  assert.equal(await hub.channel("production", 7), a);
  assert.equal(calls("POST", "/channels").length, 1);
  assert.notEqual(await hub.channel("sandbox", 7), a);
  assert.match(calls("POST", "/channels")[1].url, /sandbox/);
});

test("signs with a token Apple can check, and keeps it", async () => {
  await hub.channel("production", 7);
  await pass(30);
  match.teams[0].score = 1;
  await pass(30);
  const tokens = new Set(sent.map((call) => call.headers.authorization));
  assert.equal(tokens.size, 1);
  const [header, claims, signature] = [...tokens][0].replace("bearer ", "").split(".");
  assert.deepEqual(JSON.parse(Buffer.from(header, "base64url")), { alg: "ES256", kid: "KEY" });
  assert.deepEqual(JSON.parse(Buffer.from(claims, "base64url")), { iss: "TEAM", iat: START });
  const key = { key: publicKey, dsaEncoding: "ieee-p1363" };
  assert.ok(verify("sha256", Buffer.from(`${header}.${claims}`), key, Buffer.from(signature, "base64url")));
});

test("sends only what changed, and a sign of life in between", async () => {
  await hub.channel("production", 7);
  await pass(30);
  assert.equal(calls("POST", "/broadcasts").length, 1, "how it stands, for whoever just joined");
  await pass(30);
  assert.equal(calls("POST", "/broadcasts").length, 1);

  match.games[0].score.team1 = 2;
  await pass(30);
  const update = calls("POST", "/broadcasts")[1];
  assert.equal(update.headers["apns-priority"], "10");
  assert.equal(update.body.aps.event, "update");
  assert.deepEqual(update.body.aps["content-state"].maps[0].score, [2, 0]);
  assert.equal(update.body.aps["stale-date"], now + 600);

  for (let i = 0; i < 10; i++) await pass(30);
  const all = calls("POST", "/broadcasts");
  assert.equal(all.length, 3);
  assert.equal(all[2].headers["apns-priority"], "5");

  await hub.channel("production", 7);
  await pass(30);
  assert.equal(calls("POST", "/broadcasts").length, 4, "someone joined");
});

test("a repeated older answer is no sign of life", async () => {
  await hub.channel("production", 7);
  headers = { "x-data-stale": "1" };
  for (let i = 0; i < 20; i++) await pass(30);
  assert.equal(calls("POST", "/broadcasts").length, 0);
});

test("ends with the final score, then cleans up", async () => {
  const channel = await hub.channel("production", 7);
  Object.assign(match, { status: "completed", teams: [{ score: 2 }, { score: 0 }] });
  await pass(30);
  const [end] = calls("POST", "/broadcasts");
  assert.equal(end.body.aps.event, "end");
  assert.deepEqual(end.body.aps["content-state"].series, [2, 0]);
  assert.equal(end.body.aps["dismissal-date"], now + 1800);
  await assert.rejects(hub.channel("production", 7), NotFollowable);

  await pass(3600);
  assert.equal(calls("POST", "/broadcasts").length, 1);
  await pass(8 * 3600);
  assert.equal(calls("DELETE", "/channels")[0].headers["apns-channel-id"], channel);
  assert.equal((await storage.list({ prefix: "match:" })).size, 0);
});

test("tries the final score again when Apple doesn't take it", async () => {
  await hub.channel("production", 7);
  match.status = "completed";
  apnsAnswer = (call) => call.url.includes("/broadcasts") && Response.json({ reason: "ServiceUnavailable" }, { status: 503 });
  await pass(30);
  apnsAnswer = () => null;
  await pass(30);
  assert.equal(calls("POST", "/broadcasts").length, 2);
  await assert.rejects(hub.channel("production", 7), NotFollowable);
});

test("makes a new channel once Apple has lost the old one", async () => {
  const channel = await hub.channel("production", 7);
  match.teams[0].score = 1;
  apnsAnswer = (call) => call.url.includes("/broadcasts") && Response.json({ reason: "ChannelNotRegistered" }, { status: 410 });
  await pass(30);
  apnsAnswer = () => null;
  assert.notEqual(await hub.channel("production", 7), channel);
});

test("one failing match doesn't hold up the others, and is tried again", async () => {
  await hub.channel("production", 7);
  await storage.put("match:production:8", { ...(await storage.get("match:production:7")), matchID: 8 });
  match.teams[0].score = 1;
  await pass(30);
  assert.equal(calls("POST", "/broadcasts").length, 1);
  assert.equal((await storage.get("match:production:8")).checkAt, now + 30);
  match.id = 8;
  await pass(30);
  assert.equal((await storage.get("match:production:8")).sentAt, now);
  assert.equal(calls("POST", "/broadcasts").length, 2);
  assert.equal(storage.alarm, (now + 30) * 1000);
});

test("doesn't open a channel for a match that can't be followed", async () => {
  match.status = "completed";
  await assert.rejects(hub.channel("production", 7), NotFollowable);
  assert.equal(sent.length, 0);
});

test("a follow during deletion waits for a new channel", async () => {
  const original = await hub.channel("production", 7);
  const started = Promise.withResolvers();
  const finish = Promise.withResolvers();
  hub.apns.deleteChannel = () => {
    started.resolve();
    return finish.promise;
  };
  const cleanup = pass(8 * 3600);
  await started.promise;
  const follow = hub.channel("production", 7);
  finish.resolve();
  await cleanup;
  const fresh = await follow;
  assert.notEqual(fresh, original);
  assert.equal((await storage.get("match:production:7")).channel, fresh);
});

test("concurrent sends share a single provider token", async () => {
  const tokens = await Promise.all(Array.from({ length: 10 }, () => hub.apns.token("production")));
  assert.equal(new Set(tokens).size, 1);
});

test("a stale initial snapshot is retryable and never opens a channel", async () => {
  headers["x-data-stale"] = "1";
  await assert.rejects(hub.channel("production", 7), /Stale match/);
  assert.equal(sent.length, 0);
  assert.equal(await storage.get("match:production:7"), undefined);
  delete headers["x-data-stale"];
  await hub.channel("production", 7);
  assert.equal(calls("POST", "/channels").length, 1);
});

test("retrying a follow repairs a failed alarm without creating a second channel", async () => {
  storage.setAlarm = async () => { throw new Error("alarm failed"); };
  await assert.rejects(hub.channel("production", 7), /alarm failed/);
  delete storage.setAlarm;
  await hub.channel("production", 7);
  assert.equal(storage.alarm, (now + 30) * 1000);
  assert.equal(calls("POST", "/channels").length, 1);
  await pass(30);
  assert.equal(calls("POST", "/broadcasts").length, 1);
});

test("a later alarm for another match does not delay a retried follow", async () => {
  await hub.channel("production", 7);
  storage.alarm = (now + 3600) * 1000;
  await hub.channel("production", 7);
  assert.equal(storage.alarm, (now + 30) * 1000);
});
