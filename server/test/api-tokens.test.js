import { test } from "node:test";
import assert from "node:assert/strict";
import { mkdtempSync, rmSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { createApp } from "../src.js";

const dates = { start: Date.UTC(2026, 11, 18, 12, 30), end: Date.UTC(2026, 11, 18, 21) };

async function harness(t, options = {}) {
  let app;
  let base;
  const start = async () => {
    app = createApp({ accounts: "local", dbPath: ":memory:", ...options });
    await new Promise((resolve) => app.server.listen(0, "127.0.0.1", resolve));
    base = `http://127.0.0.1:${app.server.address().port}/api/v1/`;
  };
  await start();
  t.after(() => app.close());
  const request = async (method, path, data, token) => {
    const res = await fetch(base + path, {
      method,
      headers: {
        "Content-Type": "application/json",
        ...(token ? { Authorization: `Bearer ${token}` } : {}),
      },
      body: data === undefined ? undefined : JSON.stringify(data),
    });
    return { status: res.status, body: await res.json() };
  };
  const register = async (email) => {
    const res = await request("POST", "register", { email, password: "test-password-123" });
    assert.equal(res.status, 200);
    return res.body.token;
  };
  return { request, register, restart: async () => { await app.close(); await start(); } };
}

test("API tokens support calendar CRUD, track lastUsed, survive restart, and revoke cleanly", async (t) => {
  const dir = mkdtempSync(join(tmpdir(), "lmnaide-tokens-"));
  t.after(() => rmSync(dir, { recursive: true, force: true }));
  const { request, register, restart } = await harness(t, { dbPath: join(dir, "db.sqlite") });
  const sessionToken = await register("owner@example.com");

  const empty = await request("GET", "tokens", undefined, sessionToken);
  assert.equal(empty.status, 200);
  assert.deepEqual(empty.body.tokens, []);

  const created = await request("POST", "tokens", { name: "  Calendar MCP  " }, sessionToken);
  assert.equal(created.status, 201);
  assert.equal(created.body.name, "Calendar MCP");
  assert.match(created.body.token, /^lmn_[A-Za-z0-9_-]{32,}$/);
  assert.equal(created.body.lastUsed, null);
  const apiToken = created.body.token;

  // Listing never returns the raw token or hash.
  const listed = await request("GET", "tokens", undefined, sessionToken);
  assert.equal(listed.status, 200);
  assert.equal(listed.body.tokens.length, 1);
  assert.equal(listed.body.tokens[0].id, created.body.id);
  assert.equal(listed.body.tokens[0].name, "Calendar MCP");
  assert.equal(listed.body.tokens[0].token, undefined);
  assert.equal(listed.body.tokens[0].tokenHash, undefined);
  assert.equal(listed.body.tokens[0].lastUsed, null);

  // Use the API token to create a calendar, create an event, sync, and read history.
  const cal = await request("POST", "calendars", { name: "Work", id: "work" }, apiToken);
  assert.equal(cal.status, 201);
  const ev = await request(
    "POST",
    "events",
    { calendarId: "work", title: "Produce", importance: "HIGH", reminders: [30], ...dates },
    apiToken,
  );
  assert.equal(ev.status, 201);
  assert.equal(ev.body.data.createdProgrammatically, true);
  assert.equal(ev.body.data.importance, "HIGH");
  const sync = await request("POST", "sync", { cursor: 0, changes: [] }, apiToken);
  assert.equal(sync.status, 200);
  const hist = await request("GET", "history", undefined, apiToken);
  assert.equal(hist.status, 200);

  // lastUsed is populated after API token use and survives restart.
  await restart();
  const afterRestart = await request("GET", "tokens", undefined, sessionToken);
  assert.equal(afterRestart.status, 200);
  assert.equal(typeof afterRestart.body.tokens[0].lastUsed, "number");
  const eventsAfterRestart = await request("GET", "events", undefined, apiToken);
  assert.equal(eventsAfterRestart.status, 200);
  assert.equal(eventsAfterRestart.body.records.length, 1);

  // Revoking immediately invalidates the API token without logging out the session.
  const revoked = await request("DELETE", `tokens/${encodeURIComponent(created.body.id)}`, undefined, sessionToken);
  assert.equal(revoked.status, 200);
  assert.equal(revoked.body.ok, true);
  const rejected = await request("GET", "events", undefined, apiToken);
  assert.equal(rejected.status, 401);
  const stillSignedIn = await request("GET", "tokens", undefined, sessionToken);
  assert.equal(stillSignedIn.status, 200);
  assert.deepEqual(stillSignedIn.body.tokens, []);
});

test("API tokens are scoped to calendar data and cannot manage tokens or account settings", async (t) => {
  const { request, register } = await harness(t);
  const sessionToken = await register("scoped@example.com");
  const created = await request("POST", "tokens", { name: "Agent" }, sessionToken);
  const apiToken = created.body.token;

  for (const [method, path, body] of [
    ["GET", "tokens", undefined],
    ["POST", "tokens", { name: "Escalated" }],
    ["DELETE", `tokens/${created.body.id}`, undefined],
    ["POST", "public", { action: "status" }],
    ["POST", "share", { eventId: "x", action: "status" }],
    ["GET", "profile", undefined],
    ["POST", "profile", { username: "hacked" }],
    ["POST", "logout", undefined],
  ]) {
    const res = await request(method, path, body, apiToken);
    assert.equal(res.status, 403, `${method} ${path} should be 403 for API tokens`);
  }
});

test("API tokens are account-isolated and validate names, methods, and missing IDs", async (t) => {
  const { request, register } = await harness(t);
  const alice = await register("alice@example.com");
  const bob = await register("bob@example.com");

  const created = await request("POST", "tokens", { name: "Alice MCP" }, alice);
  assert.equal(created.status, 201);

  // Bob cannot list or revoke Alice's token.
  const bobList = await request("GET", "tokens", undefined, bob);
  assert.equal(bobList.status, 200);
  assert.deepEqual(bobList.body.tokens, []);
  const bobDelete = await request("DELETE", `tokens/${created.body.id}`, undefined, bob);
  assert.equal(bobDelete.status, 404);

  // Validation and method checks.
  assert.equal((await request("POST", "tokens", { name: "   " }, alice)).status, 400);
  assert.equal((await request("POST", "tokens", { name: "x".repeat(101) }, alice)).status, 400);
  assert.equal((await request("GET", `tokens/${created.body.id}`, undefined, alice)).status, 405);
  assert.equal((await request("DELETE", "tokens", undefined, alice)).status, 405);
  assert.equal((await request("DELETE", "tokens/nonexistent", undefined, alice)).status, 404);
});
