import { test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { scrypt as scryptCallback, randomBytes } from "node:crypto";
import { promisify } from "node:util";
import { createApp } from "../src.js";

const scrypt = promisify(scryptCallback);

test("Caddyfile prefers hybrid post-quantum X25519MLKEM768 key exchange", () => {
  const caddyfile = readFileSync(new URL("../Caddyfile", import.meta.url), "utf8");
  assert.match(caddyfile, /\bcurves\s+x25519mlkem768\b/);
});

test("local passwords use 256-bit salts and keep legacy 128-bit salts readable", async (t) => {
  const app = createApp({ accounts: "local", dbPath: ":memory:" });
  await new Promise((resolve) => app.server.listen(0, "127.0.0.1", resolve));
  t.after(() => app.close());
  const base = `http://127.0.0.1:${app.server.address().port}/api/v1/`;

  const reg = await fetch(base + "register", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: "pq@example.com", password: "a-long-post-quantum-password" }),
  });
  assert.equal(reg.status, 200);

  const stored = app.db.prepare("SELECT password FROM users WHERE email=?").get("pq@example.com").password;
  const [salt, key] = stored.split(":");
  assert.equal(salt.length, 64, "new accounts should store a 32-byte (256-bit) hex salt");
  assert.equal(key.length, 128, "scrypt derived key should be 64 bytes (512-bit) hex");

  const login = await fetch(base + "login", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: "pq@example.com", password: "a-long-post-quantum-password" }),
  });
  assert.equal(login.status, 200);

  // Legacy 16-byte (32-hex-char) salt remains valid for existing users.
  const legacySalt = randomBytes(16).toString("hex");
  const legacyKey = (await scrypt("legacy-password-123", legacySalt, 64)).toString("hex");
  app.db.prepare("INSERT INTO users(id,email,password) VALUES(?,?,?)").run(
    "legacy-user",
    "legacy@example.com",
    `${legacySalt}:${legacyKey}`,
  );
  const legacyLogin = await fetch(base + "login", {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ email: "legacy@example.com", password: "legacy-password-123" }),
  });
  assert.equal(legacyLogin.status, 200);
});
