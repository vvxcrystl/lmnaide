// Remote Streamable HTTP MCP server and OAuth 2.1 authorization layer for
// lmnaide Calendar. Zero external dependencies (Node 24 built-ins only).
import { createHash, randomUUID, timingSafeEqual } from "node:crypto";
import { randomToken, s256 } from "./oidc.js";

const hash = (value) => createHash("sha256").update(value).digest("hex");

const SERVER_NAME = "lmnaide-calendar";
const SERVER_VERSION = "1.0.0";
const PROTOCOL_VERSIONS = ["2025-06-18", "2025-03-26", "2024-11-05"];
const DEFAULT_PROTOCOL = PROTOCOL_VERSIONS[0];

const ACCESS_TOKEN_TTL_MS = 3600 * 1000; // 1 hour
const REFRESH_TOKEN_TTL_MS = 90 * 86400 * 1000; // 90 days
const AUTH_REQUEST_TTL_MS = 15 * 60 * 1000; // 15 minutes
const AUTH_CODE_TTL_MS = 2 * 60 * 1000; // 2 minutes
const MAX_OAUTH_CLIENTS = 1000;
const MS_PER_DAY = 86400000;

const IMPORTANCE = ["LOW", "MEDIUM", "HIGH"];
const KINDS = ["EVENT", "TASK"];
const RECURRENCE = ["NONE", "DAILY", "WEEKDAYS", "WEEKLY", "MONTHLY", "YEARLY"];
const DATE_ONLY = /^\d{4}-\d{2}-\d{2}$/;
const INTEGER_STR = /^-?\d+$/;

class ToolError extends Error {
  constructor(message) {
    super(message);
    this.isToolError = true;
  }
}

export function initMcpSchema(db) {
  db.exec(`
    CREATE TABLE IF NOT EXISTS oauth_clients(
      clientId TEXT PRIMARY KEY,
      clientName TEXT NOT NULL,
      clientSecretHash TEXT,
      authMethod TEXT NOT NULL,
      redirectUris TEXT NOT NULL,
      created INTEGER NOT NULL
    );
    CREATE TABLE IF NOT EXISTS oauth_tokens(
      id TEXT PRIMARY KEY,
      clientId TEXT NOT NULL REFERENCES oauth_clients(clientId) ON DELETE CASCADE,
      userId TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
      scope TEXT NOT NULL,
      accessTokenHash TEXT UNIQUE NOT NULL,
      refreshTokenHash TEXT UNIQUE NOT NULL,
      accessExpires INTEGER NOT NULL,
      refreshExpires INTEGER NOT NULL,
      created INTEGER NOT NULL,
      lastUsed INTEGER
    );
    CREATE INDEX IF NOT EXISTS oauth_tokens_user ON oauth_tokens(userId, created DESC);
  `);
}

function escapeHtml(value) {
  return String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;")
    .replaceAll("'", "&#39;");
}

function parseCookies(header) {
  const cookies = {};
  if (!header) return cookies;
  for (const part of header.split(";")) {
    const eq = part.indexOf("=");
    if (eq < 0) continue;
    const key = part.slice(0, eq).trim();
    const val = part.slice(eq + 1).trim();
    if (key) cookies[key] = val;
  }
  return cookies;
}

function constantTimeHashEqual(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || a.length !== b.length) return false;
  return timingSafeEqual(Buffer.from(a, "utf8"), Buffer.from(b, "utf8"));
}

function validRedirectUri(raw) {
  if (typeof raw !== "string" || !raw || raw.length > 2000) return false;
  let url;
  try {
    url = new URL(raw);
  } catch {
    return false;
  }
  if (url.hash) return false;
  const proto = url.protocol.toLowerCase();
  if (proto === "https:") return true;
  if (proto === "http:") {
    return ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname.toLowerCase());
  }
  if (["javascript:", "data:", "vbscript:", "file:", "blob:", "about:"].includes(proto)) {
    return false;
  }
  return /^[a-z][a-z0-9+.-]*:$/.test(proto);
}

function validTimeZone(tz) {
  if (typeof tz !== "string" || !tz.trim()) return null;
  try {
    Intl.DateTimeFormat("en-US", { timeZone: tz.trim() });
    return tz.trim();
  } catch {
    throw new ToolError(`Unknown timeZone "${tz}". Use an IANA time zone like "America/Chicago" or "UTC".`);
  }
}

function defaultTimeZone() {
  return process.env.TZ || Intl.DateTimeFormat().resolvedOptions().timeZone || "UTC";
}

function formatIsoInZone(ms, timeZone) {
  if (typeof ms !== "number" || !Number.isFinite(ms)) return null;
  try {
    const d = new Date(ms);
    const parts = Object.fromEntries(
      new Intl.DateTimeFormat("en-CA", {
        timeZone,
        year: "numeric",
        month: "2-digit",
        day: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
        hourCycle: "h23",
      })
        .formatToParts(d)
        .filter((p) => p.type !== "literal")
        .map((p) => [p.type, p.value]),
    );
    // Compute the numeric UTC offset at this instant in timeZone.
    const wallUtc = Date.UTC(
      Number(parts.year),
      Number(parts.month) - 1,
      Number(parts.day),
      Number(parts.hour),
      Number(parts.minute),
      Number(parts.second),
    );
    const offsetMin = Math.round((wallUtc - Math.floor(ms / 1000) * 1000) / 60000);
    const sign = offsetMin >= 0 ? "+" : "-";
    const abs = Math.abs(offsetMin);
    const oh = String(Math.floor(abs / 60)).padStart(2, "0");
    const om = String(abs % 60).padStart(2, "0");
    return `${parts.year}-${parts.month}-${parts.day}T${parts.hour}:${parts.minute}:${parts.second}${sign}${oh}:${om}`;
  } catch {
    return null;
  }
}

function formatUtcDate(ms) {
  if (typeof ms !== "number" || !Number.isFinite(ms)) return null;
  return new Date(ms).toISOString().slice(0, 10);
}

// Convert wall-clock fields (year, month 1-12, day, hour, min, sec, ms) in a
// given IANA timeZone to epoch milliseconds.
function wallToEpochMs(year, month, day, hour, minute, second, milli, timeZone) {
  const guess = Date.UTC(year, month - 1, day, hour, minute, second, milli);
  if (timeZone === "UTC" || timeZone === "Etc/UTC") return guess;
  const offsetAt = (instant) => {
    const parts = Object.fromEntries(
      new Intl.DateTimeFormat("en-CA", {
        timeZone,
        year: "numeric",
        month: "2-digit",
        day: "2-digit",
        hour: "2-digit",
        minute: "2-digit",
        second: "2-digit",
        hourCycle: "h23",
      })
        .formatToParts(new Date(instant))
        .filter((p) => p.type !== "literal")
        .map((p) => [p.type, p.value]),
    );
    const asUtc = Date.UTC(
      Number(parts.year),
      Number(parts.month) - 1,
      Number(parts.day),
      Number(parts.hour),
      Number(parts.minute),
      Number(parts.second),
    );
    return asUtc - Math.floor(instant / 1000) * 1000;
  };
  const first = guess - offsetAt(guess);
  return guess - offsetAt(first);
}

function wallPartsInZone(ms, timeZone) {
  const parts = Object.fromEntries(
    new Intl.DateTimeFormat("en-CA", {
      timeZone,
      year: "numeric",
      month: "2-digit",
      day: "2-digit",
      hour: "2-digit",
      minute: "2-digit",
      second: "2-digit",
      hourCycle: "h23",
    })
      .formatToParts(new Date(ms))
      .filter((p) => p.type !== "literal")
      .map((p) => [p.type, Number(p.value)]),
  );
  return {
    year: parts.year,
    month: parts.month,
    day: parts.day,
    hour: parts.hour,
    minute: parts.minute,
    second: parts.second,
    milli: ((ms % 1000) + 1000) % 1000,
  };
}

function toMs(value, field = "time", timeZone = defaultTimeZone()) {
  if (typeof value === "boolean" || value == null) {
    throw new ToolError(`${field} must be epoch milliseconds or an ISO-8601 string.`);
  }
  if (typeof value === "number") {
    if (!Number.isFinite(value)) throw new ToolError(`${field} must be a finite number.`);
    return Math.trunc(value);
  }
  if (typeof value !== "string") {
    throw new ToolError(`${field} must be epoch milliseconds or an ISO-8601 string.`);
  }
  const text = value.trim();
  if (!text) throw new ToolError(`${field} is empty.`);
  if (INTEGER_STR.test(text)) return Number(text);
  if (DATE_ONLY.test(text)) {
    const [y, m, d] = text.split("-").map(Number);
    return Date.UTC(y, m - 1, d);
  }
  // Has explicit offset or Z?
  if (/(?:[Zz]|[+-]\d{2}:?\d{2})$/.test(text)) {
    const parsed = Date.parse(text);
    if (Number.isNaN(parsed)) {
      throw new ToolError(`Cannot read ${field} "${text}". Use epoch milliseconds, "2026-12-18", or "2026-12-18T06:30:00Z".`);
    }
    return parsed;
  }
  // Floating local ISO datetime without offset: interpret in timeZone.
  const m = text.match(/^(\d{4})-(\d{2})-(\d{2})[T ](\d{2}):(\d{2})(?::(\d{2})(?:\.(\d{1,3}))?)?$/);
  if (!m) {
    throw new ToolError(`Cannot read ${field} "${text}". Use epoch milliseconds, "2026-12-18", or "2026-12-18T06:30:00".`);
  }
  return wallToEpochMs(
    Number(m[1]),
    Number(m[2]),
    Number(m[3]),
    Number(m[4]),
    Number(m[5]),
    Number(m[6] || 0),
    Number((m[7] || "0").padEnd(3, "0")),
    timeZone,
  );
}

function toEpochDays(value, field = "recurrenceUntil") {
  if (typeof value === "boolean" || value == null) {
    throw new ToolError(`${field} must be epoch days or a date string.`);
  }
  if (typeof value === "number") {
    if (!Number.isFinite(value)) throw new ToolError(`${field} must be a finite number.`);
    return Math.trunc(value);
  }
  if (typeof value === "string" && INTEGER_STR.test(value.trim())) {
    return Number(value.trim());
  }
  return Math.floor(toMs(value, field, "UTC") / MS_PER_DAY);
}

function minutesList(value, field = "reminders") {
  if (!Array.isArray(value)) throw new ToolError(`${field} must be an array of minute offsets.`);
  const out = [];
  for (const item of value) {
    if (typeof item !== "number" || !Number.isInteger(item)) {
      throw new ToolError(`${field} must contain integers.`);
    }
    if (item < 0 || item > 525600) {
      throw new ToolError(`${field} offsets must be between 0 and 525600 minutes.`);
    }
    out.push(item);
  }
  return out;
}

function calendarView(record) {
  const data = record.data || {};
  return {
    id: record.id,
    version: record.version,
    name: data.name ?? null,
    color: data.color ?? null,
    visible: data.visible ?? true,
    defaultImportance: data.defaultImportance ?? null,
    defaultReminders: data.defaultReminders ?? null,
    keywords: data.keywords ?? "",
    deleted: Boolean(record.deleted),
  };
}

function eventView(record, timeZone) {
  const data = record.data || {};
  const start = data.start;
  const end = data.end;
  const fmt = data.allDay ? formatUtcDate : (ms) => formatIsoInZone(ms, timeZone);
  return {
    id: record.id,
    version: record.version,
    calendarId: data.calendarId ?? null,
    title: data.title ?? "",
    start,
    end,
    startIso: fmt(start),
    endIso: fmt(end),
    allDay: Boolean(data.allDay),
    importance: data.importance ?? null,
    reminders: data.reminders || [],
    location: data.location || "",
    description: data.description || "",
    kind: data.kind ?? "EVENT",
    taskListId: data.taskListId ?? null,
    recurrence: data.recurrence ?? "NONE",
    recurrenceUntil: data.recurrenceUntil ?? null,
    color: data.color ?? null,
    createdProgrammatically: Boolean(data.createdProgrammatically),
    deleted: Boolean(record.deleted),
  };
}

function eventBound(value, field, timeZone) {
  if (value == null || value === "") return [null, null];
  let input = value;
  if (typeof value === "string" && DATE_ONLY.test(value.trim())) {
    const suffix = field === "startBefore" ? "T23:59:59.999" : "T00:00:00";
    input = value.trim() + suffix;
  }
  const instant = toMs(input, field, timeZone);
  const w = wallPartsInZone(instant, timeZone);
  const floating = Date.UTC(w.year, w.month - 1, w.day, w.hour, w.minute, w.second, w.milli);
  return [instant, floating];
}

function occurrenceViews(record, lower, upper, timeZone) {
  const data = record.data || {};
  const rule = data.recurrence;
  if (lower == null || upper == null || !rule || rule === "NONE") {
    if ((lower == null || data.start >= lower) && (upper == null || data.start <= upper)) {
      return [eventView(record, timeZone)];
    }
    return [];
  }
  const zone = data.allDay ? "UTC" : timeZone;
  const base = wallPartsInZone(data.start, zone);
  const duration = data.end - data.start;
  const lowerWall = wallPartsInZone(lower, zone);
  const upperWall = wallPartsInZone(upper, zone);
  const baseDay = Math.floor(Date.UTC(base.year, base.month - 1, base.day) / MS_PER_DAY);
  const firstDay = Math.max(baseDay, Math.floor(Date.UTC(lowerWall.year, lowerWall.month - 1, lowerWall.day) / MS_PER_DAY));
  const lastDay = Math.floor(Date.UTC(upperWall.year, upperWall.month - 1, upperWall.day) / MS_PER_DAY);
  const skipped = new Set(data.exceptions || []);
  const until = data.recurrenceUntil;
  const baseWeekday = new Date(Date.UTC(base.year, base.month - 1, base.day)).getUTCDay();

  const out = [];
  const span = Math.min(lastDay - firstDay, 3650); // cap at 10 years per query
  for (let offset = 0; offset <= span; offset++) {
    const dayIndex = firstDay + offset;
    if (until != null && dayIndex > until) break;
    if (skipped.has(dayIndex)) continue;
    const d = new Date(dayIndex * MS_PER_DAY);
    const dow = d.getUTCDay(); // 0=Sun..6=Sat
    const matches =
      rule === "DAILY" ||
      (rule === "WEEKDAYS" && dow >= 1 && dow <= 5) ||
      (rule === "WEEKLY" && dow === baseWeekday) ||
      (rule === "MONTHLY" && d.getUTCDate() === base.day) ||
      (rule === "YEARLY" && d.getUTCMonth() + 1 === base.month && d.getUTCDate() === base.day);
    if (!matches) continue;
    const start = wallToEpochMs(
      d.getUTCFullYear(),
      d.getUTCMonth() + 1,
      d.getUTCDate(),
      base.hour,
      base.minute,
      base.second,
      base.milli,
      zone,
    );
    if (start >= lower && start <= upper) {
      const end = start + duration;
      const view = eventView({ ...record, data: { ...data, start, end } }, timeZone);
      view.seriesStart = data.start;
      out.push(view);
    }
  }
  return out;
}

// ---------- tool schemas ----------

const READ_ONLY = { readOnlyHint: true, openWorldHint: false };
const WRITE = { readOnlyHint: false, destructiveHint: false, openWorldHint: false };
const DESTRUCTIVE = { readOnlyHint: false, destructiveHint: true, openWorldHint: false };

const ID_SCHEMA = { type: "string", description: "Record id." };
const VERSION_SCHEMA = {
  type: "integer",
  description: "Current record version. Omit to fetch it automatically before writing.",
};
const TIME_SCHEMA = {
  type: ["integer", "string"],
  description:
    'Epoch milliseconds (integer) or an ISO-8601 string. A string with an offset or Z is parsed as that instant; a date-only string like "2026-12-18" means UTC midnight.',
};
const CALENDAR_ID_SCHEMA = { type: "string", description: 'Calendar id, e.g. "personal".' };
const CALENDAR_NAME_SCHEMA = {
  type: "string",
  description: "Calendar name instead of an id; resolved to its id (must be unique).",
};
const IMPORTANCE_SCHEMA = {
  type: ["string", "null"],
  enum: ["LOW", "MEDIUM", "HIGH", null],
  description:
    "Event importance. On create_event, omit it to inherit the calendar's defaultImportance, or pass null for no importance. On update_event, omit it to keep the current importance.",
};
const REMINDERS_SCHEMA = {
  type: "array",
  items: { type: "integer" },
  description:
    "Notification offsets in minutes before the start (0-525600). On create_event, omit it to inherit the calendar's defaultReminders, or pass [] for no notifications. On update_event, omit it to keep the current reminders.",
};
const COLOR_SCHEMA = {
  type: ["integer", "null"],
  description: "Signed 32-bit ARGB colour, or null for the calendar colour.",
};
const RECURRENCE_SCHEMA = {
  type: "string",
  enum: RECURRENCE,
  description: "Recurrence rule.",
};
const RECURRENCE_UNTIL_SCHEMA = {
  type: ["integer", "string"],
  description: 'End of recurrence: epoch days (integer) or a date string like "2027-01-31".',
};
const TIMEZONE_SCHEMA = {
  type: "string",
  description: 'Optional IANA time zone (e.g. "America/Chicago") for formatting and interpreting floating times.',
};

const EVENT_PROPERTIES = {
  calendarId: CALENDAR_ID_SCHEMA,
  calendarName: CALENDAR_NAME_SCHEMA,
  title: { type: "string", description: "Event title (up to 1000 characters)." },
  start: TIME_SCHEMA,
  end: TIME_SCHEMA,
  allDay: { type: "boolean", description: "All-day (floating) event. Default false." },
  description: { type: "string", description: "Event notes (up to 20000 characters)." },
  location: { type: "string", description: "Event location (up to 2000 characters)." },
  importance: IMPORTANCE_SCHEMA,
  reminders: REMINDERS_SCHEMA,
  kind: { type: "string", enum: KINDS, description: "EVENT or TASK." },
  taskListId: {
    type: ["string", "null"],
    description: "Task list id for TASK events, or null for no list.",
  },
  recurrence: RECURRENCE_SCHEMA,
  recurrenceUntil: RECURRENCE_UNTIL_SCHEMA,
  color: COLOR_SCHEMA,
  timeZone: TIMEZONE_SCHEMA,
};

const TOOLS = [
  {
    name: "list_calendars",
    description:
      "List every calendar in the account. Each has id, name, color, visible, defaultImportance, defaultReminders and version.",
    inputSchema: { type: "object", properties: {} },
    annotations: READ_ONLY,
  },
  {
    name: "list_events",
    description:
      "List events in the account. Pass both startAfter and startBefore to expand repeating events into individual occurrences. " +
      "Date pairs include both full days. Occurrence IDs refer to the entire series. All-day dates have no time zone and endIso is exclusive. " +
      "Filter by calendar (id or name), startAfter/startBefore (inclusive bounds), and a case-insensitive text query over title, description and location.",
    inputSchema: {
      type: "object",
      properties: {
        calendarId: CALENDAR_ID_SCHEMA,
        calendarName: CALENDAR_NAME_SCHEMA,
        startAfter: { ...TIME_SCHEMA, description: "Only events starting at or after this moment." },
        startBefore: { ...TIME_SCHEMA, description: "Only events starting at or before this moment." },
        query: { type: "string", description: "Case-insensitive text to find in title, description or location." },
        timeZone: TIMEZONE_SCHEMA,
      },
    },
    annotations: READ_ONLY,
  },
  {
    name: "get_event",
    description: "Fetch one event by id, with ISO times or all-day dates (exclusive end).",
    inputSchema: {
      type: "object",
      required: ["id"],
      properties: { id: ID_SCHEMA, timeZone: TIMEZONE_SCHEMA },
    },
    annotations: READ_ONLY,
  },
  {
    name: "create_event",
    description:
      "Create an event. calendarId or calendarName plus title and start are required. " +
      "A date-only start with allDay true is UTC midnight; the end then defaults to start + 1 day. " +
      "Omit reminders or importance to inherit the calendar's defaultReminders or defaultImportance; " +
      "pass reminders: [] or importance: null to override them. " +
      "Pass a stable id to make retries safe (a repeated id returns a conflict).",
    inputSchema: {
      type: "object",
      required: ["title", "start"],
      properties: {
        ...EVENT_PROPERTIES,
        id: { type: "string", description: "Optional stable id for the new event." },
      },
    },
    annotations: WRITE,
  },
  {
    name: "update_event",
    description:
      "Update fields on an existing event. Any subset of fields may be sent; omitted reminders and " +
      "importance keep their current values, while reminders: [] and importance: null clear them. The current version is " +
      "fetched automatically when version is omitted; a stale version is rejected.",
    inputSchema: {
      type: "object",
      required: ["id"],
      properties: { id: ID_SCHEMA, version: VERSION_SCHEMA, ...EVENT_PROPERTIES },
    },
    annotations: WRITE,
  },
  {
    name: "delete_event",
    description: "Delete an event. The current version is fetched automatically when version is omitted.",
    inputSchema: {
      type: "object",
      required: ["id"],
      properties: { id: ID_SCHEMA, version: VERSION_SCHEMA },
    },
    annotations: DESTRUCTIVE,
  },
  {
    name: "create_calendar",
    description: "Create a calendar. name is required; id is optional (the server generates a UUID otherwise).",
    inputSchema: {
      type: "object",
      required: ["name"],
      properties: {
        id: { type: "string", description: "Optional stable id (1-200 characters)." },
        name: { type: "string", description: "Calendar name (1-200 non-blank characters)." },
        color: COLOR_SCHEMA,
        visible: { type: "boolean", description: "Whether the calendar shows in clients. Default true." },
        keywords: {
          type: ["string", "array"],
          items: { type: "string" },
          description: "Keywords for automatic import matching (comma-separated string or array of strings).",
        },
        defaultImportance: IMPORTANCE_SCHEMA,
        defaultReminders: {
          ...REMINDERS_SCHEMA,
          description: "Default reminder minutes for new events; omit for device defaults.",
        },
      },
    },
    annotations: WRITE,
  },
  {
    name: "update_calendar",
    description:
      "Update a calendar: rename it, toggle visible, change colour, keywords or defaults. " +
      "The current version is fetched automatically when version is omitted.",
    inputSchema: {
      type: "object",
      required: ["id"],
      properties: {
        id: ID_SCHEMA,
        version: VERSION_SCHEMA,
        name: { type: "string", description: "New calendar name." },
        color: COLOR_SCHEMA,
        visible: { type: "boolean", description: "Whether the calendar shows in clients." },
        keywords: {
          type: ["string", "array"],
          items: { type: "string" },
        },
        defaultImportance: IMPORTANCE_SCHEMA,
        defaultReminders: { ...REMINDERS_SCHEMA, description: "Default reminder minutes for new events." },
      },
    },
    annotations: WRITE,
  },
];

// ---------- HTML pages for OAuth authorize / consent ----------

function renderPage({ title, body }) {
  return `<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>${escapeHtml(title)} – lmnaide Calendar</title>
<style>
  :root {
    --bg: #f8fafd;
    --surface: #ffffff;
    --ink: #1f1f1f;
    --muted: #444746;
    --border: #c4c7c5;
    --primary: #0b57d0;
    --on-primary: #ffffff;
    --error: #b3261e;
    --error-bg: #fce8e6;
    --surface-low: #f0f4f9;
  }
  @media (prefers-color-scheme: dark) {
    :root {
      --bg: #131314;
      --surface: #1e1f20;
      --ink: #e3e3e3;
      --muted: #c4c7c5;
      --border: #444746;
      --primary: #a8c7fa;
      --on-primary: #062e6f;
      --error: #f2b8b5;
      --error-bg: #3b1d1b;
      --surface-low: #282a2c;
    }
  }
  * { box-sizing: border-box; }
  body {
    margin: 0;
    min-height: 100vh;
    display: flex;
    align-items: center;
    justify-content: center;
    padding: 20px;
    background: var(--bg);
    color: var(--ink);
    font-family: "Google Sans Flex", "Google Sans", system-ui, -apple-system, sans-serif;
    font-size: 15px;
    line-height: 1.5;
  }
  .card {
    width: 100%;
    max-width: 420px;
    background: var(--surface);
    border: 1px solid var(--border);
    border-radius: 24px;
    padding: 28px 24px;
  }
  .brand {
    font-size: 14px;
    font-weight: 500;
    color: var(--muted);
    margin: 0 0 8px;
  }
  h1 {
    font-size: 22px;
    font-weight: 400;
    line-height: 1.3;
    margin: 0 0 12px;
  }
  p {
    margin: 0 0 16px;
    color: var(--muted);
  }
  .account {
    background: var(--surface-low);
    border-radius: 12px;
    padding: 12px 14px;
    margin-bottom: 16px;
    font-size: 14px;
    color: var(--ink);
  }
  .account small {
    display: block;
    color: var(--muted);
    font-size: 13px;
  }
  .error {
    background: var(--error-bg);
    color: var(--error);
    border-radius: 12px;
    padding: 10px 14px;
    margin-bottom: 16px;
    font-size: 14px;
  }
  label {
    display: block;
    font-size: 13px;
    font-weight: 500;
    color: var(--muted);
    margin: 0 0 6px;
  }
  input[type="email"], input[type="password"] {
    width: 100%;
    padding: 11px 14px;
    margin-bottom: 14px;
    border: 1px solid var(--border);
    border-radius: 12px;
    background: var(--surface);
    color: var(--ink);
    font: inherit;
  }
  .btn {
    display: inline-flex;
    align-items: center;
    justify-content: center;
    width: 100%;
    min-height: 44px;
    padding: 10px 20px;
    border-radius: 999px;
    border: 1px solid transparent;
    font: inherit;
    font-size: 14px;
    font-weight: 500;
    text-decoration: none;
    cursor: pointer;
  }
  .btn-primary {
    background: var(--primary);
    color: var(--on-primary);
  }
  .btn-secondary {
    background: transparent;
    color: var(--ink);
    border-color: var(--border);
  }
  .actions {
    display: flex;
    gap: 10px;
    margin-top: 20px;
  }
  .actions form { flex: 1; }
  .divider {
    text-align: center;
    color: var(--muted);
    font-size: 13px;
    margin: 16px 0;
  }
  ul {
    margin: 0 0 16px;
    padding-left: 20px;
    color: var(--muted);
    font-size: 14px;
  }
  li { margin-bottom: 6px; }
</style>
</head>
<body>
  <main class="card">
    <p class="brand">lmnaide Calendar</p>
    ${body}
  </main>
</body>
</html>`;
}

// ---------- factory ----------

export function createMcpHandler({
  db,
  oidc,
  passwordLogin,
  publicUrl,
  takeLimit,
  clientIpKey,
  verifyPassword,
  api,
}) {
  const shortLived = () => {
    const map = new Map();
    return {
      put(key, value, ttl) {
        const now = Date.now();
        if (map.size >= 10000) {
          for (const [k, v] of map) if (v.expires < now || map.size >= 10000) map.delete(k);
        }
        map.set(key, { ...value, expires: now + ttl });
      },
      get(key) {
        const value = map.get(key);
        if (!value) return null;
        if (value.expires < Date.now()) {
          map.delete(key);
          return null;
        }
        return value;
      },
      take(key) {
        const value = map.get(key);
        map.delete(key);
        return value && value.expires >= Date.now() ? value : null;
      },
      delete(key) {
        map.delete(key);
      },
    };
  };

  const oauthRequests = shortLived();
  const oauthCodes = shortLived();

  const originFor = (req) => {
    if (publicUrl) return publicUrl;
    const host = req.headers.host || "localhost";
    const proto = req.socket.encrypted ? "https" : "http";
    return `${proto}://${host}`;
  };

  const setCors = (res) => {
    res.setHeader("Access-Control-Allow-Origin", "*");
    res.setHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
    res.setHeader(
      "Access-Control-Allow-Headers",
      "Authorization, Content-Type, Accept, MCP-Protocol-Version, Mcp-Session-Id",
    );
    res.setHeader("Access-Control-Expose-Headers", "Mcp-Session-Id, WWW-Authenticate");
    res.setHeader("Cross-Origin-Resource-Policy", "cross-origin");
  };

  const sendJson = (res, status, data, extraHeaders = {}) => {
    res.writeHead(status, {
      "Content-Type": "application/json",
      "Cache-Control": "no-store",
      ...extraHeaders,
    });
    res.end(JSON.stringify(data));
  };

  const sendHtml = (res, status, html, extraHeaders = {}) => {
    res.writeHead(status, {
      "Content-Type": "text/html; charset=utf-8",
      "Cache-Control": "no-store",
      "Content-Security-Policy": "default-src 'none'; style-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'",
      "X-Frame-Options": "DENY",
      ...extraHeaders,
    });
    res.end(html);
  };

  const readRawBody = async (req, limit = 1024 * 1024) => {
    let size = 0;
    const chunks = [];
    for await (const chunk of req) {
      size += chunk.length;
      if (size > limit) {
        throw Object.assign(new Error("Request too large"), { status: 413 });
      }
      chunks.push(chunk);
    }
    return Buffer.concat(chunks).toString("utf8");
  };

  const readJsonOrForm = async (req) => {
    const raw = await readRawBody(req);
    const ct = String(req.headers["content-type"] || "").toLowerCase();
    if (ct.includes("application/x-www-form-urlencoded")) {
      return Object.fromEntries(new URLSearchParams(raw));
    }
    try {
      const parsed = JSON.parse(raw || "{}");
      if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) {
        throw Object.assign(new Error("Invalid request body"), { status: 400 });
      }
      return parsed;
    } catch (e) {
      if (e.status) throw e;
      throw Object.assign(new Error("Invalid JSON"), { status: 400 });
    }
  };

  const oauthCookie = (value, maxAge, origin) =>
    `lmnaide_oauth=${value}; Path=/; Max-Age=${maxAge}; HttpOnly; SameSite=Lax` +
    (origin.startsWith("https:") ? "; Secure" : "");

  const redirectWithParams = (res, baseUri, params, extraHeaders = {}) => {
    const url = new URL(baseUri);
    for (const [k, v] of Object.entries(params)) {
      if (v != null && v !== "") url.searchParams.set(k, String(v));
    }
    res.writeHead(302, {
      Location: url.href,
      "Cache-Control": "no-store",
      ...extraHeaders,
    });
    res.end();
  };

  // Used by src.js OIDC start/callback when client=oauth.
  const verifyOAuthBrowser = (reqId, req) => {
    if (!reqId) return null;
    const entry = oauthRequests.get(reqId);
    if (!entry) return null;
    const cookie = parseCookies(req.headers.cookie).lmnaide_oauth;
    if (!cookie || !constantTimeHashEqual(hash(cookie), entry.browserHash)) return null;
    return entry;
  };

  const attachOAuthUser = (reqId, userId, error = null) => {
    const entry = oauthRequests.get(reqId);
    if (!entry) return false;
    if (error) {
      entry.error = error;
    } else {
      entry.userId = userId;
      entry.error = null;
    }
    return true;
  };

  // ---------- Calendar tool execution ----------

  const allCalendars = (userId) => {
    const records = [];
    let cursor = 0;
    for (let i = 0; i < 1000; i++) {
      const page = api.list(userId, "calendar", { cursor, limit: 500 });
      records.push(...page.records);
      if (!page.more || page.nextCursor <= cursor) break;
      cursor = page.nextCursor;
    }
    return records;
  };

  const allEvents = (userId, calendarId = null) => {
    const records = [];
    let cursor = 0;
    for (let i = 0; i < 1000; i++) {
      const page = api.list(userId, "event", { cursor, limit: 500, calendarId });
      records.push(...page.records);
      if (!page.more || page.nextCursor <= cursor) break;
      cursor = page.nextCursor;
    }
    return records;
  };

  const resolveCalendar = (userId, args) => {
    if (args.calendarId) return String(args.calendarId);
    const name = String(args.calendarName || "").trim();
    if (!name) throw new ToolError("Provide calendarId or calendarName.");
    const records = allCalendars(userId);
    const matches = records.filter(
      (c) => String(c.data?.name || "").trim().toLowerCase() === name.toLowerCase(),
    );
    if (!matches.length) {
      const names = records.map((c) => c.data?.name).filter(Boolean).join(", ") || "none";
      throw new ToolError(`No calendar named "${name}". Existing calendars: ${names}.`);
    }
    if (matches.length > 1) {
      const ids = matches.map((c) => c.id).join(", ");
      throw new ToolError(`Several calendars are named "${name}" (${ids}); use calendarId instead.`);
    }
    return String(matches[0].id);
  };

  const requireId = (args) => {
    const id = String(args.id || "").trim();
    if (!id) throw new ToolError("id is required.");
    return id;
  };

  const requireVersion = (userId, kind, id, args) => {
    if (args.version == null || args.version === "") {
      const record = api.get(userId, kind, id);
      return record.version;
    }
    if (typeof args.version !== "number" || !Number.isInteger(args.version)) {
      throw new ToolError("version must be an integer; omit it to fetch the current one.");
    }
    return args.version;
  };

  const buildEventPayload = (userId, args, creating, timeZone) => {
    const body = {};
    if (args.calendarId || args.calendarName) {
      body.calendarId = resolveCalendar(userId, args);
    }
    if (creating && !body.calendarId) {
      throw new ToolError("Provide calendarId or calendarName.");
    }
    for (const key of ["title", "description", "location"]) {
      if (args[key] != null) body[key] = String(args[key]);
    }
    if (creating && !String(body.title || "").trim()) {
      throw new ToolError("title is required.");
    }
    if (args.allDay != null) body.allDay = Boolean(args.allDay);
    const allDay = Boolean(body.allDay);
    const hasStart = args.start != null && args.start !== "";
    const hasEnd = args.end != null && args.end !== "";
    if (hasStart) body.start = toMs(args.start, "start", allDay ? "UTC" : timeZone);
    if (hasEnd) body.end = toMs(args.end, "end", allDay ? "UTC" : timeZone);
    else if (creating && hasStart && allDay) body.end = body.start + MS_PER_DAY;
    if (creating) {
      if (!hasStart) throw new ToolError("start is required.");
      if (body.end === undefined) {
        throw new ToolError("end is required unless allDay is true (then it defaults to start + 1 day).");
      }
    }
    if (Object.hasOwn(args, "importance")) {
      const value = args.importance;
      if (value == null || value === "") body.importance = null;
      else if (IMPORTANCE.includes(value)) body.importance = value;
      else throw new ToolError("importance must be LOW, MEDIUM, HIGH, or null.");
    }
    if (Object.hasOwn(args, "kind") && args.kind != null) {
      if (!KINDS.includes(args.kind)) throw new ToolError("kind must be EVENT or TASK.");
      body.kind = args.kind;
    }
    if (Object.hasOwn(args, "recurrence") && args.recurrence != null) {
      if (!RECURRENCE.includes(args.recurrence)) {
        throw new ToolError(`recurrence must be one of ${RECURRENCE.join(", ")}.`);
      }
      body.recurrence = args.recurrence;
    }
    if (Object.hasOwn(args, "recurrenceUntil")) {
      const value = args.recurrenceUntil;
      body.recurrenceUntil = value == null || value === "" ? null : toEpochDays(value);
    }
    if (Object.hasOwn(args, "reminders") && args.reminders != null) {
      body.reminders = minutesList(args.reminders, "reminders");
    }
    if (Object.hasOwn(args, "taskListId")) {
      const value = args.taskListId;
      if (value == null || value === "") body.taskListId = null;
      else if (typeof value === "string" && value.length <= 200) body.taskListId = value;
      else throw new ToolError("taskListId must be a non-empty string up to 200 characters, or null.");
    }
    if (Object.hasOwn(args, "color")) {
      const value = args.color;
      if (value == null || value === "") body.color = null;
      else if (typeof value === "number" && Number.isInteger(value)) body.color = value;
      else throw new ToolError("color must be a signed 32-bit ARGB integer or null.");
    }
    return body;
  };

  const buildCalendarPayload = (args, creating) => {
    const body = {};
    if (args.name != null) {
      const name = String(args.name);
      if (!name.trim()) throw new ToolError("name must not be blank.");
      body.name = name;
    } else if (creating) {
      throw new ToolError("name is required.");
    }
    if (Object.hasOwn(args, "color")) {
      const value = args.color;
      if (value == null || value === "") body.color = -13388167;
      else if (typeof value === "number" && Number.isInteger(value)) body.color = value;
      else throw new ToolError("color must be a signed 32-bit ARGB integer or null.");
    }
    if (Object.hasOwn(args, "visible") && args.visible != null) {
      body.visible = Boolean(args.visible);
    }
    if (Object.hasOwn(args, "keywords") && args.keywords != null) {
      if (typeof args.keywords === "string") body.keywords = args.keywords;
      else if (Array.isArray(args.keywords) && args.keywords.every((k) => typeof k === "string")) {
        body.keywords = args.keywords.join(", ");
      } else {
        throw new ToolError("keywords must be a string or an array of strings.");
      }
    }
    if (Object.hasOwn(args, "defaultImportance")) {
      const value = args.defaultImportance;
      if (value == null || value === "") body.defaultImportance = null;
      else if (IMPORTANCE.includes(value)) body.defaultImportance = value;
      else throw new ToolError("defaultImportance must be LOW, MEDIUM, HIGH, or null.");
    }
    if (Object.hasOwn(args, "defaultReminders")) {
      const value = args.defaultReminders;
      body.defaultReminders = value == null ? undefined : minutesList(value, "defaultReminders");
    }
    return body;
  };

  const runTool = (userId, name, args) => {
    if (!args || typeof args !== "object" || Array.isArray(args)) {
      throw new ToolError("arguments must be an object.");
    }
    const timeZone = validTimeZone(args.timeZone) || defaultTimeZone();
    switch (name) {
      case "list_calendars":
        return { calendars: allCalendars(userId).map(calendarView) };
      case "list_events": {
        const calendarId =
          args.calendarId || args.calendarName ? resolveCalendar(userId, args) : null;
        const [localAfter, afterMs] = eventBound(args.startAfter, "startAfter", timeZone);
        const [localBefore, beforeMs] = eventBound(args.startBefore, "startBefore", timeZone);
        const needle = String(args.query || "").trim().toLowerCase();
        const events = [];
        for (const record of allEvents(userId, calendarId)) {
          const data = record.data || {};
          if (typeof data.start !== "number") continue;
          if (needle) {
            const haystack = `${data.title || ""} ${data.description || ""} ${data.location || ""}`.toLowerCase();
            if (!haystack.includes(needle)) continue;
          }
          const [lower, upper] = data.allDay ? [afterMs, beforeMs] : [localAfter, localBefore];
          events.push(...occurrenceViews(record, lower, upper, timeZone));
        }
        events.sort((a, b) => a.start - b.start || (a.end || 0) - (b.end || 0) || String(a.title || "").localeCompare(String(b.title || "")));
        return { count: events.length, events, timeZone };
      }
      case "get_event": {
        const id = requireId(args);
        return eventView(api.get(userId, "event", id), timeZone);
      }
      case "create_event": {
        const body = buildEventPayload(userId, args, true, timeZone);
        if (args.id != null && args.id !== "") body.id = String(args.id);
        return eventView(api.mutate(userId, "event", "POST", null, body).body, timeZone);
      }
      case "update_event": {
        const id = requireId(args);
        const body = buildEventPayload(userId, args, false, timeZone);
        body.version = requireVersion(userId, "event", id, args);
        return eventView(api.mutate(userId, "event", "PATCH", id, body).body, timeZone);
      }
      case "delete_event": {
        const id = requireId(args);
        const existing = api.get(userId, "event", id);
        const version =
          args.version == null || args.version === ""
            ? existing.version
            : requireVersion(userId, "event", id, args);
        const result = api.mutate(userId, "event", "DELETE", id, { version }).body;
        return {
          id,
          deleted: true,
          version: result?.version ?? null,
          title: existing.data?.title ?? null,
        };
      }
      case "create_calendar": {
        const body = buildCalendarPayload(args, true);
        if (args.id != null && args.id !== "") body.id = String(args.id);
        return calendarView(api.mutate(userId, "calendar", "POST", null, body).body);
      }
      case "update_calendar": {
        const id = requireId(args);
        const body = buildCalendarPayload(args, false);
        body.version = requireVersion(userId, "calendar", id, args);
        return calendarView(api.mutate(userId, "calendar", "PATCH", id, body).body);
      }
      default:
        throw new ToolError(`Unknown tool "${name}". Available: ${TOOLS.map((t) => t.name).join(", ")}.`);
    }
  };

  // ---------- JSON-RPC handler ----------

  const handleJsonRpc = (userId, msg) => {
    if (!msg || typeof msg !== "object" || Array.isArray(msg) || msg.jsonrpc !== "2.0" || typeof msg.method !== "string") {
      return {
        jsonrpc: "2.0",
        id: msg?.id ?? null,
        error: { code: -32600, message: "Invalid JSON-RPC request." },
      };
    }
    const isNotification = !Object.hasOwn(msg, "id");
    const params = msg.params && typeof msg.params === "object" ? msg.params : {};
    const ok = (result) => (isNotification ? null : { jsonrpc: "2.0", id: msg.id, result });
    const rpcErr = (code, message) =>
      isNotification ? null : { jsonrpc: "2.0", id: msg.id, error: { code, message } };

    switch (msg.method) {
      case "initialize": {
        const requested = params.protocolVersion;
        const protocolVersion = PROTOCOL_VERSIONS.includes(requested) ? requested : DEFAULT_PROTOCOL;
        return ok({
          protocolVersion,
          capabilities: { tools: { listChanged: false } },
          serverInfo: { name: SERVER_NAME, version: SERVER_VERSION },
          instructions:
            "Read and write calendars and events on lmnaide Calendar. " +
            "Call list_calendars before creating events so you can pass a real calendarId. " +
            "Dates are epoch milliseconds; ISO-8601 strings are also accepted.",
        });
      }
      case "notifications/initialized":
      case "initialized":
      case "notifications/cancelled":
        return ok({});
      case "ping":
        return ok({});
      case "tools/list":
        return ok({ tools: TOOLS });
      case "tools/call": {
        const toolName = params.name;
        const toolArgs = params.arguments ?? {};
        try {
          const payload = runTool(userId, toolName, toolArgs);
          return ok({
            content: [{ type: "text", text: JSON.stringify(payload, null, 2) }],
          });
        } catch (err) {
          const message = err.isToolError || err.status ? err.message : "Tool execution failed.";
          return ok({
            content: [{ type: "text", text: `Error: ${message}` }],
            isError: true,
          });
        }
      }
      default:
        return rpcErr(-32601, `Method not found: ${msg.method}`);
    }
  };

  // ---------- OAuth client authentication ----------

  const authenticateOAuthClient = (req, params) => {
    let clientId = typeof params.client_id === "string" ? params.client_id : "";
    let clientSecret = typeof params.client_secret === "string" ? params.client_secret : "";
    const auth = req.headers.authorization || "";
    if (auth.startsWith("Basic ")) {
      try {
        const decoded = Buffer.from(auth.slice(6).trim(), "base64").toString("utf8");
        const colon = decoded.indexOf(":");
        if (colon >= 0) {
          clientId = decodeURIComponent(decoded.slice(0, colon));
          clientSecret = decodeURIComponent(decoded.slice(colon + 1));
        }
      } catch {
        return null;
      }
    }
    if (!clientId) return null;
    const client = db.prepare("SELECT * FROM oauth_clients WHERE clientId=?").get(clientId);
    if (!client) return null;
    if (client.authMethod !== "none") {
      if (!clientSecret || !client.clientSecretHash) return null;
      if (!constantTimeHashEqual(hash(clientSecret), client.clientSecretHash)) return null;
    }
    return client;
  };

  // ---------- Bearer token authentication for /mcp ----------

  const authenticateMcpToken = (req) => {
    const auth = req.headers.authorization || "";
    const match = auth.match(/^Bearer\s+(\S+)$/i);
    if (!match) return null;
    const tokenHash = hash(match[1]);
    const now = Date.now();
    const oauthRow = db
      .prepare("SELECT id,userId,lastUsed FROM oauth_tokens WHERE accessTokenHash=? AND accessExpires>?")
      .get(tokenHash, now);
    if (oauthRow) {
      if (!oauthRow.lastUsed || now - oauthRow.lastUsed >= 60000) {
        db.prepare("UPDATE oauth_tokens SET lastUsed=? WHERE id=?").run(now, oauthRow.id);
      }
      return { userId: oauthRow.userId, type: "oauth" };
    }
    const apiRow = db
      .prepare("SELECT id,userId,lastUsed FROM api_tokens WHERE tokenHash=?")
      .get(tokenHash);
    if (apiRow) {
      if (!apiRow.lastUsed || now - apiRow.lastUsed >= 60000) {
        db.prepare("UPDATE api_tokens SET lastUsed=? WHERE id=?").run(now, apiRow.id);
      }
      return { userId: apiRow.userId, type: "api_token" };
    }
    return null;
  };

  // ---------- Route handler ----------

  const handle = async (req, res, path) => {
    const isMcpRoute =
      path === "/mcp" ||
      path === "/.well-known/oauth-protected-resource" ||
      path === "/.well-known/oauth-protected-resource/mcp" ||
      path === "/.well-known/oauth-authorization-server" ||
      path.startsWith("/oauth/");
    if (!isMcpRoute) return false;

    const origin = originFor(req);

    // CORS preflight for metadata, token, register, revoke, and /mcp
    if (req.method === "OPTIONS" && path !== "/oauth/authorize") {
      setCors(res);
      res.writeHead(204, { "Cache-Control": "no-store" });
      res.end();
      return true;
    }

    // RFC 9728 Protected Resource Metadata
    if (
      req.method === "GET" &&
      (path === "/.well-known/oauth-protected-resource" ||
        path === "/.well-known/oauth-protected-resource/mcp")
    ) {
      setCors(res);
      sendJson(res, 200, {
        resource: `${origin}/mcp`,
        authorization_servers: [origin],
        scopes_supported: ["calendar"],
        bearer_methods_supported: ["header"],
      });
      return true;
    }

    // RFC 8414 Authorization Server Metadata
    if (req.method === "GET" && path === "/.well-known/oauth-authorization-server") {
      setCors(res);
      sendJson(res, 200, {
        issuer: origin,
        authorization_endpoint: `${origin}/oauth/authorize`,
        token_endpoint: `${origin}/oauth/token`,
        registration_endpoint: `${origin}/oauth/register`,
        revocation_endpoint: `${origin}/oauth/revoke`,
        response_types_supported: ["code"],
        grant_types_supported: ["authorization_code", "refresh_token"],
        token_endpoint_auth_methods_supported: ["none", "client_secret_post", "client_secret_basic"],
        code_challenge_methods_supported: ["S256"],
        scopes_supported: ["calendar"],
      });
      return true;
    }

    // RFC 7591 Dynamic Client Registration
    if (path === "/oauth/register") {
      setCors(res);
      if (req.method !== "POST") {
        sendJson(res, 405, { error: "invalid_request", error_description: "Use POST." });
        return true;
      }
      takeLimit(`oauth-reg:${clientIpKey(req)}`, 20);
      let body;
      try {
        body = await readJsonOrForm(req);
      } catch (e) {
        sendJson(res, e.status || 400, { error: "invalid_client_metadata", error_description: e.message });
        return true;
      }
      const redirectUris = body.redirect_uris;
      if (
        !Array.isArray(redirectUris) ||
        redirectUris.length === 0 ||
        redirectUris.length > 10 ||
        !redirectUris.every(validRedirectUri)
      ) {
        sendJson(res, 400, {
          error: "invalid_redirect_uri",
          error_description: "Provide 1 to 10 valid redirect_uris.",
        });
        return true;
      }
      const authMethod =
        typeof body.token_endpoint_auth_method === "string"
          ? body.token_endpoint_auth_method
          : "none";
      if (!["none", "client_secret_post", "client_secret_basic"].includes(authMethod)) {
        sendJson(res, 400, {
          error: "invalid_client_metadata",
          error_description: "Unsupported token_endpoint_auth_method.",
        });
        return true;
      }
      const clientName =
        typeof body.client_name === "string" && body.client_name.trim()
          ? body.client_name.trim().slice(0, 100)
          : "MCP client";
      const clientId = "mcp_" + randomToken();
      const clientSecret = authMethod === "none" ? null : "lmns_" + randomToken();
      const now = Date.now();

      // Keep total registered clients bounded.
      const count = db.prepare("SELECT COUNT(*) AS n FROM oauth_clients").get().n;
      if (count >= MAX_OAUTH_CLIENTS) {
        db.prepare(
          `DELETE FROM oauth_clients WHERE clientId IN (
             SELECT clientId FROM oauth_clients ORDER BY created ASC LIMIT ?
           )`,
        ).run(count - MAX_OAUTH_CLIENTS + 1);
      }
      db.prepare(
        "INSERT INTO oauth_clients(clientId,clientName,clientSecretHash,authMethod,redirectUris,created) VALUES(?,?,?,?,?,?)",
      ).run(
        clientId,
        clientName,
        clientSecret ? hash(clientSecret) : null,
        authMethod,
        JSON.stringify(redirectUris),
        now,
      );
      sendJson(res, 201, {
        client_id: clientId,
        ...(clientSecret ? { client_secret: clientSecret, client_secret_expires_at: 0 } : {}),
        client_id_issued_at: Math.floor(now / 1000),
        client_name: clientName,
        redirect_uris: redirectUris,
        grant_types: ["authorization_code", "refresh_token"],
        response_types: ["code"],
        token_endpoint_auth_method: authMethod,
      });
      return true;
    }

    // OAuth 2.1 Authorization & Consent page
    if (path === "/oauth/authorize") {
      const renderSignIn = (reqId, entry, status = 200, extraHeaders = {}) => {
        const errorHtml = entry.error ? `<div class="error">${escapeHtml(entry.error)}</div>` : "";
        const oidcHtml = oidc
          ? `<a class="btn btn-primary" href="/api/v1/oidc/start?client=oauth&amp;req=${encodeURIComponent(reqId)}">Sign in with ${escapeHtml(oidc.name)}</a>`
          : "";
        const dividerHtml = oidc && passwordLogin ? `<div class="divider">or sign in with email</div>` : "";
        const passwordHtml = passwordLogin
          ? `<form method="post" action="/oauth/authorize">
              <input type="hidden" name="req" value="${escapeHtml(reqId)}">
              <input type="hidden" name="csrf" value="${escapeHtml(entry.csrf)}">
              <input type="hidden" name="action" value="login">
              <label for="email">Email</label>
              <input id="email" name="email" type="email" autocomplete="email" required>
              <label for="password">Password</label>
              <input id="password" name="password" type="password" autocomplete="current-password" required>
              <button class="btn ${oidc ? "btn-secondary" : "btn-primary"}" type="submit">Sign in</button>
            </form>`
          : "";
        const cancelHtml = `<form method="post" action="/oauth/authorize" style="margin-top:12px">
          <input type="hidden" name="req" value="${escapeHtml(reqId)}">
          <input type="hidden" name="csrf" value="${escapeHtml(entry.csrf)}">
          <input type="hidden" name="action" value="deny">
          <button class="btn btn-secondary" type="submit">Cancel</button>
        </form>`;
        sendHtml(
          res,
          status,
          renderPage({
            title: "Sign in",
            body: `<h1>Sign in to connect ${escapeHtml(entry.clientName)}</h1>
              <p>Sign in to choose whether ${escapeHtml(entry.clientName)} can access your calendar.</p>
              ${errorHtml}
              ${oidcHtml}
              ${dividerHtml}
              ${passwordHtml}
              ${cancelHtml}`,
          }),
          extraHeaders,
        );
      };

      const renderConsent = (reqId, entry) => {
        const user = db.prepare("SELECT email,username FROM users WHERE id=?").get(entry.userId);
        const profile = db.prepare("SELECT name FROM profiles WHERE userId=?").get(entry.userId);
        const displayName = profile?.name || user?.username || user?.email || "Your account";
        sendHtml(
          res,
          200,
          renderPage({
            title: "Allow access",
            body: `<h1>Allow ${escapeHtml(entry.clientName)} to access your calendar?</h1>
              <div class="account">
                <strong>${escapeHtml(displayName)}</strong>
                ${user?.email && user.email !== displayName ? `<small>${escapeHtml(user.email)}</small>` : ""}
              </div>
              <ul>
                <li>View and edit your calendars and events.</li>
                <li>Cannot change your account settings or API tokens.</li>
              </ul>
              <div class="actions">
                <form method="post" action="/oauth/authorize">
                  <input type="hidden" name="req" value="${escapeHtml(reqId)}">
                  <input type="hidden" name="csrf" value="${escapeHtml(entry.csrf)}">
                  <input type="hidden" name="action" value="deny">
                  <button class="btn btn-secondary" type="submit">Cancel</button>
                </form>
                <form method="post" action="/oauth/authorize">
                  <input type="hidden" name="req" value="${escapeHtml(reqId)}">
                  <input type="hidden" name="csrf" value="${escapeHtml(entry.csrf)}">
                  <input type="hidden" name="action" value="approve">
                  <button class="btn btn-primary" type="submit">Allow</button>
                </form>
              </div>`,
          }),
        );
      };

      if (req.method === "GET") {
        const query = new URL(req.url, "http://localhost").searchParams;
        const reqId = query.get("req");
        if (reqId) {
          const entry = verifyOAuthBrowser(reqId, req);
          if (!entry) {
            sendHtml(
              res,
              400,
              renderPage({
                title: "Request expired",
                body: "<h1>This sign-in request expired</h1><p>Go back to the app that sent you here and try again.</p>",
              }),
            );
            return true;
          }
          if (entry.userId) renderConsent(reqId, entry);
          else renderSignIn(reqId, entry);
          return true;
        }

        const clientId = query.get("client_id") || "";
        const redirectUri = query.get("redirect_uri") || "";
        const client = clientId && db.prepare("SELECT * FROM oauth_clients WHERE clientId=?").get(clientId);
        const allowedUris = client ? JSON.parse(client.redirectUris) : [];
        if (!client || !allowedUris.includes(redirectUri)) {
          sendHtml(
            res,
            400,
            renderPage({
              title: "Invalid client",
              body: "<h1>Could not start authorization</h1><p>The client ID or redirect address is not registered.</p>",
            }),
          );
          return true;
        }
        const state = query.get("state") || "";
        const responseType = query.get("response_type") || "";
        if (responseType !== "code") {
          redirectWithParams(res, redirectUri, {
            error: "unsupported_response_type",
            error_description: "Only response_type=code is supported.",
            state,
          });
          return true;
        }
        const codeChallenge = query.get("code_challenge") || "";
        const codeChallengeMethod = query.get("code_challenge_method") || "";
        if (!/^[A-Za-z0-9_-]{43,128}$/.test(codeChallenge) || codeChallengeMethod !== "S256") {
          redirectWithParams(res, redirectUri, {
            error: "invalid_request",
            error_description: "PKCE with code_challenge_method=S256 is required.",
            state,
          });
          return true;
        }
        const resource = query.get("resource") || "";
        if (resource) {
          const normalized = resource.replace(/\/$/, "");
          if (normalized !== `${origin}/mcp` && normalized !== origin) {
            redirectWithParams(res, redirectUri, {
              error: "invalid_target",
              error_description: "Resource does not match this server.",
              state,
            });
            return true;
          }
        }
        const newReqId = randomToken();
        const browser = randomToken();
        const csrf = randomToken();
        oauthRequests.put(
          newReqId,
          {
            clientId: client.clientId,
            clientName: client.clientName,
            redirectUri,
            state,
            scope: "calendar",
            codeChallenge,
            resource: resource || `${origin}/mcp`,
            browserHash: hash(browser),
            csrf,
            csrfHash: hash(csrf),
            userId: null,
            error: null,
          },
          AUTH_REQUEST_TTL_MS,
        );
        res.writeHead(302, {
          Location: `/oauth/authorize?req=${encodeURIComponent(newReqId)}`,
          "Cache-Control": "no-store",
          "Set-Cookie": oauthCookie(browser, 900, origin),
        });
        res.end();
        return true;
      }

      if (req.method === "POST") {
        let form;
        try {
          form = await readJsonOrForm(req);
        } catch {
          sendHtml(
            res,
            400,
            renderPage({
              title: "Invalid request",
              body: "<h1>Invalid request</h1><p>Go back and try again.</p>",
            }),
          );
          return true;
        }
        const reqId = typeof form.req === "string" ? form.req : "";
        const csrf = typeof form.csrf === "string" ? form.csrf : "";
        const action = typeof form.action === "string" ? form.action : "";
        const entry = verifyOAuthBrowser(reqId, req);
        if (!entry || !constantTimeHashEqual(hash(csrf), entry.csrfHash)) {
          sendHtml(
            res,
            400,
            renderPage({
              title: "Request expired",
              body: "<h1>This sign-in request expired</h1><p>Go back to the app that sent you here and try again.</p>",
            }),
          );
          return true;
        }
        if (action === "deny") {
          oauthRequests.delete(reqId);
          redirectWithParams(
            res,
            entry.redirectUri,
            {
              error: "access_denied",
              error_description: "Access was cancelled.",
              state: entry.state,
            },
            { "Set-Cookie": oauthCookie("", 0, origin) },
          );
          return true;
        }
        if (action === "login") {
          try {
            if (!passwordLogin) {
              throw Object.assign(new Error(`Sign in with ${oidc?.name || "OIDC"} instead.`), { status: 403 });
            }
            const user = await verifyPassword(req, form.email, form.password);
            entry.userId = user.id;
            entry.error = null;
          } catch (e) {
            entry.error = e.status ? e.message : "Could not sign in.";
          }
          res.writeHead(302, {
            Location: `/oauth/authorize?req=${encodeURIComponent(reqId)}`,
            "Cache-Control": "no-store",
          });
          res.end();
          return true;
        }
        if (action === "approve") {
          if (!entry.userId) {
            res.writeHead(302, {
              Location: `/oauth/authorize?req=${encodeURIComponent(reqId)}`,
              "Cache-Control": "no-store",
            });
            res.end();
            return true;
          }
          oauthRequests.delete(reqId);
          const code = randomToken();
          oauthCodes.put(
            hash(code),
            {
              clientId: entry.clientId,
              redirectUri: entry.redirectUri,
              userId: entry.userId,
              scope: entry.scope,
              codeChallenge: entry.codeChallenge,
              resource: entry.resource,
            },
            AUTH_CODE_TTL_MS,
          );
          redirectWithParams(
            res,
            entry.redirectUri,
            { code, state: entry.state },
            { "Set-Cookie": oauthCookie("", 0, origin) },
          );
          return true;
        }
        sendHtml(
          res,
          400,
          renderPage({
            title: "Invalid action",
            body: "<h1>Invalid action</h1><p>Go back and try again.</p>",
          }),
        );
        return true;
      }

      sendJson(res, 405, { error: "invalid_request", error_description: "Use GET or POST." });
      return true;
    }

    // OAuth 2.1 Token Endpoint
    if (path === "/oauth/token") {
      setCors(res);
      if (req.method !== "POST") {
        sendJson(res, 405, { error: "invalid_request", error_description: "Use POST." });
        return true;
      }
      takeLimit(`oauth-token:${clientIpKey(req)}`, 60);
      let params;
      try {
        params = await readJsonOrForm(req);
      } catch (e) {
        sendJson(res, e.status || 400, { error: "invalid_request", error_description: e.message });
        return true;
      }
      const client = authenticateOAuthClient(req, params);
      if (!client) {
        sendJson(res, 401, {
          error: "invalid_client",
          error_description: "Client authentication failed.",
        });
        return true;
      }
      const grantType = params.grant_type;
      if (grantType === "authorization_code") {
        const code = typeof params.code === "string" ? params.code : "";
        const redirectUri = typeof params.redirect_uri === "string" ? params.redirect_uri : "";
        const verifier = typeof params.code_verifier === "string" ? params.code_verifier : "";
        const entry = code && oauthCodes.take(hash(code));
        if (
          !entry ||
          entry.clientId !== client.clientId ||
          entry.redirectUri !== redirectUri ||
          !verifier ||
          !constantTimeHashEqual(s256(verifier), entry.codeChallenge)
        ) {
          sendJson(res, 400, {
            error: "invalid_grant",
            error_description: "Authorization code is invalid or expired.",
          });
          return true;
        }
        const accessToken = "lmno_" + randomToken();
        const refreshToken = "lmnr_" + randomToken();
        const now = Date.now();
        db.prepare(
          `INSERT INTO oauth_tokens(
             id,clientId,userId,scope,accessTokenHash,refreshTokenHash,accessExpires,refreshExpires,created,lastUsed
           ) VALUES(?,?,?,?,?,?,?,?,?,NULL)`,
        ).run(
          randomUUID(),
          client.clientId,
          entry.userId,
          entry.scope,
          hash(accessToken),
          hash(refreshToken),
          now + ACCESS_TOKEN_TTL_MS,
          now + REFRESH_TOKEN_TTL_MS,
          now,
        );
        sendJson(res, 200, {
          access_token: accessToken,
          token_type: "Bearer",
          expires_in: Math.floor(ACCESS_TOKEN_TTL_MS / 1000),
          refresh_token: refreshToken,
          scope: entry.scope,
        });
        return true;
      }
      if (grantType === "refresh_token") {
        const refresh = typeof params.refresh_token === "string" ? params.refresh_token : "";
        const now = Date.now();
        const row =
          refresh &&
          db
            .prepare(
              "SELECT * FROM oauth_tokens WHERE refreshTokenHash=? AND clientId=? AND refreshExpires>?",
            )
            .get(hash(refresh), client.clientId, now);
        if (!row) {
          sendJson(res, 400, {
            error: "invalid_grant",
            error_description: "Refresh token is invalid or expired.",
          });
          return true;
        }
        const accessToken = "lmno_" + randomToken();
        const refreshToken = "lmnr_" + randomToken();
        db.prepare(
          `UPDATE oauth_tokens
           SET accessTokenHash=?, refreshTokenHash=?, accessExpires=?, refreshExpires=?, lastUsed=?
           WHERE id=?`,
        ).run(
          hash(accessToken),
          hash(refreshToken),
          now + ACCESS_TOKEN_TTL_MS,
          now + REFRESH_TOKEN_TTL_MS,
          now,
          row.id,
        );
        sendJson(res, 200, {
          access_token: accessToken,
          token_type: "Bearer",
          expires_in: Math.floor(ACCESS_TOKEN_TTL_MS / 1000),
          refresh_token: refreshToken,
          scope: row.scope,
        });
        return true;
      }
      sendJson(res, 400, {
        error: "unsupported_grant_type",
        error_description: "Use authorization_code or refresh_token.",
      });
      return true;
    }

    // RFC 7009 Token Revocation
    if (path === "/oauth/revoke") {
      setCors(res);
      if (req.method !== "POST") {
        sendJson(res, 405, { error: "invalid_request", error_description: "Use POST." });
        return true;
      }
      takeLimit(`oauth-revoke:${clientIpKey(req)}`, 60);
      let params;
      try {
        params = await readJsonOrForm(req);
      } catch {
        sendJson(res, 200, {});
        return true;
      }
      const token = typeof params.token === "string" ? params.token : "";
      if (token) {
        const h = hash(token);
        db.prepare("DELETE FROM oauth_tokens WHERE accessTokenHash=? OR refreshTokenHash=?").run(h, h);
      }
      sendJson(res, 200, {});
      return true;
    }

    // Streamable HTTP MCP Endpoint (/mcp)
    if (path === "/mcp") {
      setCors(res);
      const auth = authenticateMcpToken(req);
      if (!auth) {
        sendJson(
          res,
          401,
          { error: "unauthorized", error_description: "Authentication required." },
          {
            "WWW-Authenticate": `Bearer resource_metadata="${origin}/.well-known/oauth-protected-resource/mcp", scope="calendar"`,
          },
        );
        return true;
      }
      if (req.method === "DELETE") {
        res.writeHead(204, { "Cache-Control": "no-store" });
        res.end();
        return true;
      }
      if (req.method === "GET") {
        res.writeHead(405, { Allow: "POST, DELETE, OPTIONS", "Cache-Control": "no-store" });
        res.end();
        return true;
      }
      if (req.method !== "POST") {
        res.writeHead(405, { Allow: "POST, DELETE, OPTIONS", "Cache-Control": "no-store" });
        res.end();
        return true;
      }
      takeLimit(`mcp:${auth.userId}`, 120);
      let raw;
      try {
        raw = await readRawBody(req, 1024 * 1024);
      } catch (e) {
        sendJson(res, e.status || 400, {
          jsonrpc: "2.0",
          id: null,
          error: { code: -32700, message: e.message },
        });
        return true;
      }
      let payload;
      try {
        payload = JSON.parse(raw);
      } catch {
        sendJson(res, 400, {
          jsonrpc: "2.0",
          id: null,
          error: { code: -32700, message: "Parse error" },
        });
        return true;
      }
      if (Array.isArray(payload)) {
        if (!payload.length) {
          sendJson(res, 400, {
            jsonrpc: "2.0",
            id: null,
            error: { code: -32600, message: "Empty batch." },
          });
          return true;
        }
        const responses = payload
          .map((item) => handleJsonRpc(auth.userId, item))
          .filter((item) => item !== null);
        if (!responses.length) {
          res.writeHead(202, { "Cache-Control": "no-store" });
          res.end();
          return true;
        }
        sendJson(res, 200, responses);
        return true;
      }
      const response = handleJsonRpc(auth.userId, payload);
      if (response === null) {
        res.writeHead(202, { "Cache-Control": "no-store" });
        res.end();
        return true;
      }
      sendJson(res, 200, response);
      return true;
    }

    return false;
  };

  return { handle, verifyOAuthBrowser, attachOAuthUser };
}
