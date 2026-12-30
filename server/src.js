import { createServer } from "node:http";
import { DatabaseSync } from "node:sqlite";
import { BlockList, isIP } from "node:net";
import {
  randomBytes,
  randomUUID,
  scrypt as scryptCallback,
  timingSafeEqual,
  createHash,
} from "node:crypto";
import { promisify } from "node:util";
import { mkdirSync, readFileSync } from "node:fs";
import { dirname, join, resolve, sep, extname } from "node:path";
import { fileURLToPath } from "node:url";
import { toICalendar, toICalendarFeed } from "./public/calendar-export.js";
import { createOidcClient, oidcConfig, randomToken, s256 } from "./oidc.js";
import { createMcpHandler, initMcpSchema } from "./mcp.js";
const scrypt = promisify(scryptCallback);
const hash = (value) => createHash("sha256").update(value).digest("hex");
const MIN_EVENT_TIME = Date.UTC(1900, 0, 1);
const MAX_EVENT_TIME = Date.UTC(2201, 0, 1) - 1;
const MIN_EVENT_DAY = MIN_EVENT_TIME / 86400000;
const MAX_EVENT_DAY = Date.UTC(2201, 0, 1) / 86400000 - 1;
const fail = (status, message) => {
  throw Object.assign(new Error(message), { status });
};
function trustedProxyList(value) {
  const list = new BlockList();
  const entries = Array.isArray(value)
    ? value
    : String(value).split(",");
  for (const entry of entries.map((item) => String(item).trim()).filter(Boolean)) {
    const slash = entry.lastIndexOf("/");
    const address = slash < 0 ? entry : entry.slice(0, slash);
    const type = isIP(address);
    if (!type) throw new Error(`Invalid TRUSTED_PROXIES entry: ${entry}`);
    if (slash < 0) list.addAddress(address, type === 4 ? "ipv4" : "ipv6");
    else {
      const prefix = Number(entry.slice(slash + 1));
      if (
        !Number.isInteger(prefix) ||
        prefix < 0 ||
        prefix > (type === 4 ? 32 : 128)
      )
        throw new Error(`Invalid TRUSTED_PROXIES entry: ${entry}`);
      list.addSubnet(address, prefix, type === 4 ? "ipv4" : "ipv6");
    }
  }
  return list;
}
function normalizeIp(value) {
  const address = String(value || "").trim().replace(/^\[|\]$/g, "");
  const mapped = address.match(/^::ffff:(\d{1,3}(?:\.\d{1,3}){3})$/i);
  return mapped ? mapped[1] : address;
}
function clientIp(req, trustedProxies) {
  const peer = normalizeIp(req.socket.remoteAddress);
  const peerType = isIP(peer);
  if (!peerType || !trustedProxies.check(peer, peerType === 4 ? "ipv4" : "ipv6"))
    return peer || "unknown";
  const forwarded = req.headers["x-forwarded-for"];
  const candidate = Array.isArray(forwarded) ? forwarded[0] : forwarded;
  const address = String(candidate || "").split(",")[0]?.trim();
  return isIP(address) ? normalizeIp(address) : peer || "unknown";
}
// Rate-limit bucket for untrusted input: IPv4 addresses (and unknown
// strings) are used whole, while IPv6 sources collapse to their /64 prefix.
// A delegated prefix would otherwise gain 2^64 distinct buckets and rotate
// its interface ID to evade per-IP limits.
export function ipBucketKey(value) {
  if (isIP(value) !== 6) return value;
  const halves = value.split("%")[0].split("::");
  if (halves.length > 2) return value;
  const left = halves[0] ? halves[0].split(":") : [];
  const right = halves.length === 2 && halves[1] ? halves[1].split(":") : [];
  if (halves.length === 2 ? left.length + right.length > 7 : left.length !== 8)
    return value;
  const groups = [
    ...left,
    ...Array(8 - left.length - right.length).fill("0"),
    ...right,
  ];
  if (groups.every((group) => /^[0-9a-f]{1,4}$/i.test(group)))
    return (
      "v6/" + groups.slice(0, 4).map((g) => parseInt(g, 16)).join(":")
    );
  return value;
}
// STORAGE_QUOTA_BYTES, when present, must parse as a non-negative byte
// count; 0 lifts the quota entirely.
function quotaFromEnv() {
  const raw = process.env.STORAGE_QUOTA_BYTES;
  if (raw == null || raw.trim() === "") return 256 * 1024 * 1024;
  const value = Number(raw);
  return Number.isFinite(value) && value >= 0 ? value : 256 * 1024 * 1024;
}
function validateUsername(value) {
  if (value === null || value === "") return null;
  if (typeof value !== "string") fail(400, "Invalid username.");
  const username = value.trim();
  if (!/^[A-Za-z0-9_]{3,30}$/.test(username))
    fail(400, "Use 3–30 letters, numbers or underscores for your username.");
  return username;
}
const enums = {
  importance: ["LOW", "MEDIUM", "HIGH"],
  recurrence: ["NONE", "DAILY", "WEEKDAYS", "WEEKLY", "MONTHLY", "YEARLY"],
  kind: ["EVENT", "TASK"],
};
const validReminders = (value) =>
  Array.isArray(value) &&
  value.length <= 100 &&
  value.every((minutes) => Number.isSafeInteger(minutes) && minutes >= 0 && minutes <= 525600);
function validate(change) {
  if (
    !change ||
    !["calendar", "event", "taskList"].includes(change.kind) ||
    typeof change.id !== "string" ||
    change.id.length > 200 ||
    !change.id ||
    !Number.isSafeInteger(change.baseVersion) ||
    change.baseVersion < 0 ||
    typeof change.deleted !== "boolean"
  )
    fail(400, "Invalid change");
  if (change.deleted) return null;
  const d = change.data;
  if (!d || typeof d !== "object" || Array.isArray(d))
    fail(400, "Missing record");
  const text = (key, max, required = false) => {
    if (
      typeof d[key] !== "string" ||
      d[key].length > max ||
      (required && !d[key].trim())
    )
      fail(400, `Invalid ${key}`);
  };
  const int = (key) => {
    if (!Number.isSafeInteger(d[key])) fail(400, `Invalid ${key}`);
  };
  if (change.kind === "calendar") {
    text("name", 200, true);
    text("keywords", 2000);
    int("color");
    if (d.color < -2147483648 || d.color > 2147483647)
      fail(400, "Invalid color");
    if (typeof d.visible !== "boolean") fail(400, "Invalid visibility");
    if (d.publicDetails !== undefined && typeof d.publicDetails !== "boolean")
      fail(400, "Invalid publicDetails");
    if (
      d.defaultImportance != null &&
      !enums.importance.includes(d.defaultImportance)
    )
      fail(400, "Invalid importance");
    if (d.defaultReminders !== undefined && !validReminders(d.defaultReminders))
      fail(400, "Invalid defaultReminders");
    return {
      name: d.name,
      color: d.color,
      visible: d.visible,
      keywords: d.keywords,
      defaultImportance: d.defaultImportance ?? null,
      // Omit false to preserve legacy operation fingerprints and identical seed records.
      ...(d.publicDetails === true ? { publicDetails: true } : {}),
      // Omitted means new events follow each device's default notification.
      ...(d.defaultReminders !== undefined ? { defaultReminders: d.defaultReminders } : {}),
    };
  }
  if (change.kind === "taskList") {
    text("name", 200, true);
    if (d.sortOrder !== undefined) int("sortOrder");
    const sortOrder = d.sortOrder ?? 0;
    if (sortOrder < 0 || sortOrder > 100000) fail(400, "Invalid sortOrder");
    return { name: d.name, sortOrder };
  }
  text("title", 1000);
  text("description", 20000);
  text("location", 2000);
  text("calendarId", 200, true);
  int("start");
  int("end");
  if (
    d.start < MIN_EVENT_TIME ||
    d.start > MAX_EVENT_TIME ||
    d.end < MIN_EVENT_TIME ||
    d.end > MAX_EVENT_TIME ||
    d.end < d.start ||
    typeof d.allDay !== "boolean"
  )
    fail(400, "Invalid event dates");
  for (const key of ["importance", "recurrence", "kind"])
    if (
      !(key === "importance" && d[key] == null) &&
      !enums[key].includes(d[key])
    )
      fail(400, `Invalid ${key}`);
  if (
    d.color != null &&
    (!Number.isInteger(d.color) || d.color < -2147483648 || d.color > 2147483647)
  )
    fail(400, "Invalid color");
  if (
    d.recurrenceUntil != null &&
    (!Number.isSafeInteger(d.recurrenceUntil) ||
      d.recurrenceUntil < MIN_EVENT_DAY ||
      d.recurrenceUntil > MAX_EVENT_DAY)
  )
    fail(400, "Invalid recurrenceUntil");
  for (const key of ["exceptions", "completions"])
    if (
      !Array.isArray(d[key]) ||
      d[key].length > 10000 ||
      !d[key].every(
        (day) =>
          Number.isSafeInteger(day) && day >= MIN_EVENT_DAY && day <= MAX_EVENT_DAY,
      )
    )
      fail(400, `Invalid ${key}`);
  if (!validReminders(d.reminders)) fail(400, "Invalid reminders");
  if (
    d.taskListId != null &&
    (typeof d.taskListId !== "string" ||
      d.taskListId.length === 0 ||
      d.taskListId.length > 200)
  )
    fail(400, "Invalid taskListId");
  // Device-specific contact lookup URIs never leave the device.
  const record = Object.fromEntries(
    [
      "calendarId",
      "title",
      "description",
      "location",
      "start",
      "end",
      "allDay",
      "color",
      "recurrence",
      "recurrenceUntil",
      "exceptions",
      "reminders",
      "kind",
      "completions",
      "importance",
    ].map((k) => [k, d[k] ?? null]),
  );
  record.taskListId = d.kind === "TASK" ? (d.taskListId ?? null) : null;
  return record;
}
export function resolvePublicUrl({ publicUrl = "", domain = "" } = {}) {
  if (!publicUrl && domain) {
    // A single DNS hostname also keeps the Caddy site address unambiguous.
    if (
      domain.length > 253 ||
      /[^a-z0-9.-]/i.test(domain) ||
      !domain.split(".").every((label) =>
        /^[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?$/i.test(label),
      )
    )
      throw new Error(
        "CALENDAR_DOMAIN must be a single DNS hostname, such as calendar.domain.com (no scheme, port or path)",
      );
    publicUrl = `https://${domain}`;
  }
  if (publicUrl) {
    const url = new URL(publicUrl);
    if (
      !["http:", "https:"].includes(url.protocol) ||
      url.username ||
      url.password
    )
      throw new Error(
        "PUBLIC_URL must be an HTTP(S) server address without credentials",
      );
    publicUrl = url.origin;
  }
  return publicUrl;
}
export function createApp({
  dbPath = process.env.DB_PATH || "./data/calendar.sqlite",
  allowRegistration = process.env.ALLOW_REGISTRATION !== "false",
  publicUrl = process.env.PUBLIC_URL || "",
  domain = process.env.CALENDAR_DOMAIN || "",
  trustedProxies = process.env.TRUSTED_PROXIES || "127.0.0.1,::1",
  // Per-account ceiling over records + operation journal, in bytes. When
  // the quota is reached only deletion batches of live records are
  // accepted, so a full account can still free space. 0 lifts the quota.
  quotaBytes = quotaFromEnv(),
  // "oidc", the default, adds "Sign in with <OIDC_NAME>" through an
  // OpenID Connect issuer, CrystlCloud Accounts unless OIDC_ISSUER says
  // otherwise. New accounts then come only from the issuer. "local" keeps
  // lmnaide's own email and password accounts and nothing else.
  accounts = process.env.ACCOUNTS || "oidc",
  oidcIssuer = process.env.OIDC_ISSUER || "",
  oidcClientId = process.env.OIDC_CLIENT_ID || "",
  oidcClientSecret = process.env.OIDC_CLIENT_SECRET || "",
  oidcName = process.env.OIDC_NAME || "",
  oidcAccountUrl = process.env.OIDC_ACCOUNT_URL || "",
  passwordLogin = process.env.PASSWORD_LOGIN !== "false",
} = {}) {
  publicUrl = resolvePublicUrl({ publicUrl, domain });
  const oidc = oidcConfig({
    accounts, issuer: oidcIssuer, clientId: oidcClientId,
    clientSecret: oidcClientSecret, name: oidcName, accountUrl: oidcAccountUrl, publicUrl,
  });
  if (!oidc && !passwordLogin)
    throw new Error("PASSWORD_LOGIN=false needs ACCOUNTS=oidc, or nobody could sign in");
  const oidcClient = oidc && createOidcClient(oidc);
  const passwordRegistration = !oidc && allowRegistration;
  const trustedProxyNets = trustedProxyList(trustedProxies);
  if (dbPath !== ":memory:") mkdirSync(dirname(dbPath), { recursive: true });
  const db = new DatabaseSync(dbPath);
  db.exec(`PRAGMA journal_mode=WAL; PRAGMA foreign_keys=ON; PRAGMA busy_timeout=5000;
    CREATE TABLE IF NOT EXISTS users(id TEXT PRIMARY KEY,email TEXT UNIQUE NOT NULL,password TEXT NOT NULL);
    CREATE TABLE IF NOT EXISTS sessions(token TEXT PRIMARY KEY,userId TEXT NOT NULL REFERENCES users(id),expires INTEGER NOT NULL);
    CREATE TABLE IF NOT EXISTS api_tokens(id TEXT PRIMARY KEY,userId TEXT NOT NULL REFERENCES users(id),name TEXT NOT NULL,tokenHash TEXT UNIQUE NOT NULL,created INTEGER NOT NULL,lastUsed INTEGER);
    CREATE INDEX IF NOT EXISTS api_tokens_user ON api_tokens(userId,created DESC);
    CREATE TABLE IF NOT EXISTS records(userId TEXT NOT NULL REFERENCES users(id),kind TEXT NOT NULL,id TEXT NOT NULL,version INTEGER NOT NULL,deleted INTEGER NOT NULL,data TEXT,PRIMARY KEY(userId,kind,id));
    CREATE INDEX IF NOT EXISTS record_changes ON records(userId,version);
    CREATE TABLE IF NOT EXISTS history(id TEXT PRIMARY KEY,userId TEXT NOT NULL,kind TEXT NOT NULL,recordId TEXT NOT NULL,data TEXT,deleted INTEGER NOT NULL,created INTEGER NOT NULL,reason TEXT NOT NULL);
    CREATE INDEX IF NOT EXISTS history_user_created ON history(userId,created DESC);
    CREATE TABLE IF NOT EXISTS operations(userId TEXT NOT NULL,operationId TEXT NOT NULL,fingerprint TEXT NOT NULL,PRIMARY KEY(userId,operationId));
    CREATE TABLE IF NOT EXISTS shares(userId TEXT NOT NULL REFERENCES users(id),eventId TEXT NOT NULL,token TEXT UNIQUE NOT NULL,PRIMARY KEY(userId,eventId));
    CREATE TABLE IF NOT EXISTS public_calendars(userId TEXT PRIMARY KEY REFERENCES users(id),token TEXT UNIQUE NOT NULL);
    CREATE TRIGGER IF NOT EXISTS revoke_inserted_tombstones AFTER INSERT ON records WHEN NEW.kind='event' AND NEW.deleted=1 BEGIN
      DELETE FROM shares WHERE userId=NEW.userId AND eventId=NEW.id;
    END;
    CREATE TRIGGER IF NOT EXISTS revoke_deleted_shares AFTER UPDATE OF deleted ON records WHEN NEW.kind='event' AND NEW.deleted=1 BEGIN
      DELETE FROM shares WHERE userId=NEW.userId AND eventId=NEW.id;
    END;
    CREATE TABLE IF NOT EXISTS profiles(userId TEXT PRIMARY KEY REFERENCES users(id),photo TEXT);
    CREATE TABLE IF NOT EXISTS event_origins(userId TEXT NOT NULL REFERENCES users(id),eventId TEXT NOT NULL,PRIMARY KEY(userId,eventId));
    CREATE TABLE IF NOT EXISTS identities(issuer TEXT NOT NULL,subject TEXT NOT NULL,userId TEXT NOT NULL REFERENCES users(id),created INTEGER NOT NULL,PRIMARY KEY(issuer,subject),UNIQUE(issuer,userId));
    CREATE TABLE IF NOT EXISTS counter(id INTEGER PRIMARY KEY CHECK(id=1),value INTEGER NOT NULL);
    INSERT OR IGNORE INTO counter VALUES(1,0);`);
  if (!db.prepare("PRAGMA table_info(users)").all().some((c) => c.name === "username"))
    db.exec("ALTER TABLE users ADD COLUMN username TEXT COLLATE NOCASE");
  db.exec("CREATE UNIQUE INDEX IF NOT EXISTS user_username ON users(username COLLATE NOCASE)");
  // The display name from a connected OIDC account. Username stays lmnaide's own.
  if (!db.prepare("PRAGMA table_info(profiles)").all().some((c) => c.name === "name"))
    db.exec("ALTER TABLE profiles ADD COLUMN name TEXT");
  // Refresh token, last picture URL and last profile sync for each linked
  // account. The refresh token only works with OIDC_CLIENT_SECRET.
  const identityColumns = db.prepare("PRAGMA table_info(identities)").all().map((c) => c.name);
  for (const [column, type] of [["refreshToken", "TEXT"], ["picture", "TEXT"], ["synced", "INTEGER"]])
    if (!identityColumns.includes(column)) db.exec(`ALTER TABLE identities ADD COLUMN ${column} ${type}`);
  if (
    !db
      .prepare("PRAGMA table_info(operations)")
      .all()
      .some((c) => c.name === "created")
  ) {
    db.exec("ALTER TABLE operations ADD COLUMN created INTEGER");
    // Legacy journal rows get the full 90-day grace window from the
    // upgrade, so an idempotent offline retry never loses its record.
    db.prepare("UPDATE operations SET created=?").run(Date.now());
  }
  // Sign-in prunes by created-timestamp; index the columns so that sweep
  // stays off full table scans.
  db.exec(`CREATE INDEX IF NOT EXISTS operations_created ON operations(created);
    CREATE INDEX IF NOT EXISTS history_created ON history(created);`);
  initMcpSchema(db);
  const limits = new Map();
  // Sliding one-minute buckets used for authentication and sync rate limits.
  // Entries expire from the map on a sweep that runs once the map grows past
  // its hard cap; still-live entries are then evicted oldest-first so a
  // flood of distinct keys cannot grow memory without bound.
  const takeLimit = (key, maximum) => {
    const now = Date.now();
    if (limits.size > 20000) {
      for (const [name, value] of limits)
        if (value.until < now) limits.delete(name);
      while (limits.size > 20000) {
        const oldest = limits.keys().next().value;
        if (oldest === undefined) break;
        limits.delete(oldest);
      }
    }
    const limit = limits.get(key) || { count: 0, until: now + 60000 };
    if (limit.until < now) {
      limit.count = 0;
      limit.until = now + 60000;
    }
    limits.set(key, limit);
    if (++limit.count > maximum)
      fail(429, "Too many attempts. Try again in a minute.");
  };
  // Account lockout rejects requests up front but counts failures only, so
  // password guesses do not deny service to the account's real owner.
  const accountBlock = (key, maximum) => {
    const limit = limits.get(key);
    if (limit && limit.until >= Date.now() && limit.count >= maximum)
      fail(429, "Too many attempts. Try again in a minute.");
  };
  // One fingerprint definition shared by the quota pre-check and the sync
  // apply loop, so a change's charged and replayed identities cannot drift.
  // A grouped change hashes the named fields; a no-group change hashes its
  // whole serialized object, keeping the fingerprint that retries were
  // stored under before grouping existed.
  const changeFingerprint = (c) => c.group
    ? hash(JSON.stringify({
        kind: c.kind,
        id: c.id,
        baseVersion: c.baseVersion,
        deleted: c.deleted,
        data: c.data,
        operationId: c.operationId,
        group: c.group,
      }))
    : hash(JSON.stringify(c));
  const encode = (row) => ({
    kind: row.kind,
    id: row.id,
    version: row.version,
    deleted: !!row.deleted,
    data: row.data ? {
      ...JSON.parse(row.data),
      ...(row.kind === "event" && db.prepare(
        "SELECT 1 FROM event_origins WHERE userId=? AND eventId=?",
      ).get(row.userId, row.id) ? { createdProgrammatically: true } : {}),
    } : null,
  });
  const nextVersion = () =>
    db
      .prepare("UPDATE counter SET value=value+1 WHERE id=1 RETURNING value")
      .get().value;
  const archive = (userId, kind, id, data, deleted, reason) =>
    db
      .prepare("INSERT INTO history VALUES(?,?,?,?,?,?,?,?)")
      .run(randomUUID(), userId, kind, id, data, deleted, Date.now(), reason);
  // Short-lived OIDC state lives in memory: a restart only cancels sign-ins
  // that are in progress. Each map is capped like the rate-limit map.
  const shortLived = () => {
    const map = new Map();
    return {
      put(key, value, ttl) {
        const now = Date.now();
        if (map.size >= 10000)
          for (const [k, v] of map) if (v.expires < now || map.size >= 10000) map.delete(k);
        map.set(key, { ...value, expires: now + ttl });
      },
      // Single use: reading an entry removes it.
      take(key) {
        const value = map.get(key);
        map.delete(key);
        return value && value.expires >= Date.now() ? value : null;
      },
    };
  };
  const oidcFlows = shortLived();
  const oidcCodes = shortLived();
  const linkIntents = shortLived();
  const startSession = (user) => {
    const token = randomBytes(32).toString("hex");
    db.prepare("DELETE FROM sessions WHERE expires<?").run(Date.now());
    // Edit history and the idempotency journal are pruned on sign-in so
    // long-running servers stay bounded: 90 days matches the sync
    // operation-retry window and the browser's history coverage.
    const retentionCutoff = Date.now() - 90 * 86400000;
    db.prepare("DELETE FROM history WHERE created<?").run(retentionCutoff);
    db.prepare("DELETE FROM operations WHERE created<?").run(retentionCutoff);
    db.prepare("INSERT INTO sessions VALUES(?,?,?)").run(
      hash(token),
      user.id,
      Date.now() + 90 * 86400000,
    );
    return { token, email: user.email, userId: user.id, username: user.username ?? null };
  };
  // Finds or creates the lmnaide user for an issuer identity, or links it to
  // the user who started a "Connect" flow. Accounts are never matched by email.
  const resolveIdentity = ({ subject, email }, linkUserId) => {
    const linked = db
      .prepare("SELECT userId FROM identities WHERE issuer=? AND subject=?")
      .get(oidc.issuer, subject);
    if (linkUserId) {
      if (linked?.userId === linkUserId) return { linked: true };
      if (linked)
        fail(409, `This ${oidc.name} account is already connected to another calendar account.`);
      try {
        db.prepare("INSERT INTO identities(issuer,subject,userId,created) VALUES(?,?,?,?)")
          .run(oidc.issuer, subject, linkUserId, Date.now());
      } catch (e) {
        if (e.message.includes("UNIQUE"))
          fail(409, `This calendar account is already connected to a different ${oidc.name} account.`);
        throw e;
      }
      return { linked: true };
    }
    if (linked) return { userId: linked.userId };
    if (!allowRegistration) fail(403, "New accounts are disabled on this server.");
    if (email.length > 254 || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email))
      fail(400, `Your ${oidc.name} account didn't share an email address.`);
    if (db.prepare("SELECT 1 FROM users WHERE email=?").get(email))
      fail(409, `An account with ${email} already exists. Sign in with your password, then choose Connect ${oidc.name} account in Settings.`);
    const userId = randomUUID();
    db.exec("BEGIN IMMEDIATE");
    try {
      // "!" can never match a salt:hash pair, so password sign-in stays closed.
      db.prepare("INSERT INTO users(id,email,password) VALUES(?,?,'!')").run(userId, email);
      db.prepare("INSERT INTO identities(issuer,subject,userId,created) VALUES(?,?,?,?)")
        .run(oidc.issuer, subject, userId, Date.now());
      db.exec("COMMIT");
    } catch (e) {
      db.exec("ROLLBACK");
      if (e.message.includes("UNIQUE")) fail(409, "Someone signed in with this account at the same time. Try again.");
      throw e;
    }
    return { userId };
  };
  const isLinked = (userId) => !!oidc && !!db
    .prepare("SELECT 1 FROM identities WHERE issuer=? AND userId=?")
    .get(oidc.issuer, userId);
  // A connected account's name and photo belong to the issuer. Sign-in,
  // connect and profile refreshes copy them. The picture is only downloaded
  // when its URL changes, and one that can't be fetched keeps the current photo.
  const syncProfile = async (userId, { name, picture, refreshToken }) => {
    const where = [oidc.issuer, userId];
    const known = db.prepare("SELECT picture FROM identities WHERE issuer=? AND userId=?").get(...where);
    let photo;
    if (!picture || picture !== known?.picture) {
      try {
        photo = await oidcClient.fetchPicture(picture);
      } catch (e) {
        console.error("OIDC picture download failed:", e.message);
      }
    }
    db.prepare(
      "INSERT INTO profiles(userId,name) VALUES(?,?) ON CONFLICT(userId) DO UPDATE SET name=excluded.name",
    ).run(userId, name || null);
    if (photo !== undefined) {
      db.prepare("UPDATE profiles SET photo=? WHERE userId=?").run(photo, userId);
      db.prepare("UPDATE identities SET picture=? WHERE issuer=? AND userId=?").run(picture || null, ...where);
    }
    if (refreshToken)
      db.prepare("UPDATE identities SET refreshToken=? WHERE issuer=? AND userId=?").run(refreshToken, ...where);
    db.prepare("UPDATE identities SET synced=? WHERE issuer=? AND userId=?").run(Date.now(), ...where);
  };
  // Re-reads a linked account's name and photo when its profile is opened,
  // at most every 15 seconds, so a change at the issuer shows on reload.
  // The issuer rotates refresh tokens and revokes them all if an old one is
  // reused, so one refresh runs at a time per user and the new token is
  // saved before anything else can fail.
  const refreshing = new Map();
  const refreshProfile = (userId) => {
    if (!oidc || refreshing.has(userId)) return refreshing.get(userId);
    const row = db
      .prepare("SELECT subject,refreshToken,synced FROM identities WHERE issuer=? AND userId=?")
      .get(oidc.issuer, userId);
    if (!row?.refreshToken || Date.now() - (row.synced ?? 0) < 15000) return;
    const where = [oidc.issuer, row.subject];
    const run = (async () => {
      try {
        const tokens = await oidcClient.refresh(row.refreshToken);
        db.prepare("UPDATE identities SET refreshToken=? WHERE issuer=? AND subject=?").run(tokens.refreshToken, ...where);
        const info = await oidcClient.userinfo(tokens.accessToken);
        if (info.subject !== row.subject) throw new Error("userinfo sub does not match the linked account");
        await syncProfile(userId, info);
      } catch (e) {
        // A revoked token stops refreshes until the next sign-in. Other
        // failures wait out the interval instead of retrying every request.
        if (e.revoked)
          db.prepare("UPDATE identities SET refreshToken=NULL WHERE issuer=? AND subject=?").run(...where);
        db.prepare("UPDATE identities SET synced=? WHERE issuer=? AND subject=?").run(Date.now(), ...where);
        console.error("OIDC profile refresh failed:", e.message);
      } finally {
        refreshing.delete(userId);
      }
    })();
    refreshing.set(userId, run);
    return run;
  };
  const publicDir = join(dirname(fileURLToPath(import.meta.url)), "public");
  const verifyPassword = async (req, rawEmail, rawPassword) => {
    const ipKey = ipBucketKey(clientIp(req, trustedProxyNets));
    takeLimit(`ip:${ipKey}`, 30);
    const email = typeof rawEmail === "string" ? rawEmail.trim().toLowerCase() : "";
    if (
      email.length > 254 ||
      !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ||
      typeof rawPassword !== "string" ||
      rawPassword.length < 10 ||
      rawPassword.length > 256
    )
      fail(400, "Use an email address and a password of 10–256 characters.");
    const accountKey = `account:${ipKey}/${email}`;
    accountBlock(accountKey, 10);
    const user = db.prepare("SELECT * FROM users WHERE email=?").get(email);
    const usable = /^[0-9a-f]{32}(?:[0-9a-f]{32})?:[0-9a-f]{128}$/.test(user?.password ?? "");
    const [salt, stored] = (
      usable ? user.password : `${"0".repeat(64)}:${"0".repeat(128)}`
    ).split(":");
    const key = await scrypt(rawPassword, salt, 64);
    if (!timingSafeEqual(key, Buffer.from(stored, "hex")) || !usable) {
      takeLimit(accountKey, 10);
      fail(401, "Email or password is incorrect.");
    }
    return user;
  };
  const apiGet = (userId, kind, id) => {
    const current = db.prepare(
      "SELECT * FROM records WHERE userId=? AND kind=? AND id=?",
    ).get(userId, kind, id);
    if (!current || current.deleted) fail(404, "Not found");
    return encode(current);
  };
  const apiList = (userId, kind, { cursor = 0, limit = 100, calendarId = null } = {}) => {
    if (!Number.isSafeInteger(cursor) || cursor < 0 ||
        !Number.isSafeInteger(limit) || limit < 1 || limit > 500)
      fail(400, "Invalid pagination");
    const rows = db.prepare(
      `SELECT * FROM records WHERE userId=? AND kind=? AND deleted=0 AND version>?
       ${calendarId !== null ? "AND json_extract(data,'$.calendarId')=?" : ""}
       ORDER BY version LIMIT ?`,
    ).all(userId, kind, cursor, ...(calendarId !== null ? [calendarId] : []), limit + 1);
    const page = [];
    let bytes = 100; // Envelope and comma overhead, within the sync response budget.
    for (const row of rows.slice(0, limit)) {
      const record = encode(row);
      const size = Buffer.byteLength(JSON.stringify(record)) + 1;
      if (page.length && bytes + size > 1024 * 1024) break;
      page.push(record);
      bytes += size;
    }
    const more = rows.length > page.length;
    return { records: page, more, nextCursor: page.at(-1)?.version ?? cursor };
  };
  const applySync = (userId, b, apiWrite = null) => {
    takeLimit(`sync:${userId}`, 90);
    if (!b || typeof b !== "object" || Array.isArray(b))
      fail(400, "Invalid request");
    if (
      !Number.isSafeInteger(b.cursor) ||
      b.cursor < 0 ||
      !Array.isArray(b.changes) ||
      b.changes.length > 1000
    )
      fail(400, "Invalid sync request");
    const includeTaskLists =
      Array.isArray(b.capabilities) && b.capabilities.includes("taskLists");
    const changes = b.changes
      .map((c) => {
        const operationId =
          typeof c?.operationId === "string" ? c.operationId : undefined;
        try {
          if (
            typeof c?.operationId !== "string" ||
            !c.operationId ||
            c.operationId.length > 250
          )
            fail(400, "Invalid operation");
          if (
            c.group !== undefined &&
            (typeof c.group !== "string" ||
              c.group.length < 1 ||
              c.group.length > 250)
          )
            fail(400, "Invalid group");
          let change = c;
          if (
            c.kind === "event" &&
            !c.deleted &&
            c.data &&
            typeof c.data === "object" &&
            !Array.isArray(c.data) &&
            (!Object.hasOwn(c.data, "taskListId") ||
              c.data.taskListId === undefined)
          ) {
            const existingRow = db
              .prepare(
                "SELECT deleted,data FROM records WHERE userId=? AND kind='event' AND id=?",
              )
              .get(userId, c.id);
            if (existingRow && !existingRow.deleted && existingRow.data) {
              const existing = JSON.parse(existingRow.data);
              if (existing.taskListId !== undefined)
                change = {
                  ...c,
                  data: { ...c.data, taskListId: existing.taskListId },
                };
            }
          }
          return { ...change, data: validate(change) };
        } catch (error) {
          if (operationId !== undefined)
            error.operationId = operationId.slice(0, 250);
          throw error;
        }
      })
      .sort(
        (a, b) => Number(a.kind === "event") - Number(b.kind === "event"),
      );
    let chargeable = 0;
    if (quotaBytes > 0) {
      const rows = new Map();
      const replays = new Map();
      const batchWrites = new Set();
      for (const c of changes) if (!c.deleted) batchWrites.add(c.kind + ":" + c.id);
      const verdicts = [];
      for (const c of changes) {
        if (!replays.has(c.operationId)) {
          replays.set(
            c.operationId,
            db
              .prepare(
                "SELECT fingerprint FROM operations WHERE userId=? AND operationId=?",
              )
              .get(userId, c.operationId) ?? null,
          );
        }
        const prior = replays.get(c.operationId);
        if (prior && prior.fingerprint === changeFingerprint(c)) {
          verdicts.push("skip");
          continue;
        }
        if (!c.deleted) {
          chargeable += Buffer.byteLength(JSON.stringify(c.data)) + 600;
          verdicts.push("charge");
          continue;
        }
        const key = c.kind + ":" + c.id;
        if (batchWrites.has(key)) {
          chargeable += 600;
          verdicts.push("charge");
          continue;
        }
        if (!rows.has(key)) {
          rows.set(
            key,
            db
              .prepare(
                "SELECT version, deleted FROM records WHERE userId=? AND kind=? AND id=?",
              )
              .get(userId, c.kind, c.id) ?? null,
          );
        }
        const current = rows.get(key);
        if (
          current &&
          !current.deleted &&
          c.baseVersion === current.version
        ) {
          rows.set(key, { deleted: 1 });
          verdicts.push("free");
        } else {
          chargeable += 600;
          verdicts.push("charge");
        }
      }
      const groupsClean = new Map();
      for (let i = 0; i < changes.length; i++) {
        if (!changes[i].group) continue;
        let state = groupsClean.get(changes[i].group);
        if (!state) groupsClean.set(changes[i].group, (state = { clean: true }));
        if (verdicts[i] === "charge") state.clean = false;
      }
      for (let i = 0; i < changes.length; i++) {
        if (verdicts[i] !== "free") continue;
        const group = changes[i].group;
        if (group && !groupsClean.get(group)?.clean)
          chargeable += 600;
      }
    }
    const usage = chargeable
      ? db
          .prepare(
            `SELECT
               (SELECT COALESCE(SUM(octet_length(data)),0) FROM records WHERE userId=?)
             + (SELECT COUNT(*) FROM operations WHERE userId=?) * 400 AS bytes`,
          )
          .get(userId, userId).bytes
      : 0;
    if (chargeable && usage + chargeable * 2 > quotaBytes)
      fail(
        413,
        "Storage quota is full. Delete records and sync, then retry later.",
      );
    const conflicts = [];
    db.exec("BEGIN IMMEDIATE");
    try {
      const fingerprints = new Map();
      const pending = new Set();
      const requestOperations = new Map();
      for (const c of changes) {
        const fingerprint = changeFingerprint(c);
        fingerprints.set(c, fingerprint);
        const prior = db
          .prepare(
            "SELECT fingerprint FROM operations WHERE userId=? AND operationId=?",
          )
          .get(userId, c.operationId);
        const inRequest = requestOperations.get(c.operationId);
        if (prior && prior.fingerprint !== fingerprint)
          fail(409, "Operation ID was reused");
        if (inRequest && inRequest !== fingerprint)
          fail(409, "Operation ID was reused");
        if (!prior && !inRequest) pending.add(c);
        requestOperations.set(c.operationId, fingerprint);
      }
      const applyChange = (c, operationConflicts) => {
        const fingerprint = fingerprints.get(c);
        const current = db
          .prepare("SELECT * FROM records WHERE userId=? AND kind=? AND id=?")
          .get(userId, c.kind, c.id);
        let conflict = false;
        if (current && c.baseVersion !== current.version) {
          if (
            current.deleted === Number(c.deleted) &&
            current.data === (c.deleted ? null : JSON.stringify(c.data))
          ) {
            // Identical seeded records and retried semantic edits need no new version.
          } else {
            archive(
              userId,
              c.kind,
              c.id,
              JSON.stringify(c.data),
              Number(c.deleted),
              "conflict",
            );
            operationConflicts.push(c.id);
            conflict = true;
          }
        } else {
          if (c.kind === "event" && !c.deleted) {
            const parent = db
              .prepare(
                "SELECT deleted FROM records WHERE userId=? AND kind='calendar' AND id=?",
              )
              .get(userId, c.data.calendarId);
            if (!parent || parent.deleted) {
              archive(
                userId,
                c.kind,
                c.id,
                JSON.stringify(c.data),
                0,
                "deleted-calendar",
              );
              operationConflicts.push(c.id);
              conflict = true;
              db.prepare(
                "INSERT OR REPLACE INTO records VALUES(?,?,?,?,?,?)",
              ).run(userId, c.kind, c.id, nextVersion(), 1, null);
            } else {
              if (current)
                archive(
                  userId,
                  c.kind,
                  c.id,
                  current.data,
                  current.deleted,
                  "previous",
                );
              db.prepare(
                "INSERT OR REPLACE INTO records VALUES(?,?,?,?,?,?)",
              ).run(
                userId,
                c.kind,
                c.id,
                nextVersion(),
                0,
                JSON.stringify(c.data),
              );
            }
          } else {
            if (current)
              archive(
                userId,
                c.kind,
                c.id,
                current.data,
                current.deleted,
                "previous",
              );
            db.prepare(
              "INSERT OR REPLACE INTO records VALUES(?,?,?,?,?,?)",
            ).run(
              userId,
              c.kind,
              c.id,
              nextVersion(),
              Number(c.deleted),
              c.deleted ? null : JSON.stringify(c.data),
            );
            if (c.kind === "calendar" && c.deleted) {
              for (const e of db
                .prepare(
                  "SELECT * FROM records WHERE userId=? AND kind='event' AND deleted=0 AND json_extract(data,'$.calendarId')=?",
                )
                .all(userId, c.id)) {
                archive(userId, "event", e.id, e.data, 0, "calendar-deleted");
                db.prepare(
                  "UPDATE records SET deleted=1,data=NULL,version=? WHERE userId=? AND kind='event' AND id=?",
                ).run(nextVersion(), userId, e.id);
              }
            }
            if (c.kind === "taskList" && c.deleted) {
              for (const e of db
                .prepare(
                  "SELECT * FROM records WHERE userId=? AND kind='event' AND deleted=0 AND json_extract(data,'$.taskListId')=?",
                )
                .all(userId, c.id)) {
                const data = JSON.parse(e.data);
                archive(userId, "event", e.id, e.data, 0, "task-list-deleted");
                db.prepare(
                  "UPDATE records SET data=?,version=? WHERE userId=? AND kind='event' AND id=?",
                ).run(
                  JSON.stringify({ ...data, taskListId: null }),
                  nextVersion(),
                  userId,
                  e.id,
                );
              }
            }
          }
        }
        db.prepare(
          "INSERT INTO operations(userId,operationId,fingerprint,created) VALUES(?,?,?,?)",
        ).run(userId, c.operationId, fingerprint, Date.now());
        return conflict;
      };
      const groupMembers = new Map();
      for (const c of changes)
        if (c.group) {
          if (!groupMembers.has(c.group)) groupMembers.set(c.group, []);
          groupMembers.get(c.group).push(c);
        }
      const handledGroups = new Set();
      const units = [];
      for (const c of changes) {
        if (!c.group) units.push({ grouped: false, changes: [c] });
        else if (!handledGroups.has(c.group)) {
          handledGroups.add(c.group);
          units.push({ grouped: true, changes: groupMembers.get(c.group) });
        }
      }
      const stage = (unit) =>
        unit.changes.every((c) => c.kind === "calendar")
          ? 0
          : unit.changes.some((c) => c.kind === "calendar")
            ? 1
            : 2;
      units.sort((a, b) => stage(a) - stage(b));
      for (const unit of units) {
        const active = unit.changes.filter((c) => pending.has(c));
        if (!active.length) continue;
        if (!unit.grouped) {
          applyChange(active[0], conflicts);
          continue;
        }
        db.exec("SAVEPOINT sync_group");
        const groupConflicts = [];
        let groupFailed = false;
        for (const c of active)
          if (applyChange(c, groupConflicts)) groupFailed = true;
        if (groupFailed) {
          db.exec("ROLLBACK TO sync_group; RELEASE sync_group");
          for (const c of active) {
            archive(
              userId,
              c.kind,
              c.id,
              JSON.stringify(c.data),
              Number(c.deleted),
              "conflict",
            );
            conflicts.push(c.id);
            db.prepare(
              "INSERT INTO operations(userId,operationId,fingerprint,created) VALUES(?,?,?,?)",
            ).run(
              userId,
              c.operationId,
              fingerprints.get(c),
              Date.now(),
            );
          }
        } else {
          db.exec("RELEASE sync_group");
          conflicts.push(...groupConflicts);
        }
      }

      if (apiWrite && Array.isArray(apiWrite.propagateDefaultReminders)) {
        const reminders = [
          ...new Set(apiWrite.propagateDefaultReminders),
        ].sort((a, b) => a - b);
        const remindersKey = JSON.stringify(reminders);
        const now = Date.now();
        const todayDay = Math.floor(now / 86400000);
        const rows = db
          .prepare(
            "SELECT * FROM records WHERE userId=? AND kind='event' AND deleted=0 AND json_extract(data,'$.calendarId')=?",
          )
          .all(userId, apiWrite.id);
        for (const row of rows) {
          const data = JSON.parse(row.data);
          if ((data.kind ?? "EVENT") === "TASK") continue;
          const recurring = (data.recurrence ?? "NONE") !== "NONE";
          const future =
            data.end > now ||
            (recurring &&
              (data.recurrenceUntil == null ||
                data.recurrenceUntil >= todayDay));
          if (!future) continue;
          const currentKey = JSON.stringify(
            [...new Set(Array.isArray(data.reminders) ? data.reminders : [])].sort(
              (a, b) => a - b,
            ),
          );
          if (currentKey === remindersKey) continue;
          archive(userId, "event", row.id, row.data, 0, "previous");
          db.prepare(
            "UPDATE records SET data=?,version=? WHERE userId=? AND kind='event' AND id=?",
          ).run(
            JSON.stringify({ ...data, reminders }),
            nextVersion(),
            userId,
            row.id,
          );
        }
      }

      const pageLimit = 500;
      const responseLimit = 1024 * 1024;
      const conflictsJson = JSON.stringify(conflicts);
      const envelopeBytes = (cursor, more) =>
        Buffer.byteLength(
          `{"cursor":${cursor},"records":[],"conflicts":${conflictsJson},"more":${more}}`,
        ) - 2;
      const page = [];
      let pageBytes = 0;
      const taskListFilter = includeTaskLists ? "" : "AND kind != 'taskList'";
      const pageRows = db
        .prepare(
          `SELECT * FROM records WHERE userId=? AND version>? ${taskListFilter} ORDER BY version LIMIT 500`,
        )
        .all(userId, b.cursor);
      const hasAfter = (version) => !!db
        .prepare(
          `SELECT 1 FROM records WHERE userId=? AND version>? ${taskListFilter} LIMIT 1`,
        )
        .get(userId, version);
      for (const row of pageRows) {
        const rowBytes = Buffer.byteLength(JSON.stringify(encode(row)));
        const more = hasAfter(row.version);
        if (
          envelopeBytes(row.version, more) + pageBytes + rowBytes + page.length >
          responseLimit
        )
          break;
        page.push(row);
        pageBytes += rowBytes;
      }
      if (!page.length && pageRows.length) {
        page.push(pageRows[0]);
        pageBytes = Buffer.byteLength(JSON.stringify(encode(pageRows[0])));
      }
      const lastPageVersion = page.at(-1)?.version ?? null;
      const more = lastPageVersion == null
        ? hasAfter(b.cursor)
        : hasAfter(lastPageVersion);
      const cursor = lastPageVersion ?? db
        .prepare("SELECT value FROM counter WHERE id=1")
        .get().value;
      const map = new Map(page.map((r) => [r.kind + ":" + r.id, r]));
      let mapBytes = pageBytes;
      for (const c of changes) {
        const row = db
          .prepare("SELECT * FROM records WHERE userId=? AND kind=? AND id=?")
          .get(userId, c.kind, c.id);
        if (!row) continue;
        if (!includeTaskLists && row.kind === "taskList") continue;
        const key = row.kind + ":" + row.id;
        if (map.has(key)) continue;
        if (row.version > b.cursor &&
          (lastPageVersion == null || row.version > lastPageVersion)) continue;
        if (map.size >= pageLimit) continue;
        const rowBytes = Buffer.byteLength(JSON.stringify(encode(row)));
        if (
          envelopeBytes(cursor, more) + mapBytes + rowBytes + map.size >
          responseLimit
        )
          continue;
        map.set(key, row);
        mapBytes += rowBytes;
      }
      if (pending.size) {
        const JOURNAL_ROWS_PER_ACCOUNT = 10000;
        const journalCount = db
          .prepare("SELECT COUNT(*) AS n FROM operations WHERE userId=?")
          .get(userId).n;
        if (journalCount > JOURNAL_ROWS_PER_ACCOUNT)
          db
            .prepare(
              `DELETE FROM operations WHERE userId=? AND rowid IN (
                 SELECT rowid FROM (
                   SELECT rowid FROM operations WHERE userId=?
                   ORDER BY created, rowid LIMIT ?
                 )
               )`,
            )
            .run(
              userId,
              userId,
              journalCount - JOURNAL_ROWS_PER_ACCOUNT,
            );
        const HISTORY_ROWS_PER_ACCOUNT = 10000;
        const historyCount = db
          .prepare("SELECT COUNT(*) AS n FROM history WHERE userId=?")
          .get(userId).n;
        if (historyCount > HISTORY_ROWS_PER_ACCOUNT)
          db
            .prepare(
              `DELETE FROM history WHERE userId=? AND id IN (
                 SELECT id FROM (
                   SELECT id FROM history WHERE userId=?
                   ORDER BY created, id LIMIT ?
                 )
               )`,
            )
            .run(
              userId,
              userId,
              historyCount - HISTORY_ROWS_PER_ACCOUNT,
            );
      }
      if (apiWrite?.creating && apiWrite.kind === "event")
        db.prepare("INSERT INTO event_origins VALUES(?,?)").run(userId, apiWrite.id);
      const apiRecord = apiWrite && db.prepare(
        "SELECT * FROM records WHERE userId=? AND kind=? AND id=?",
      ).get(userId, apiWrite.kind, apiWrite.id);
      db.exec("COMMIT");
      if (apiWrite) return { status: apiWrite.creating ? 201 : 200, body: encode(apiRecord) };
      return {
        status: 200,
        body: {
          cursor,
          records: [...map.values()].sort((a, b) => a.version - b.version).map(encode),
          conflicts,
          more,
        },
      };
    } catch (error) {
      db.exec("ROLLBACK");
      throw error;
    }
  };
  const apiMutate = (userId, kind, method, id, input) => {
    if (!input || typeof input !== "object" || Array.isArray(input))
      fail(400, "Invalid request");
    const creating = method === "POST";
    let current = null;
    if (creating) {
      id = input.id ?? randomUUID();
      if (typeof id !== "string" || !id || id.length > 200 || [".", ".."].includes(id))
        fail(400, "Invalid record ID");
      if (db.prepare("SELECT 1 FROM records WHERE userId=? AND kind=? AND id=?").get(userId, kind, id))
        fail(409, "Record ID already exists.");
    } else {
      const latest = db.prepare("SELECT * FROM records WHERE userId=? AND kind=? AND id=?").get(userId, kind, id);
      if (!latest || latest.deleted) fail(404, "Not found");
      if (!Number.isSafeInteger(input.version) || input.version < 1)
        fail(400, "Supply the current record version.");
      if (input.version !== latest.version) fail(409, "Record changed. Fetch it again before saving.");
      current = latest;
    }
    const existingData = creating ? null : JSON.parse(current.data);
    let parentCalendar = null;
    if (
      creating &&
      kind === "event" &&
      typeof input.calendarId === "string"
    ) {
      const row = db
        .prepare(
          "SELECT data FROM records WHERE userId=? AND kind='calendar' AND id=? AND deleted=0",
        )
        .get(userId, input.calendarId);
      if (row?.data) parentCalendar = JSON.parse(row.data);
    }
    const defaults = kind === "calendar"
      ? { color: -13388167, visible: true, keywords: "", defaultImportance: null }
      : kind === "taskList"
        ? { name: "", sortOrder: 0 }
        : { title: "", description: "", location: "", allDay: false, color: null,
            recurrence: "NONE", recurrenceUntil: null, exceptions: [], reminders: [],
            kind: "EVENT", completions: [], importance: null, taskListId: null };
    if (
      creating &&
      kind === "event" &&
      (input.kind ?? "EVENT") !== "TASK"
    ) {
      if (input.reminders === undefined)
        defaults.reminders = Array.isArray(parentCalendar?.defaultReminders)
          ? [...parentCalendar.defaultReminders]
          : [];
      if (input.importance === undefined)
        defaults.importance = parentCalendar?.defaultImportance ?? null;
    }
    const data = { ...(creating ? defaults : existingData), ...input };
    if (
      creating &&
      kind === "event" &&
      (input.kind ?? "EVENT") !== "TASK"
    ) {
      if (input.reminders === undefined) data.reminders = defaults.reminders;
      if (input.importance === undefined) data.importance = defaults.importance;
    }
    if (
      !creating &&
      kind === "event" &&
      (!Object.hasOwn(input, "taskListId") || input.taskListId === undefined)
    )
      data.taskListId = existingData.taskListId ?? null;
    const deleted = method === "DELETE";
    const change = { kind, id, baseVersion: creating ? 0 : input.version,
      deleted, data: deleted ? null : data, operationId: randomUUID() };
    change.data = validate(change);
    if (kind === "event" && !deleted && !db.prepare(
      "SELECT 1 FROM records WHERE userId=? AND kind='calendar' AND id=? AND deleted=0",
    ).get(userId, change.data.calendarId)) fail(400, "Calendar does not exist.");
    let propagateDefaultReminders;
    if (kind === "calendar" && !creating && !deleted) {
      const before = JSON.stringify(existingData.defaultReminders ?? null);
      const after = JSON.stringify(change.data.defaultReminders ?? null);
      if (before !== after && Array.isArray(change.data.defaultReminders))
        propagateDefaultReminders = change.data.defaultReminders;
    }
    return applySync(
      userId,
      { cursor: 0, changes: [change] },
      {
        kind,
        id,
        creating,
        ...(propagateDefaultReminders !== undefined
          ? { propagateDefaultReminders }
          : {}),
      },
    );
  };
  const mcp = createMcpHandler({
    db,
    oidc,
    passwordLogin,
    publicUrl,
    takeLimit,
    clientIpKey: (req) => ipBucketKey(clientIp(req, trustedProxyNets)),
    verifyPassword,
    api: { list: apiList, get: apiGet, mutate: apiMutate },
  });
  const server = createServer(async (req, res) => {
    const send = (status, data) => {
      res.writeHead(status, {
        "Content-Type": "application/json",
        "Cache-Control": "no-store",
      });
      res.end(JSON.stringify(data));
    };
    try {
      res.setHeader("X-Content-Type-Options", "nosniff");
      res.setHeader("Referrer-Policy", "no-referrer");
      res.setHeader(
        "Content-Security-Policy",
        "default-src 'self'; script-src 'self'; style-src 'self'; img-src 'self' data:; connect-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'self'",
      );
      res.setHeader("Cross-Origin-Opener-Policy", "same-origin");
      res.setHeader("Cross-Origin-Resource-Policy", "same-origin");
      res.setHeader(
        "Permissions-Policy",
        "camera=(), microphone=(), geolocation=()",
      );
      res.setHeader("X-Robots-Tag", "noindex, nofollow");
      // Pre-v1 clients call unversioned /api/<x>. Route them to /api/v1/<x>.
      // Other versions, such as /api/v2/, pass through and are rejected below.
      let path;
      try {
        path = new URL(req.url, "http://localhost").pathname.replace(
          /^\/api\/(?!v\d+(?:\/|$))/,
          "/api/v1/",
        );
      } catch {
        // Protocol-relative or malformed absolute targets, such as //host%2f,
        // throw out of URL parsing; return 400 instead of leaking a 500.
        fail(400, "Invalid request");
      }
      if (req.method === "GET" && path === "/health")
        return send(200, { ok: true, version: "0.1.0" });
      if (await mcp.handle(req, res, path)) return;
      if (req.method === "GET" && path.startsWith("/api/v1/public/")) {
        const feed = path.endsWith("/calendar.ics");
        const token = path.slice("/api/v1/public/".length,
          feed ? -"/calendar.ics".length : undefined);
        const owner = /^[a-f0-9]{64}$/.test(token) && db.prepare(
          "SELECT u.id,u.username FROM public_calendars p JOIN users u ON u.id=p.userId WHERE p.token=?",
        ).get(token);
        if (!owner) fail(404, "This public calendar is no longer available.");
        const calendars = new Map(db.prepare(
          "SELECT id,data FROM records WHERE userId=? AND kind='calendar' AND deleted=0",
        ).all(owner.id).map((r) => [r.id, JSON.parse(r.data)]));
        const name = owner.username || "User";
        const entries = db.prepare(
          "SELECT id,data FROM records WHERE userId=? AND kind='event' AND deleted=0 ORDER BY version",
        ).all(owner.id).flatMap((row) => {
          const e = JSON.parse(row.data);
          const calendar = calendars.get(e.calendarId);
          if (!calendar) return [];
          // Allowlist timing fields for busy entries. Private metadata never reaches the visitor.
          const timing = Object.fromEntries([
            "start", "end", "allDay", "recurrence", "recurrenceUntil", "exceptions",
          ].map((key) => [key, e[key]]));
          return [{ id: row.id, event: { ...timing, ...(calendar.publicDetails === true ? {
            title: e.title, description: e.description, location: e.location,
            calendar: calendar.name, color: e.color ?? calendar.color, kind: e.kind,
          } : { title: name + " is busy" }) } }];
        });
        if (feed) {
          res.writeHead(200, {
            "Content-Type": "text/calendar; charset=utf-8",
            "Content-Disposition": 'attachment; filename="calendar.ics"',
            "Cache-Control": "no-store",
          });
          // UIDs stay stable across refreshes without exposing record IDs.
          return res.end(toICalendarFeed(name + "'s calendar", entries.map(({ id, event }) => ({
            event, uid: hash(token + ":" + id) + "@lmnaide",
          }))));
        }
        return send(200, { name, events: entries.map((entry) => entry.event) });
      }
      if (req.method === "GET" && path.startsWith("/api/v1/shared/")) {
        const download = path.endsWith("/event.ics");
        const shareToken = path.slice("/api/v1/shared/".length,
          download ? -"/event.ics".length : undefined);
        if (!/^[a-f0-9]{64}$/.test(shareToken))
          fail(404, "This link is no longer available.");
        const row = db
          .prepare(
            "SELECT r.data FROM shares s JOIN records r ON r.userId=s.userId AND r.id=s.eventId AND r.kind='event' AND r.deleted=0 WHERE s.token=?",
          )
          .get(shareToken);
        if (!row) fail(404, "This link is no longer available.");
        const event = JSON.parse(row.data);
        if (download) {
          res.writeHead(200, {
            "Content-Type": "text/calendar; charset=utf-8",
            "Content-Disposition": 'attachment; filename="event.ics"',
            "Cache-Control": "no-store",
          });
          return res.end(toICalendar(event, hash(shareToken) + "@lmnaide"));
        }
        return send(200, {
          event: Object.fromEntries(
            [
              "title",
              "description",
              "location",
              "start",
              "end",
              "allDay",
              "recurrence",
              "recurrenceUntil",
              "kind",
            ].map((key) => [key, event[key]]),
          ),
        });
      }
      if (req.method === "GET" && !path.startsWith("/api/")) {
        const types = {
          ".html": "text/html",
          ".js": "text/javascript",
          ".css": "text/css",
          ".svg": "image/svg+xml",
          ".png": "image/png",
          ".ttf": "font/ttf",
          ".woff2": "font/woff2",
          ".ico": "image/x-icon",
          ".txt": "text/plain",
        };
        let file;
        try {
          file = resolve(
            publicDir,
            "." +
              decodeURIComponent(
                path === "/"
                  ? "/index.html"
                  : /^\/s\/[a-f0-9]{64}$/.test(path)
                    ? "/share.html"
                    : /^\/public\/[a-f0-9]{64}$/.test(path)
                      ? "/index.html"
                    : path,
              ),
          );
        } catch {
          fail(400, "Invalid path");
        }
        if (!file.startsWith(publicDir + sep) || !types[extname(file)])
          fail(404, "Not found");
        let content;
        try {
          content = readFileSync(file);
        } catch {
          fail(404, "Not found");
        }
        res.writeHead(200, {
          "Content-Type": types[extname(file)],
          "Cache-Control": "no-cache",
        });
        return res.end(content);
      }
      // Unknown versions fail here, before the session check, so they 404 without a token.
      if (!path.startsWith("/api/v1/")) fail(404, "Not found");
      const body = async () => {
        let size = 0;
        const chunks = [];
        for await (const chunk of req) {
          size += chunk.length;
          if (size > 4 * 1024 * 1024) fail(413, "Request too large");
          chunks.push(chunk);
        }
        try {
          return JSON.parse(Buffer.concat(chunks).toString());
        } catch {
          fail(400, "Invalid JSON");
        }
      };
      // Tells clients which sign-in options to show.
      if (req.method === "GET" && path === "/api/v1/config")
        return send(200, {
          passwordLogin,
          registration: passwordRegistration,
          oidc: oidc ? { name: oidc.name, accountUrl: oidc.accountUrl } : null,
        });
      if (!oidc && path.startsWith("/api/v1/oidc/")) fail(404, "Not found");
      if (oidc && path.startsWith("/api/v1/oidc/") && path !== "/api/v1/oidc/link") {
        takeLimit(`ip:${ipBucketKey(clientIp(req, trustedProxyNets))}`, 30);
        const query = new URL(req.url, "http://localhost").searchParams;
        const redirect = (location, cookie) => {
          res.writeHead(302, {
            Location: location,
            "Cache-Control": "no-store",
            ...(cookie ? { "Set-Cookie": cookie } : {}),
          });
          res.end();
        };
        // The cookie ties the callback to the browser that started the flow,
        // so nobody can finish a sign-in or link they sent someone else.
        const cookieName = (state) => "lmnaide_oidc_" + state.slice(0, 16);
        const cookie = (state, value, maxAge) =>
          `${cookieName(state)}=${value}; Path=/api/v1/oidc/callback; Max-Age=${maxAge}; HttpOnly; SameSite=Lax` +
          (publicUrl.startsWith("https:") ? "; Secure" : "");
        if (req.method === "GET" && path === "/api/v1/oidc/start") {
          // The client keeps the verifier for this challenge and proves it
          // when it swaps the one-time code, so an intercepted code is useless.
          const client = query.get("client");
          const challenge = query.get("challenge") ?? "";
          let oauthReq = null;
          if (client === "oauth") {
            oauthReq = query.get("req") ?? "";
            if (!mcp.verifyOAuthBrowser(oauthReq, req))
              fail(400, "This sign-in request expired. Try again.");
          } else if (!["web", "android"].includes(client) || !/^[A-Za-z0-9_-]{43}$/.test(challenge)) {
            fail(400, "Invalid sign-in request");
          }
          let linkUserId = null;
          if (client !== "oauth" && query.has("link")) {
            linkUserId = linkIntents.take(hash(query.get("link")))?.userId;
            if (!linkUserId) fail(400, "This link request expired. Try again.");
          }
          const state = randomToken();
          const browser = randomToken();
          const flow = { nonce: randomToken(), verifier: randomToken(), client, challenge, linkUserId, oauthReq, browser: hash(browser) };
          let location;
          try {
            location = await oidcClient.authorizeUrl({ state, ...flow });
          } catch (e) {
            // The web app redirects here on its own, so send people back to
            // a page that can explain, not a JSON error.
            console.error("OIDC discovery failed:", e.message);
            if (client === "oauth") {
              mcp.attachOAuthUser(oauthReq, null, `${oidc.name} is temporarily unavailable. Try again.`);
              return redirect(`/oauth/authorize?req=${encodeURIComponent(oauthReq)}`);
            }
            return redirect("/#oidc-error=unavailable");
          }
          oidcFlows.put(state, flow, 10 * 60000);
          return redirect(location, cookie(state, browser, 600));
        }
        if (req.method === "GET" && path === "/api/v1/oidc/callback") {
          const state = query.get("state") ?? "";
          const flow = state && oidcFlows.take(state);
          if (!flow) return redirect("/#oidc-error=expired");
          const sent = (req.headers.cookie ?? "").split(/;\s*/)
            .find((c) => c.startsWith(cookieName(state) + "="))?.split("=")[1];
          // The client swaps this code for the result with its verifier.
          const finish = (status, result) => {
            if (flow.client === "oauth") {
              if (status === 200 && result.userId) mcp.attachOAuthUser(flow.oauthReq, result.userId);
              else mcp.attachOAuthUser(flow.oauthReq, null, result.error || "Could not sign you in.");
              return redirect(`/oauth/authorize?req=${encodeURIComponent(flow.oauthReq)}`,
                cookie(state, "", 0));
            }
            const code = randomToken();
            oidcCodes.put(hash(code), { challenge: flow.challenge, status, result }, 2 * 60000);
            redirect(flow.client === "android" ? `/oidc-return.html#${code}` : `/#oidc=${code}`,
              cookie(state, "", 0));
          };
          try {
            if (!sent || hash(sent) !== flow.browser)
              fail(400, "Finish signing in in the browser where you started.");
            if (query.get("error"))
              fail(400, query.get("error") === "access_denied"
                ? "Sign-in was cancelled."
                : `${oidc.name} could not sign you in.`);
            let identity;
            try {
              identity = await oidcClient.signIn({ code: query.get("code") ?? "", ...flow });
            } catch (e) {
              console.error("OIDC sign-in failed:", e.message);
              fail(401, `Could not verify your ${oidc.name} sign-in. Try again.`);
            }
            const result = resolveIdentity(identity, flow.linkUserId);
            await syncProfile(result.userId ?? flow.linkUserId, identity);
            return finish(200, result);
          } catch (e) {
            if (!e.status) throw e;
            return finish(e.status, { error: e.message });
          }
        }
        if (req.method === "POST" && path === "/api/v1/oidc/exchange") {
          const b = await body();
          const entry = typeof b?.code === "string" && oidcCodes.take(hash(b.code));
          if (!entry || typeof b.verifier !== "string" || s256(b.verifier) !== entry.challenge)
            fail(400, "This sign-in expired. Try again.");
          if (entry.result.userId) {
            const user = db.prepare("SELECT * FROM users WHERE id=?").get(entry.result.userId);
            if (!user) fail(400, "This sign-in expired. Try again.");
            return send(200, startSession(user));
          }
          return send(entry.status, entry.result);
        }
        fail(404, "Not found");
      }
      if (
        req.method === "POST" &&
        ["/api/v1/register", "/api/v1/login"].includes(path)
      ) {
        const ipKey = ipBucketKey(clientIp(req, trustedProxyNets));
        takeLimit(`ip:${ipKey}`, 30);
        if (path === "/api/v1/register" && oidc)
          fail(403, `Create an account with ${oidc.name} instead.`);
        if (!passwordLogin) fail(403, `Sign in with ${oidc.name} instead.`);
        const b = await body();
        if (!b || typeof b !== "object" || Array.isArray(b))
          fail(400, "Invalid request");
        const email =
          typeof b.email === "string" ? b.email.trim().toLowerCase() : "";
        // Length is checked before the regex: the regex backtracks
        // quadratically on long inputs, and a single request near the body
        // cap used to block the event loop for roughly an hour (ReDoS).
        if (
          email.length > 254 ||
          !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(email) ||
          typeof b.password !== "string" ||
          b.password.length < 10 ||
          b.password.length > 256
        )
          fail(
            400,
            "Use an email address and a password of 10–256 characters.",
          );
        // Account lockout is keyed per (account, source bucket) and counts
        // failures only: password guesses from an attacker's prefixes never
        // touch the owner's bucket or their sign-ins, and each source stays
        // at 10 failures per minute per address prefix. Accepted trade: a
        // distributed attacker facing K prefixes scales guessing to K x 10
        // per minute against one account (no global ceiling); the per-IP
        // cap, 10+ character passwords and scrypt remain the primary
        // defenses, and a global failure cap would reintroduce the owner
        // lockout this split exists to prevent.
        const accountKey = `account:${ipKey}/${email}`;
        accountBlock(accountKey, 10);
        let user = db.prepare("SELECT * FROM users WHERE email=?").get(email);
        if (path === "/api/v1/register") {
          if (!allowRegistration)
            fail(403, "New accounts are disabled on this server.");
          // Caps account farming and email-address probing on open
          // registration: both new accounts and existing-account 409s count
          // (10 per minute per source prefix).
          takeLimit(`reg:${ipKey}`, 10);
          if (user) {
            takeLimit(accountKey, 10);
            fail(409, "An account already exists. Sign in instead.");
          }
          const username = b.username === undefined ? null : validateUsername(b.username);
          const salt = randomBytes(32).toString("hex");
          const key = await scrypt(b.password, salt, 64);
          user = {
            id: randomUUID(),
            email,
            username,
            password: `${salt}:${key.toString("hex")}`,
          };
          try {
            db.prepare("INSERT INTO users(id,email,password,username) VALUES(?,?,?,?)").run(
              user.id,
              email,
              user.password,
              username,
            );
          } catch (e) {
            if (e.message.includes("users.username")) fail(409, "That username is already taken.");
            if (e.message.includes("users.email")) {
              takeLimit(accountKey, 10);
              fail(409, "An account already exists. Sign in instead.");
            }
            throw e;
          }
        } else {
          // Accounts created through OIDC store "!" instead of a hash. They
          // take the dummy-hash path and can never match.
          const usable = /^[0-9a-f]{32}(?:[0-9a-f]{32})?:[0-9a-f]{128}$/.test(user?.password ?? "");
          const [salt, stored] = (
            usable ? user.password : `${"0".repeat(64)}:${"0".repeat(128)}`
          ).split(":");
          const key = await scrypt(b.password, salt, 64);
          if (!timingSafeEqual(key, Buffer.from(stored, "hex")) || !usable) {
            takeLimit(accountKey, 10);
            fail(401, "Email or password is incorrect.");
          }
        }
        return send(200, startSession(user));
      }
      const token = req.headers.authorization?.replace(/^Bearer /, "");
      const tokenHash = token && hash(token);
      const session =
        tokenHash &&
        db
          .prepare("SELECT * FROM sessions WHERE token=? AND expires>?")
          .get(tokenHash, Date.now());
      const apiToken =
        !session &&
        tokenHash &&
        db
          .prepare("SELECT id,userId,lastUsed FROM api_tokens WHERE tokenHash=?")
          .get(tokenHash);
      if (!session && !apiToken) fail(401, "Session expired. Sign in again.");
      const userId = session ? session.userId : apiToken.userId;
      const isApiToken = !session;
      const tokenRoute = path.match(/^\/api\/v1\/tokens(?:\/([^/]+))?$/);
      const allowedForApiToken =
        path === "/api/v1/sync" ||
        (req.method === "GET" && path === "/api/v1/history") ||
        /^\/api\/v1\/(calendars|events|task-lists)(?:\/[^/]+)?$/.test(path);
      if (isApiToken && !allowedForApiToken)
        fail(403, "API tokens can only access calendar data.");
      if (isApiToken) {
        const now = Date.now();
        if (!apiToken.lastUsed || now - apiToken.lastUsed >= 60000) {
          db.prepare("UPDATE api_tokens SET lastUsed=? WHERE id=?").run(
            now,
            apiToken.id,
          );
        }
      }
      if (tokenRoute) {
        let tokenId;
        try { tokenId = tokenRoute[1] && decodeURIComponent(tokenRoute[1]); }
        catch { fail(400, "Invalid token ID"); }
        if (req.method === "GET" && !tokenId) {
          return send(200, {
            tokens: db
              .prepare(
                "SELECT id,name,created,lastUsed FROM api_tokens WHERE userId=? ORDER BY created DESC",
              )
              .all(userId),
          });
        }
        if (req.method === "POST" && !tokenId) {
          takeLimit(`tokens:${userId}`, 30);
          const b = await body();
          if (!b || typeof b !== "object" || Array.isArray(b))
            fail(400, "Invalid request");
          const name = typeof b.name === "string" ? b.name.trim() : "";
          if (!name) fail(400, "Enter a name for the token.");
          if (name.length > 100) fail(400, "Token name is too long.");
          const count = db
            .prepare("SELECT COUNT(*) AS n FROM api_tokens WHERE userId=?")
            .get(userId).n;
          if (count >= 50)
            fail(409, "Remove an unused token before creating another.");
          const id = randomUUID();
          const raw = "lmn_" + randomToken();
          const created = Date.now();
          db.prepare(
            "INSERT INTO api_tokens(id,userId,name,tokenHash,created,lastUsed) VALUES(?,?,?,?,?,NULL)",
          ).run(id, userId, name, hash(raw), created);
          return send(201, { id, name, token: raw, created, lastUsed: null });
        }
        if (req.method === "DELETE" && tokenId) {
          const result = db
            .prepare("DELETE FROM api_tokens WHERE id=? AND userId=?")
            .run(tokenId, userId);
          if (!result.changes) fail(404, "Token not found.");
          return send(200, { ok: true });
        }
        fail(405, "Use GET, POST or DELETE for API tokens.");
      }
      // Starts "Connect <OIDC_NAME> account". The client opens
      // /api/v1/oidc/start with this intent, so the bearer token never
      // goes into a URL.
      if (oidc && req.method === "POST" && path === "/api/v1/oidc/link") {
        const intent = randomToken();
        linkIntents.put(hash(intent), { userId }, 10 * 60000);
        return send(200, { intent });
      }
      if (req.method === "POST" && path === "/api/v1/public") {
        const b = await body();
        if (!b || !["status", "create", "revoke"].includes(b.action))
          fail(400, "Invalid public calendar request");
        if (b.action === "revoke")
          db.prepare("DELETE FROM public_calendars WHERE userId=?").run(userId);
        if (b.action === "create")
          db.prepare("INSERT OR IGNORE INTO public_calendars VALUES(?,?)")
            .run(userId, randomBytes(32).toString("hex"));
        const share = db.prepare("SELECT token FROM public_calendars WHERE userId=?").get(userId);
        const path = share ? "/public/" + share.token : null;
        return send(200, {
          active: !!share, path,
          url: path && publicUrl ? new URL(path, publicUrl).href : null,
        });
      }
      if (req.method === "POST" && path === "/api/v1/share") {
        const b = await body();
        if (
          !b ||
          typeof b.eventId !== "string" ||
          !["status", "create", "revoke"].includes(b.action)
        )
          fail(400, "Invalid share request");
        const event = db
          .prepare(
            "SELECT id FROM records WHERE userId=? AND kind='event' AND id=? AND deleted=0",
          )
          .get(userId, b.eventId);
        if (!event) fail(404, "Sync this event before sharing it.");
        if (b.action === "revoke")
          db.prepare("DELETE FROM shares WHERE userId=? AND eventId=?").run(
            userId,
            b.eventId,
          );
        if (b.action === "create")
          db.prepare("INSERT OR IGNORE INTO shares VALUES(?,?,?)").run(
            userId,
            b.eventId,
            randomBytes(32).toString("hex"),
          );
        const share = db
          .prepare("SELECT token FROM shares WHERE userId=? AND eventId=?")
          .get(userId, b.eventId);
        const sharePath = share ? "/s/" + share.token : null;
        return send(200, {
          active: !!share,
          path: sharePath,
          url:
            sharePath && publicUrl ? new URL(sharePath, publicUrl).href : null,
        });
      }
      // A small profile photo shown in the web app's top bar, as a data URL.
      if (path === "/api/v1/profile") {
        if (req.method === "POST") {
          const b = await body();
          if (!b || typeof b !== "object" || Array.isArray(b)) fail(400, "Invalid request");
          const hasPhoto = Object.hasOwn(b, "photo");
          const photo = b.photo;
          const hasUsername = Object.hasOwn(b, "username");
          const username = hasUsername ? validateUsername(b.username) : null;
          if (hasPhoto && photo !== null &&
            (typeof photo !== "string" || photo.length > 200000 ||
              !/^data:image\/(?:jpeg|png|webp);base64,[A-Za-z0-9+/=]+$/.test(photo)))
            fail(400, "Use a JPEG, PNG or WebP image under 150 KB.");
          if (hasPhoto && isLinked(userId))
            fail(409, `Change your photo in your ${oidc.name} account.`);
          if (hasUsername) {
            try {
              db.prepare("UPDATE users SET username=? WHERE id=?").run(username, userId);
            } catch (e) {
              if (e.message.includes("users.username")) fail(409, "That username is already taken.");
              throw e;
            }
          }
          if (hasPhoto) db.prepare(
            "INSERT INTO profiles(userId,photo) VALUES(?,?) ON CONFLICT(userId) DO UPDATE SET photo=excluded.photo",
          ).run(userId, photo);
        } else if (req.method !== "GET") fail(404, "Not found");
        else await refreshProfile(userId);
        const profile = db
          .prepare("SELECT photo,name FROM profiles WHERE userId=?")
          .get(userId);
        return send(200, {
          photo: profile?.photo ?? null,
          username: db.prepare("SELECT username FROM users WHERE id=?").get(userId).username,
          ...(oidc ? await (async () => {
            const link = db
              .prepare("SELECT refreshToken FROM identities WHERE issuer=? AND userId=?")
              .get(oidc.issuer, userId);
            return {
              name: profile?.name ?? null,
              linked: !!link,
              // A link made before lmnaide kept refresh tokens can't pick up
              // changes. The web app renews it with one sign-in round trip.
              renew: !!link && !link.refreshToken && (await oidcClient.offersRefresh()),
            };
          })() : {}),
        });
      }
      if (req.method === "POST" && path === "/api/v1/logout") {
        db.prepare("DELETE FROM sessions WHERE token=?").run(hash(token));
        return send(200, { ok: true });
      }
      if (req.method === "GET" && path === "/api/v1/history")
        return send(200, {
          history: db
            .prepare(
              "SELECT * FROM history WHERE userId=? ORDER BY created DESC LIMIT 200",
            )
            .all(userId)
            .map((r) => ({
              ...r,
              data: r.data ? JSON.parse(r.data) : null,
              userId: undefined,
            })),
        });
      // REST writes use the sync transaction in applySync, including history,
      // quotas, calendar deletion cascades and the version counter.
      const resource = path.match(
        /^\/api\/v1\/(calendars|events|task-lists)(?:\/([^/]+))?$/,
      );
      if (resource) {
        takeLimit(`api:${userId}`, 90);
        const kind =
          resource[1] === "calendars"
            ? "calendar"
            : resource[1] === "task-lists"
              ? "taskList"
              : "event";
        let id;
        try { id = resource[2] && decodeURIComponent(resource[2]); }
        catch { fail(400, "Invalid record ID"); }
        if (req.method === "GET") {
          if (id) return send(200, apiGet(userId, kind, id));
          const query = new URL(req.url, "http://localhost").searchParams;
          const cursor = Number(query.get("cursor") ?? 0);
          const limit = Number(query.get("limit") ?? 100);
          const calendarId = kind === "event" ? query.get("calendarId") : null;
          return send(200, apiList(userId, kind, { cursor, limit, calendarId }));
        }
        const updateMethod = kind === "taskList" ? "PUT" : "PATCH";
        if (!((req.method === "POST" && !id) ||
              ([updateMethod, "DELETE"].includes(req.method) && id)))
          fail(
            405,
            `Use GET, POST, ${updateMethod} or DELETE for this resource.`,
          );
        const input = await body();
        const result = apiMutate(userId, kind, req.method, id, input);
        return send(result.status, result.body);
      }
      if (req.method !== "POST" || path !== "/api/v1/sync")
        fail(404, "Not found");
      const b = await body();
      const result = applySync(userId, b);
      return send(result.status, result.body);
    } catch (error) {
      if (!res.headersSent)
        send(error.status || 500, {
          error: error.status ? error.message : "Server error",
          ...(error.operationId !== undefined ? { operationId: error.operationId } : {}),
        });
      if (!error.status) console.error(error);
    }
  });
  server.requestTimeout = 30000;
  server.headersTimeout = 15000;
  return {
    server,
    db,
    close: () =>
      new Promise((resolve) =>
        server.close(() => {
          db.close();
          resolve();
        }),
      ),
  };
}
if (process.argv[1] === fileURLToPath(import.meta.url)) {
  let app;
  try {
    app = createApp();
  } catch (error) {
    // Configuration mistakes print as plain instructions, without a stack trace.
    console.error(error.message);
    process.exit(1);
  }
  const port = Number(process.env.PORT || 3000);
  app.server.listen(port, process.env.HOST || "0.0.0.0", () =>
    console.log(`calendar server listening on ${port}`),
  );
  for (const signal of ["SIGINT", "SIGTERM"])
    process.on(signal, () => app.close().then(() => process.exit(0)));
}
