// OpenID Connect relying party for "Sign in with CrystlCloud" (or any
// compatible issuer). Uses only Node's built-in crypto and fetch.
import { createHash, createPublicKey, randomBytes, verify } from "node:crypto";

const b64url = (buffer) => Buffer.from(buffer).toString("base64url");
export const randomToken = () => b64url(randomBytes(32));
export const s256 = (verifier) => b64url(createHash("sha256").update(verifier).digest());

// Post-quantum ML-DSA (FIPS 204) plus Ed25519 (CrystlCloud Accounts), RS256 and ES256.
const ALGORITHMS = {
  "ML-DSA-44": (data, key, sig) => key.asymmetricKeyType === "ml-dsa-44" && verify(null, data, key, sig),
  "ML-DSA-65": (data, key, sig) => key.asymmetricKeyType === "ml-dsa-65" && verify(null, data, key, sig),
  "ML-DSA-87": (data, key, sig) => key.asymmetricKeyType === "ml-dsa-87" && verify(null, data, key, sig),
  EdDSA: (data, key, sig) =>
    (key.asymmetricKeyType === "ed25519" || key.asymmetricKeyType === "ed448") && verify(null, data, key, sig),
  RS256: (data, key, sig) => key.asymmetricKeyType === "rsa" && verify("sha256", data, key, sig),
  ES256: (data, key, sig) =>
    key.asymmetricKeyType === "ec" && verify("sha256", data, { key, dsaEncoding: "ieee-p1363" }, sig),
};

export const CRYSTLCLOUD_ISSUER = "https://accounts.crystlcloud.org/api/auth";

/**
 * Reads and checks the OIDC settings. Returns null for ACCOUNTS=local.
 * OIDC is the default, so a server without its client settings stops with
 * instructions instead of starting with no way to sign in.
 */
export function oidcConfig({ accounts, issuer, clientId, clientSecret, name, accountUrl, publicUrl }) {
  if (accounts === "local") return null;
  if (accounts !== "oidc") throw new Error("ACCOUNTS must be oidc or local");
  issuer ||= CRYSTLCLOUD_ISSUER;
  const missing = [
    ["OIDC_CLIENT_ID", clientId],
    ["OIDC_CLIENT_SECRET", clientSecret],
    ["PUBLIC_URL or CALENDAR_DOMAIN", publicUrl],
  ].filter(([, value]) => !value).map(([key]) => key);
  if (missing.length) {
    const callback = (publicUrl || "https://calendar.example.com") + "/api/v1/oidc/callback";
    const register = issuer === CRYSTLCLOUD_ISSUER
      ? `Register lmnaide with CrystlCloud Accounts. In its checkout, run:\n` +
        `       npm run client -- add "lmnaide" ${callback} --owner you@example.com\n`
      : `Register lmnaide with ${issuer}, using the redirect URI ${callback}.\n`;
    throw new Error(
      `lmnaide signs in with CrystlCloud Accounts unless ACCOUNTS=local, but ${missing.join(", ")} ${missing.length > 1 ? "are" : "is"} not set. Either:\n` +
        `  1. ${register}` +
        `     Then set OIDC_CLIENT_ID and OIDC_CLIENT_SECRET to the values it prints, and CALENDAR_DOMAIN or PUBLIC_URL to this server's public address.\n` +
        `  2. Or set ACCOUNTS=local to use lmnaide's own email and password accounts.`,
    );
  }
  const url = new URL(issuer);
  const local = ["localhost", "127.0.0.1", "[::1]"].includes(url.hostname);
  if (url.protocol !== "https:" && !(local && url.protocol === "http:"))
    throw new Error("OIDC_ISSUER must use https");
  // CrystlCloud Accounts (Better Auth) serves its issuer at /api/auth and the
  // account page at the root. Other issuers set OIDC_ACCOUNT_URL to get the
  // "Manage your account" button.
  if (!accountUrl && url.pathname.replace(/\/$/, "") === "/api/auth") accountUrl = url.origin + "/";
  if (accountUrl && !["http:", "https:"].includes(new URL(accountUrl).protocol))
    throw new Error("OIDC_ACCOUNT_URL must be an http(s) address");
  return {
    issuer: issuer.replace(/\/$/, ""),
    clientId,
    clientSecret,
    name: name || "CrystlCloud",
    accountUrl: accountUrl || null,
    redirectUri: new URL("/api/v1/oidc/callback", publicUrl).href,
  };
}

export function createOidcClient(config) {
  let discovery = null;
  let keys = null;
  const getJson = async (url, init = {}) => {
    const res = await fetch(url, { ...init, signal: AbortSignal.timeout(10000) });
    const data = await res.json().catch(() => null);
    if (!res.ok || !data || typeof data !== "object")
      throw Object.assign(new Error(`OIDC request to ${new URL(url).pathname} failed with ${res.status}`), {
        oauthError: data?.error,
      });
    return data;
  };
  const metadata = async () => {
    if (discovery) return discovery;
    const data = await getJson(`${config.issuer}/.well-known/openid-configuration`);
    if (data.issuer !== config.issuer)
      throw new Error(`Discovery issuer ${data.issuer} does not match OIDC_ISSUER`);
    return (discovery = data);
  };
  const keyFor = async (kid) => {
    // Refetch once for an unknown key ID so key rotation works without a restart.
    for (const fresh of [false, true]) {
      if (fresh || !keys) keys = (await getJson((await metadata()).jwks_uri)).keys ?? [];
      const jwk = keys.find((k) => k.kid === kid) ?? (!kid && keys.length === 1 ? keys[0] : null);
      if (jwk) return createPublicKey({ key: jwk, format: "jwk" });
    }
    throw new Error("ID token was signed with an unknown key");
  };
  const token = async (params) => {
    const basic = Buffer.from(
      `${encodeURIComponent(config.clientId)}:${encodeURIComponent(config.clientSecret)}`,
    ).toString("base64");
    return getJson((await metadata()).token_endpoint, {
      method: "POST",
      headers: {
        Authorization: `Basic ${basic}`,
        "Content-Type": "application/x-www-form-urlencoded",
      },
      body: new URLSearchParams(params),
    });
  };
  const profileFrom = (info) => ({
    email: typeof info.email === "string" ? info.email.trim().toLowerCase() : "",
    name: typeof info.name === "string" ? info.name.trim().slice(0, 100) : "",
    picture: typeof info.picture === "string" ? info.picture : "",
  });

  return {
    async authorizeUrl({ state, nonce, verifier }) {
      const url = new URL((await metadata()).authorization_endpoint);
      url.search = new URLSearchParams({
        response_type: "code",
        client_id: config.clientId,
        redirect_uri: config.redirectUri,
        // offline_access gets a refresh token, so name and photo can be
        // re-read later without another sign-in. Only asked where offered.
        scope: (await metadata()).scopes_supported?.includes("offline_access")
          ? "openid profile email offline_access"
          : "openid profile email",
        state,
        nonce,
        code_challenge: s256(verifier),
        code_challenge_method: "S256",
      }).toString();
      return url.href;
    },

    /** Swaps the code for tokens, verifies the ID token, then reads the profile from userinfo. */
    async signIn({ code, verifier, nonce }) {
      const meta = await metadata();
      const tokens = await token({
        grant_type: "authorization_code",
        code,
        redirect_uri: config.redirectUri,
        code_verifier: verifier,
      });
      if (typeof tokens.id_token !== "string" || typeof tokens.access_token !== "string")
        throw new Error("Token response is missing id_token or access_token");
      const claims = await this.verifyIdToken(tokens.id_token, nonce);
      const info = await getJson(meta.userinfo_endpoint, {
        headers: { Authorization: `Bearer ${tokens.access_token}` },
      });
      if (info.sub !== claims.sub) throw new Error("userinfo sub does not match the ID token");
      return {
        subject: claims.sub,
        ...profileFrom(info),
        refreshToken: typeof tokens.refresh_token === "string" ? tokens.refresh_token : null,
      };
    },

    /**
     * Swaps a refresh token for an access token. The issuer may rotate the
     * refresh token, so store the returned one before doing anything else.
     * A revoked token throws with `revoked` set.
     */
    async refresh(refreshToken) {
      let tokens;
      try {
        tokens = await token({ grant_type: "refresh_token", refresh_token: refreshToken });
      } catch (e) {
        if (e.oauthError === "invalid_grant") e.revoked = true;
        throw e;
      }
      if (typeof tokens.access_token !== "string") throw new Error("Token response is missing access_token");
      return {
        accessToken: tokens.access_token,
        refreshToken: typeof tokens.refresh_token === "string" ? tokens.refresh_token : refreshToken,
      };
    },

    /** Whether the issuer hands out refresh tokens for offline_access. */
    async offersRefresh() {
      try {
        return !!(await metadata()).scopes_supported?.includes("offline_access");
      } catch {
        return false;
      }
    },

    /** The current subject, name and picture for an access token. */
    async userinfo(accessToken) {
      const info = await getJson((await metadata()).userinfo_endpoint, {
        headers: { Authorization: `Bearer ${accessToken}` },
      });
      return { subject: info.sub, ...profileFrom(info) };
    },

    /**
     * Downloads the account's picture as a data URL. Returns null when the
     * account has none, and undefined when it can't be used. Only pictures on
     * the issuer's own origin are fetched, so a crafted claim can't point the
     * server at another address.
     */
    async fetchPicture(url) {
      if (!url) return null;
      let parsed;
      try {
        parsed = new URL(url);
      } catch {
        return undefined;
      }
      if (parsed.origin !== new URL(config.issuer).origin) return undefined;
      const res = await fetch(parsed, { redirect: "error", signal: AbortSignal.timeout(10000) });
      const type = res.headers.get("content-type")?.split(";")[0].trim();
      if (!res.ok || !["image/jpeg", "image/png", "image/webp"].includes(type)) return undefined;
      if (Number(res.headers.get("content-length")) > 512 * 1024) return undefined;
      const bytes = Buffer.from(await res.arrayBuffer());
      if (bytes.length > 512 * 1024) return undefined;
      return `data:${type};base64,${bytes.toString("base64")}`;
    },

    async verifyIdToken(token, nonce) {
      const parts = token.split(".");
      if (parts.length !== 3) throw new Error("ID token is not a JWS");
      const [header, payload] = parts.slice(0, 2).map((p) => JSON.parse(Buffer.from(p, "base64url")));
      const check = ALGORITHMS[header.alg];
      if (!check) throw new Error(`ID token algorithm ${header.alg} is not allowed`);
      const signed = Buffer.from(`${parts[0]}.${parts[1]}`);
      if (!check(signed, await keyFor(header.kid), Buffer.from(parts[2], "base64url")))
        throw new Error("ID token signature is invalid");
      const audiences = [payload.aud].flat();
      const now = Date.now() / 1000;
      if (payload.iss !== config.issuer) throw new Error("ID token issuer does not match");
      if (!audiences.includes(config.clientId)) throw new Error("ID token audience does not match");
      if (audiences.length > 1 && payload.azp !== config.clientId)
        throw new Error("ID token authorized party does not match");
      if (typeof payload.exp !== "number" || payload.exp < now - 60) throw new Error("ID token expired");
      if (payload.nonce !== nonce) throw new Error("ID token nonce does not match");
      if (typeof payload.sub !== "string" || !payload.sub) throw new Error("ID token has no subject");
      return payload;
    },
  };
}
