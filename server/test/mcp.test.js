import test from "node:test";
import assert from "node:assert/strict";
import { createServer } from "node:http";
import { generateKeyPairSync, sign } from "node:crypto";
import { createApp } from "../src.js";
import { randomToken, s256 } from "../oidc.js";

async function startApp(options = {}) {
  const app = createApp({ dbPath: ":memory:", accounts: "local", ...options });
  await new Promise((resolve) => app.server.listen(0, "127.0.0.1", resolve));
  const { port } = app.server.address();
  const baseUrl = `http://127.0.0.1:${port}`;
  return { app, baseUrl };
}

async function jsonReq(baseUrl, method, path, body, headers = {}) {
  const res = await fetch(baseUrl + path, {
    method,
    headers: {
      ...(body !== undefined ? { "Content-Type": "application/json" } : {}),
      ...headers,
    },
    body: body === undefined ? undefined : JSON.stringify(body),
    redirect: "manual",
  });
  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    // non-JSON
  }
  return { status: res.status, headers: res.headers, text, json };
}

function extractCookie(res, name) {
  const raw = res.headers.getSetCookie?.() || [res.headers.get("set-cookie")].filter(Boolean);
  for (const line of raw) {
    const first = line.split(";")[0];
    const eq = first.indexOf("=");
    if (eq > 0 && first.slice(0, eq).trim() === name) return first.slice(eq + 1).trim();
  }
  return null;
}

function extractHidden(html, name) {
  const m = html.match(new RegExp(`name="${name}" value="([^"]*)"`));
  return m ? m[1] : null;
}

async function completePasswordOAuth(baseUrl, { clientId, redirectUri, email, password, approve = true }) {
  const verifier = randomToken();
  const challenge = s256(verifier);
  const state = "st_" + randomToken().slice(0, 12);

  const init = await fetch(
    `${baseUrl}/oauth/authorize?` +
      new URLSearchParams({
        client_id: clientId,
        redirect_uri: redirectUri,
        response_type: "code",
        code_challenge: challenge,
        code_challenge_method: "S256",
        state,
        scope: "calendar",
      }),
    { redirect: "manual" },
  );
  assert.equal(init.status, 302);
  const cookie = extractCookie(init, "lmnaide_oauth");
  assert.ok(cookie, "expected lmnaide_oauth cookie");
  const reqUrl = init.headers.get("location");

  const signInPage = await fetch(baseUrl + reqUrl, {
    headers: { Cookie: `lmnaide_oauth=${cookie}` },
  });
  assert.equal(signInPage.status, 200);
  const signInHtml = await signInPage.text();
  const reqId = extractHidden(signInHtml, "req");
  const csrf = extractHidden(signInHtml, "csrf");
  assert.ok(reqId && csrf);

  const loginRes = await fetch(`${baseUrl}/oauth/authorize`, {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      Cookie: `lmnaide_oauth=${cookie}`,
    },
    body: new URLSearchParams({ req: reqId, csrf, action: "login", email, password }),
    redirect: "manual",
  });
  assert.equal(loginRes.status, 302);

  const consentPage = await fetch(baseUrl + loginRes.headers.get("location"), {
    headers: { Cookie: `lmnaide_oauth=${cookie}` },
  });
  assert.equal(consentPage.status, 200);
  const consentHtml = await consentPage.text();
  assert.match(consentHtml, /Allow .* to access your calendar\?/);

  const decision = await fetch(`${baseUrl}/oauth/authorize`, {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      Cookie: `lmnaide_oauth=${cookie}`,
    },
    body: new URLSearchParams({
      req: reqId,
      csrf,
      action: approve ? "approve" : "deny",
    }),
    redirect: "manual",
  });
  assert.equal(decision.status, 302);
  const callbackUrl = new URL(decision.headers.get("location"));
  assert.equal(callbackUrl.searchParams.get("state"), state);
  return { callbackUrl, verifier, state };
}

test("OAuth 2.1 discovery, dynamic client registration, PKCE flow, refresh, and revocation", async (t) => {
  const { app, baseUrl } = await startApp();
  t.after(() => app.close());

  // 1. Unauthenticated /mcp returns 401 with WWW-Authenticate resource_metadata
  const unauth = await jsonReq(baseUrl, "POST", "/mcp", {
    jsonrpc: "2.0",
    id: 1,
    method: "initialize",
    params: {},
  });
  assert.equal(unauth.status, 401);
  assert.equal(
    unauth.headers.get("www-authenticate"),
    `Bearer resource_metadata="${baseUrl}/.well-known/oauth-protected-resource/mcp", scope="calendar"`,
  );

  // 2. CORS preflight on /mcp
  const preflight = await fetch(`${baseUrl}/mcp`, { method: "OPTIONS" });
  assert.equal(preflight.status, 204);
  assert.equal(preflight.headers.get("access-control-allow-origin"), "*");

  // 3. Well-known metadata
  const prm = await jsonReq(baseUrl, "GET", "/.well-known/oauth-protected-resource/mcp");
  assert.equal(prm.status, 200);
  assert.equal(prm.json.resource, `${baseUrl}/mcp`);
  assert.deepEqual(prm.json.authorization_servers, [baseUrl]);

  const prmRoot = await jsonReq(baseUrl, "GET", "/.well-known/oauth-protected-resource");
  assert.equal(prmRoot.status, 200);
  assert.equal(prmRoot.json.resource, `${baseUrl}/mcp`);

  const asm = await jsonReq(baseUrl, "GET", "/.well-known/oauth-authorization-server");
  assert.equal(asm.status, 200);
  assert.equal(asm.json.issuer, baseUrl);
  assert.equal(asm.json.authorization_endpoint, `${baseUrl}/oauth/authorize`);
  assert.equal(asm.json.token_endpoint, `${baseUrl}/oauth/token`);
  assert.equal(asm.json.registration_endpoint, `${baseUrl}/oauth/register`);
  assert.deepEqual(asm.json.code_challenge_methods_supported, ["S256"]);

  // 4. Dynamic client registration validates redirect_uris
  const badReg = await jsonReq(baseUrl, "POST", "/oauth/register", {
    client_name: "Bad",
    redirect_uris: ["javascript:alert(1)"],
  });
  assert.equal(badReg.status, 400);

  const badHttp = await jsonReq(baseUrl, "POST", "/oauth/register", {
    client_name: "Plain HTTP",
    redirect_uris: ["http://evil.example/cb"],
  });
  assert.equal(badHttp.status, 400);

  const redirectUri = "https://gemini.google.com/oauth/callback";
  const reg = await jsonReq(baseUrl, "POST", "/oauth/register", {
    client_name: "Gemini",
    redirect_uris: [redirectUri],
    token_endpoint_auth_method: "none",
  });
  assert.equal(reg.status, 201);
  assert.ok(reg.json.client_id.startsWith("mcp_"));
  assert.equal(reg.json.client_secret, undefined);

  // Confidential client registration also works
  const confReg = await jsonReq(baseUrl, "POST", "/oauth/register", {
    client_name: "Confidential Client",
    redirect_uris: ["http://127.0.0.1:9999/cb"],
    token_endpoint_auth_method: "client_secret_basic",
  });
  assert.equal(confReg.status, 201);
  assert.ok(confReg.json.client_secret.startsWith("lmns_"));

  // Register a user
  const userReg = await jsonReq(baseUrl, "POST", "/api/v1/register", {
    email: "alice@example.com",
    password: "correct-horse-battery",
  });
  assert.equal(userReg.status, 200);

  // 5. Deny flow redirects with access_denied
  const denied = await completePasswordOAuth(baseUrl, {
    clientId: reg.json.client_id,
    redirectUri,
    email: "alice@example.com",
    password: "correct-horse-battery",
    approve: false,
  });
  assert.equal(denied.callbackUrl.searchParams.get("error"), "access_denied");

  // 6. Approve flow -> authorization code
  const approved = await completePasswordOAuth(baseUrl, {
    clientId: reg.json.client_id,
    redirectUri,
    email: "alice@example.com",
    password: "correct-horse-battery",
    approve: true,
  });
  const code = approved.callbackUrl.searchParams.get("code");
  assert.ok(code);

  // Wrong verifier is rejected and consumes the single-use code
  const badExchange = await fetch(`${baseUrl}/oauth/token`, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "authorization_code",
      code,
      redirect_uri: redirectUri,
      client_id: reg.json.client_id,
      code_verifier: "wrong-verifier",
    }),
  });
  assert.equal(badExchange.status, 400);

  // Fresh approval -> valid token exchange
  const approved2 = await completePasswordOAuth(baseUrl, {
    clientId: reg.json.client_id,
    redirectUri,
    email: "alice@example.com",
    password: "correct-horse-battery",
    approve: true,
  });
  const tokenRes = await fetch(`${baseUrl}/oauth/token`, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "authorization_code",
      code: approved2.callbackUrl.searchParams.get("code"),
      redirect_uri: redirectUri,
      client_id: reg.json.client_id,
      code_verifier: approved2.verifier,
    }),
  });
  assert.equal(tokenRes.status, 200);
  const tokens = await tokenRes.json();
  assert.ok(tokens.access_token.startsWith("lmno_"));
  assert.ok(tokens.refresh_token.startsWith("lmnr_"));
  assert.equal(tokens.token_type, "Bearer");

  // OAuth token cannot access account settings or /api/v1/tokens
  const forbidden = await jsonReq(baseUrl, "GET", "/api/v1/tokens", undefined, {
    Authorization: `Bearer ${tokens.access_token}`,
  });
  assert.equal(forbidden.status, 401);

  // Refresh rotates both access and refresh tokens
  const refreshRes = await fetch(`${baseUrl}/oauth/token`, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "refresh_token",
      refresh_token: tokens.refresh_token,
      client_id: reg.json.client_id,
    }),
  });
  assert.equal(refreshRes.status, 200);
  const rotated = await refreshRes.json();
  assert.notEqual(rotated.access_token, tokens.access_token);
  assert.notEqual(rotated.refresh_token, tokens.refresh_token);

  // Old access token no longer works on /mcp
  const oldCheck = await jsonReq(
    baseUrl,
    "POST",
    "/mcp",
    { jsonrpc: "2.0", id: 1, method: "ping" },
    { Authorization: `Bearer ${tokens.access_token}` },
  );
  assert.equal(oldCheck.status, 401);

  // New access token works on /mcp
  const pingCheck = await jsonReq(
    baseUrl,
    "POST",
    "/mcp",
    { jsonrpc: "2.0", id: 1, method: "ping" },
    { Authorization: `Bearer ${rotated.access_token}` },
  );
  assert.equal(pingCheck.status, 200);
  assert.deepEqual(pingCheck.json.result, {});

  // Revoke invalidates the token
  const rev = await fetch(`${baseUrl}/oauth/revoke`, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({ token: rotated.access_token }),
  });
  assert.equal(rev.status, 200);

  const afterRevoke = await jsonReq(
    baseUrl,
    "POST",
    "/mcp",
    { jsonrpc: "2.0", id: 2, method: "ping" },
    { Authorization: `Bearer ${rotated.access_token}` },
  );
  assert.equal(afterRevoke.status, 401);
});

test("Streamable HTTP MCP tools perform full calendar & event CRUD with recurrence and isolation", async (t) => {
  const { app, baseUrl } = await startApp();
  t.after(() => app.close());

  const alice = await jsonReq(baseUrl, "POST", "/api/v1/register", {
    email: "alice@example.com",
    password: "alice-password-123",
  });
  const bob = await jsonReq(baseUrl, "POST", "/api/v1/register", {
    email: "bob@example.com",
    password: "bob-password-1234",
  });

  // Create an API token for Alice and one for Bob (API tokens also authenticate /mcp)
  const aliceTok = (
    await jsonReq(baseUrl, "POST", "/api/v1/tokens", { name: "MCP" }, {
      Authorization: `Bearer ${alice.json.token}`,
    })
  ).json.token;
  const bobTok = (
    await jsonReq(baseUrl, "POST", "/api/v1/tokens", { name: "MCP" }, {
      Authorization: `Bearer ${bob.json.token}`,
    })
  ).json.token;

  const mcp = (token, body) =>
    jsonReq(baseUrl, "POST", "/mcp", body, { Authorization: `Bearer ${token}` });

  // initialize
  const init = await mcp(aliceTok, {
    jsonrpc: "2.0",
    id: 1,
    method: "initialize",
    params: { protocolVersion: "2025-06-18", capabilities: {}, clientInfo: { name: "test", version: "1" } },
  });
  assert.equal(init.status, 200);
  assert.equal(init.json.result.protocolVersion, "2025-06-18");
  assert.equal(init.json.result.serverInfo.name, "lmnaide-calendar");

  // notifications/initialized returns 202
  const notif = await mcp(aliceTok, { jsonrpc: "2.0", method: "notifications/initialized" });
  assert.equal(notif.status, 202);

  // tools/list returns all 8 tools
  const tools = await mcp(aliceTok, { jsonrpc: "2.0", id: 2, method: "tools/list" });
  assert.equal(tools.status, 200);
  assert.deepEqual(
    tools.json.result.tools.map((x) => x.name),
    [
      "list_calendars",
      "list_events",
      "get_event",
      "create_event",
      "update_event",
      "delete_event",
      "create_calendar",
      "update_calendar",
    ],
  );

  const callTool = async (token, name, args = {}) => {
    const res = await mcp(token, {
      jsonrpc: "2.0",
      id: Math.floor(Math.random() * 1e6),
      method: "tools/call",
      params: { name, arguments: args },
    });
    assert.equal(res.status, 200);
    return {
      isError: Boolean(res.json.result.isError),
      text: res.json.result.content[0].text,
      data: res.json.result.isError ? null : JSON.parse(res.json.result.content[0].text),
    };
  };

  // Create calendar
  const cal = await callTool(aliceTok, "create_calendar", {
    id: "work",
    name: "Work",
    keywords: ["standup", "sprint"],
    defaultReminders: [10],
  });
  assert.equal(cal.isError, false);
  assert.equal(cal.data.id, "work");
  assert.equal(cal.data.keywords, "standup, sprint");

  // Update calendar
  const calUp = await callTool(aliceTok, "update_calendar", {
    id: "work",
    name: "Work & Projects",
  });
  assert.equal(calUp.isError, false);
  assert.equal(calUp.data.name, "Work & Projects");

  // List calendars
  const cals = await callTool(aliceTok, "list_calendars");
  assert.equal(cals.data.calendars.length, 1);
  assert.equal(cals.data.calendars[0].name, "Work & Projects");

  // Create recurring event by calendarName
  const ev = await callTool(aliceTok, "create_event", {
    id: "standup",
    calendarName: "Work & Projects",
    title: "Daily Standup",
    start: "2026-12-16T09:00:00Z",
    end: "2026-12-16T09:30:00Z",
    recurrence: "DAILY",
    reminders: [5],
  });
  assert.equal(ev.isError, false);
  assert.equal(ev.data.id, "standup");
  assert.equal(ev.data.createdProgrammatically, true);

  // Create all-day event (end defaults to start + 1 day)
  const holiday = await callTool(aliceTok, "create_event", {
    calendarId: "work",
    title: "Offsite",
    start: "2026-12-18",
    allDay: true,
  });
  assert.equal(holiday.isError, false);
  assert.equal(holiday.data.startIso, "2026-12-18");
  assert.equal(holiday.data.endIso, "2026-12-19");

  // List events with bounds expands DAILY recurrence across 3 days
  const listed = await callTool(aliceTok, "list_events", {
    startAfter: "2026-12-16",
    startBefore: "2026-12-18",
    timeZone: "UTC",
  });
  assert.equal(listed.isError, false);
  // 3 standup occurrences + 1 offsite all-day event = 4
  assert.equal(listed.data.count, 4);
  assert.equal(listed.data.events.filter((e) => e.id === "standup").length, 3);

  // Query filter
  const queried = await callTool(aliceTok, "list_events", { query: "offsite" });
  assert.equal(queried.data.count, 1);
  assert.equal(queried.data.events[0].title, "Offsite");

  // Get event
  const got = await callTool(aliceTok, "get_event", { id: "standup", timeZone: "UTC" });
  assert.equal(got.data.title, "Daily Standup");

  // Update event (auto-fetches version)
  const updated = await callTool(aliceTok, "update_event", {
    id: "standup",
    title: "Morning Standup",
    location: "Room B",
  });
  assert.equal(updated.isError, false);
  assert.equal(updated.data.title, "Morning Standup");
  assert.equal(updated.data.location, "Room B");

  // Account isolation: Bob sees 0 calendars and cannot get/delete Alice's event
  const bobCals = await callTool(bobTok, "list_calendars");
  assert.equal(bobCals.data.calendars.length, 0);
  const bobGet = await callTool(bobTok, "get_event", { id: "standup" });
  assert.equal(bobGet.isError, true);

  // Delete event
  const del = await callTool(aliceTok, "delete_event", { id: "standup" });
  assert.equal(del.isError, false);
  assert.equal(del.data.deleted, true);
  assert.equal(del.data.title, "Morning Standup");

  const afterDel = await callTool(aliceTok, "get_event", { id: "standup" });
  assert.equal(afterDel.isError, true);

  // DELETE /mcp and GET /mcp status codes
  const delSession = await fetch(`${baseUrl}/mcp`, {
    method: "DELETE",
    headers: { Authorization: `Bearer ${aliceTok}` },
  });
  assert.equal(delSession.status, 204);

  const getStream = await fetch(`${baseUrl}/mcp`, {
    method: "GET",
    headers: { Authorization: `Bearer ${aliceTok}` },
  });
  assert.equal(getStream.status, 405);
});

test("OAuth authorize supports OIDC sign-in through CrystlCloud issuer", async (t) => {
  // Start a minimal mock OIDC issuer (Ed25519)
  const { publicKey, privateKey } = generateKeyPairSync("ed25519");
  const jwk = { ...publicKey.export({ format: "jwk" }), kid: "k1", use: "sig", alg: "EdDSA" };
  let issuerBase = "";
  const issuedCodes = new Map();

  const issuerServer = createServer(async (req, res) => {
    const url = new URL(req.url, issuerBase);
    if (url.pathname === "/.well-known/openid-configuration") {
      res.writeHead(200, { "Content-Type": "application/json" });
      return res.end(
        JSON.stringify({
          issuer: issuerBase,
          authorization_endpoint: `${issuerBase}/authorize`,
          token_endpoint: `${issuerBase}/token`,
          userinfo_endpoint: `${issuerBase}/userinfo`,
          jwks_uri: `${issuerBase}/jwks`,
        }),
      );
    }
    if (url.pathname === "/jwks") {
      res.writeHead(200, { "Content-Type": "application/json" });
      return res.end(JSON.stringify({ keys: [jwk] }));
    }
    if (url.pathname === "/authorize") {
      const code = randomToken();
      issuedCodes.set(code, { nonce: url.searchParams.get("nonce") });
      const cb = new URL(url.searchParams.get("redirect_uri"));
      cb.searchParams.set("code", code);
      cb.searchParams.set("state", url.searchParams.get("state"));
      res.writeHead(302, { Location: cb.href });
      return res.end();
    }
    if (url.pathname === "/token") {
      let raw = "";
      for await (const c of req) raw += c;
      const params = new URLSearchParams(raw);
      const entry = issuedCodes.get(params.get("code"));
      const header = Buffer.from(JSON.stringify({ alg: "EdDSA", kid: "k1", typ: "JWT" })).toString("base64url");
      const now = Math.floor(Date.now() / 1000);
      const payload = Buffer.from(
        JSON.stringify({
          iss: issuerBase,
          sub: "crystl-user-42",
          aud: "lmnaide-client",
          exp: now + 300,
          iat: now,
          nonce: entry.nonce,
          email: "crystl@example.com",
          name: "Crystl",
        }),
      ).toString("base64url");
      const sig = sign(null, Buffer.from(`${header}.${payload}`), privateKey).toString("base64url");
      res.writeHead(200, { "Content-Type": "application/json" });
      return res.end(
        JSON.stringify({
          access_token: "issuer-at",
          token_type: "Bearer",
          id_token: `${header}.${payload}.${sig}`,
        }),
      );
    }
    if (url.pathname === "/userinfo") {
      res.writeHead(200, { "Content-Type": "application/json" });
      return res.end(
        JSON.stringify({
          sub: "crystl-user-42",
          email: "crystl@example.com",
          name: "Crystl",
        }),
      );
    }
    res.writeHead(404).end();
  });
  await new Promise((resolve) => issuerServer.listen(0, "127.0.0.1", resolve));
  issuerBase = `http://127.0.0.1:${issuerServer.address().port}`;
  t.after(() => new Promise((r) => issuerServer.close(r)));

  const app = createApp({
    dbPath: ":memory:",
    accounts: "oidc",
    oidcIssuer: issuerBase,
    oidcClientId: "lmnaide-client",
    oidcClientSecret: "lmnaide-secret",
    oidcName: "CrystlCloud",
    publicUrl: "http://127.0.0.1:1", // placeholder until we know port
    passwordLogin: false,
  });
  await new Promise((resolve) => app.server.listen(0, "127.0.0.1", resolve));
  const { port } = app.server.address();
  app.close(); // close and recreate with actual publicUrl matching port
  const app2 = createApp({
    dbPath: ":memory:",
    accounts: "oidc",
    oidcIssuer: issuerBase,
    oidcClientId: "lmnaide-client",
    oidcClientSecret: "lmnaide-secret",
    oidcName: "CrystlCloud",
    publicUrl: `http://127.0.0.1:${port}`,
    passwordLogin: false,
  });
  await new Promise((resolve) => app2.server.listen(port, "127.0.0.1", resolve));
  t.after(() => app2.close());
  const baseUrl = `http://127.0.0.1:${port}`;

  const redirectUri = "https://gemini.google.com/oauth/callback";
  const reg = await jsonReq(baseUrl, "POST", "/oauth/register", {
    client_name: "Gemini",
    redirect_uris: [redirectUri],
  });
  const verifier = randomToken();
  const state = "oidc-st";

  // Start /oauth/authorize
  const init = await fetch(
    `${baseUrl}/oauth/authorize?` +
      new URLSearchParams({
        client_id: reg.json.client_id,
        redirect_uri: redirectUri,
        response_type: "code",
        code_challenge: s256(verifier),
        code_challenge_method: "S256",
        state,
      }),
    { redirect: "manual" },
  );
  const oauthCookie = extractCookie(init, "lmnaide_oauth");
  const signInRes = await fetch(baseUrl + init.headers.get("location"), {
    headers: { Cookie: `lmnaide_oauth=${oauthCookie}` },
  });
  const signInHtml = await signInRes.text();
  assert.match(signInHtml, /Sign in with CrystlCloud/);
  const oidcHref = signInHtml.match(/href="(\/api\/v1\/oidc\/start\?[^"]+)"/)[1].replaceAll("&amp;", "&");

  // Follow OIDC start -> mock issuer -> OIDC callback -> Consent page
  const oidcStart = await fetch(baseUrl + oidcHref, {
    headers: { Cookie: `lmnaide_oauth=${oauthCookie}` },
    redirect: "manual",
  });
  assert.equal(oidcStart.status, 302);
  const oidcCookieHeader = oidcStart.headers.get("set-cookie").split(";")[0];

  const issuerAuth = await fetch(oidcStart.headers.get("location"), { redirect: "manual" });
  assert.equal(issuerAuth.status, 302);

  const oidcCb = await fetch(issuerAuth.headers.get("location"), {
    headers: { Cookie: `${oidcCookieHeader}; lmnaide_oauth=${oauthCookie}` },
    redirect: "manual",
  });
  assert.equal(oidcCb.status, 302);
  assert.ok(oidcCb.headers.get("location").startsWith("/oauth/authorize?req="));

  const consentRes = await fetch(baseUrl + oidcCb.headers.get("location"), {
    headers: { Cookie: `lmnaide_oauth=${oauthCookie}` },
  });
  const consentHtml = await consentRes.text();
  assert.match(consentHtml, /Allow Gemini to access your calendar\?/);
  assert.match(consentHtml, /crystl@example\.com/);

  const reqId = extractHidden(consentHtml, "req");
  const csrf = extractHidden(consentHtml, "csrf");
  const approve = await fetch(`${baseUrl}/oauth/authorize`, {
    method: "POST",
    headers: {
      "Content-Type": "application/x-www-form-urlencoded",
      Cookie: `lmnaide_oauth=${oauthCookie}`,
    },
    body: new URLSearchParams({ req: reqId, csrf, action: "approve" }),
    redirect: "manual",
  });
  assert.equal(approve.status, 302);
  const cbUrl = new URL(approve.headers.get("location"));
  assert.equal(cbUrl.searchParams.get("state"), state);

  const tokenRes = await fetch(`${baseUrl}/oauth/token`, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: new URLSearchParams({
      grant_type: "authorization_code",
      code: cbUrl.searchParams.get("code"),
      redirect_uri: redirectUri,
      client_id: reg.json.client_id,
      code_verifier: verifier,
    }),
  });
  assert.equal(tokenRes.status, 200);
  const { access_token } = await tokenRes.json();

  // Call list_calendars on /mcp with the OIDC-backed OAuth token
  const listRes = await jsonReq(
    baseUrl,
    "POST",
    "/mcp",
    {
      jsonrpc: "2.0",
      id: 1,
      method: "tools/call",
      params: { name: "list_calendars", arguments: {} },
    },
    { Authorization: `Bearer ${access_token}` },
  );
  assert.equal(listRes.status, 200);
  assert.equal(listRes.json.result.isError, undefined);
  assert.deepEqual(JSON.parse(listRes.json.result.content[0].text), { calendars: [] });
});
