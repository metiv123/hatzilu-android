import type {GuardianDevice, RecoveryPushSender} from "./types.js";

const OAUTH_SCOPE = "https://www.googleapis.com/auth/firebase.messaging";
const OAUTH_AUDIENCE = "https://oauth2.googleapis.com/token";

type AccessToken = {value: string; expiresAt: number};
let cachedAccessToken: AccessToken | null = null;

export type FirebasePushConfiguration = {
  projectId: string;
  clientEmail: string;
  privateKey: string;
};

export class FirebaseRecoveryPushSender implements RecoveryPushSender {
  constructor(private readonly configuration: FirebasePushConfiguration) {}

  async sendRecovery(device: GuardianDevice): Promise<string> {
    const token = await getAccessToken(this.configuration);
    const response = await fetch(
      `https://fcm.googleapis.com/v1/projects/${encodeURIComponent(this.configuration.projectId)}/messages:send`,
      {
        method: "POST",
        headers: {authorization: `Bearer ${token}`, "content-type": "application/json"},
        body: JSON.stringify({
          message: {
            fid: device.fcmInstallationId,
            data: {type: "protection_recovery", guardianDeviceId: device.deviceId},
            android: {priority: "HIGH", ttl: "120s", collapse_key: "hatzilu_protection_recovery"},
          },
        }),
      },
    );
    if (!response.ok) throw namedError(`fcm_http_${response.status}`);
    const body = await response.json<{name?: string}>();
    if (!body.name) throw namedError("fcm_invalid_response");
    return body.name;
  }
}

async function getAccessToken(configuration: FirebasePushConfiguration): Promise<string> {
  const now = Date.now();
  if (cachedAccessToken && cachedAccessToken.expiresAt > now + 5 * 60_000) return cachedAccessToken.value;
  const issuedAt = Math.floor(now / 1000);
  const unsigned = `${base64UrlJson({alg: "RS256", typ: "JWT"})}.${base64UrlJson({
    iss: configuration.clientEmail,
    scope: OAUTH_SCOPE,
    aud: OAUTH_AUDIENCE,
    iat: issuedAt,
    exp: issuedAt + 3600,
  })}`;
  const privateKey = await crypto.subtle.importKey(
    "pkcs8",
    pemToArrayBuffer(configuration.privateKey),
    {name: "RSASSA-PKCS1-v1_5", hash: "SHA-256"},
    false,
    ["sign"],
  );
  const signature = await crypto.subtle.sign("RSASSA-PKCS1-v1_5", privateKey, new TextEncoder().encode(unsigned));
  const assertion = `${unsigned}.${base64UrlBytes(new Uint8Array(signature))}`;
  const response = await fetch(OAUTH_AUDIENCE, {
    method: "POST",
    headers: {"content-type": "application/x-www-form-urlencoded"},
    body: new URLSearchParams({
      grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
      assertion,
    }),
  });
  if (!response.ok) throw namedError(`oauth_http_${response.status}`);
  const body = await response.json<{access_token?: string; expires_in?: number}>();
  if (!body.access_token || !body.expires_in) throw namedError("oauth_invalid_response");
  cachedAccessToken = {value: body.access_token, expiresAt: now + body.expires_in * 1000};
  return body.access_token;
}

function base64UrlJson(value: Record<string, unknown>): string {
  return base64UrlBytes(new TextEncoder().encode(JSON.stringify(value)));
}

function base64UrlBytes(bytes: Uint8Array): string {
  let binary = "";
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/=/g, "").replace(/\+/g, "-").replace(/\//g, "_");
}

function pemToArrayBuffer(pem: string): ArrayBuffer {
  const base64 = pem.replace(/\\n/g, "\n").replace(/-----BEGIN PRIVATE KEY-----|-----END PRIVATE KEY-----|\s/g, "");
  const binary = atob(base64);
  const bytes = new Uint8Array(binary.length);
  for (let index = 0; index < binary.length; index++) bytes[index] = binary.charCodeAt(index);
  return bytes.buffer;
}

function namedError(name: string): Error {
  const error = new Error(name);
  error.name = name;
  return error;
}
