import assert from "node:assert/strict";
import {generateKeyPairSync} from "node:crypto";
import test from "node:test";
import {FirebaseRecoveryPushSender} from "./firebase-push.js";
import type {GuardianDevice} from "./types.js";

test("FCM sender mints OAuth token and sends an FID-targeted high-priority REST message", async () => {
  const {privateKey} = generateKeyPairSync("rsa", {
    modulusLength: 2048,
    privateKeyEncoding: {type: "pkcs8", format: "pem"},
    publicKeyEncoding: {type: "spki", format: "pem"},
  });
  const originalFetch = globalThis.fetch;
  const calls: Array<{url: string; init?: RequestInit}> = [];
  globalThis.fetch = async (input: string | URL | Request, init?: RequestInit): Promise<Response> => {
    const url = input instanceof Request ? input.url : input.toString();
    calls.push({url, init});
    if (url === "https://oauth2.googleapis.com/token") {
      const form = new URLSearchParams(String(init?.body));
      assert.equal(form.get("grant_type"), "urn:ietf:params:oauth:grant-type:jwt-bearer");
      assert.equal(form.get("assertion")?.split(".").length, 3);
      return new Response(JSON.stringify({access_token: "test-access-token", expires_in: 3600}), {status: 200});
    }
    assert.equal(url, "https://fcm.googleapis.com/v1/projects/hatzilu-test/messages:send");
    assert.equal(new Headers(init?.headers).get("authorization"), "Bearer test-access-token");
    const body = JSON.parse(String(init?.body)) as {
      message: {fid: string; data: Record<string, string>; android: Record<string, string>};
    };
    assert.equal(body.message.fid, "test-firebase-installation-id");
    assert.equal(body.message.data.type, "protection_recovery");
    assert.deepEqual(body.message.android, {
      priority: "HIGH",
      ttl: "120s",
      collapse_key: "hatzilu_protection_recovery",
    });
    return new Response(JSON.stringify({name: "projects/hatzilu-test/messages/message-1"}), {status: 200});
  };

  try {
    const sender = new FirebaseRecoveryPushSender({
      projectId: "hatzilu-test",
      clientEmail: "guardian@hatzilu-test.iam.gserviceaccount.com",
      privateKey,
    });
    const messageId = await sender.sendRecovery({
      deviceId: "11111111-1111-4111-8111-111111111111",
      fcmInstallationId: "test-firebase-installation-id",
    } as GuardianDevice);
    assert.equal(messageId, "projects/hatzilu-test/messages/message-1");
    assert.equal(calls.length, 2);
  } finally {
    globalThis.fetch = originalFetch;
  }
});
