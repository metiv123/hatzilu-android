import assert from "node:assert/strict";
import test from "node:test";
import {hashSecret} from "./policy.js";
import {handleRequest, runSweep} from "./server.js";
import type {DeviceRegistration, DeviceRepository, GuardianDevice, HeartbeatUpdate, RecoveryPushSender} from "./types.js";

class MemoryRepository implements DeviceRepository {
  device: GuardianDevice | null = null;

  async upsertRegistration(registration: DeviceRegistration, now: number) {
    this.device = {
      ...registration,
      registeredAt: now,
      updatedAt: now,
      lastHeartbeatAt: 0,
      protectionExpected: false,
      healthStatus: "UNKNOWN",
      listeningState: "UNKNOWN",
      deadlineAt: 0,
      nextPushAllowedAt: 0,
      lastPushAt: 0,
      lastPushMessageId: "",
      lastRecoveryAckAt: 0,
      lastRecoveryOutcome: "",
      disabled: false,
    };
  }
  async get(deviceId: string) { return this.device?.deviceId === deviceId ? this.device : null; }
  async updateHeartbeat(_deviceId: string, update: HeartbeatUpdate) {
    if (!this.device) throw new Error("missing_device");
    this.device = {...this.device, ...update, lastHeartbeatAt: update.now, updatedAt: update.now};
  }
  async listDue(now: number) {
    return this.device && this.device.protectionExpected && this.device.deadlineAt > 0 &&
      this.device.deadlineAt <= now && this.device.nextPushAllowedAt <= now ? [this.device] : [];
  }
  async claimRecovery(_deviceId: string, now: number, cooldownMs: number) {
    if (!this.device || this.device.nextPushAllowedAt > now) return null;
    this.device = {...this.device, nextPushAllowedAt: now + cooldownMs, lastPushAt: now};
    return this.device;
  }
  async markPushResult(_deviceId: string, now: number, messageId: string, error: string) {
    if (this.device) this.device = {...this.device, updatedAt: now, lastPushMessageId: messageId, lastRecoveryOutcome: error};
  }
  async markRecoveryAck(_deviceId: string, now: number, outcome: string) {
    if (this.device) this.device = {...this.device, lastRecoveryAckAt: now, lastRecoveryOutcome: outcome};
  }
  async removeStale(before: number) {
    if (this.device && this.device.updatedAt < before) { this.device = null; return 1; }
    return 0;
  }
  async remove() { this.device = null; }
}

class FakePushSender implements RecoveryPushSender {
  calls = 0;
  async sendRecovery() { this.calls++; return `message-${this.calls}`; }
}

const base = "https://guardian.example";
const request = (path: string, body?: Record<string, unknown>, secret?: string) => new Request(`${base}${path}`, {
  method: "POST",
  headers: {"content-type": "application/json", ...(secret ? {authorization: `Bearer ${secret}`} : {})},
  body: JSON.stringify(body ?? {}),
});

test("registration, authenticated heartbeat and scheduled recovery form one guarded flow", async () => {
  const repository = new MemoryRepository();
  const push = new FakePushSender();
  const secret = "12345678901234567890123456789012";
  const registeredAt = Date.now();
  const registration = await handleRequest(request("/v1/register", {
    deviceId: "11111111-1111-4111-8111-111111111111",
    deviceSecret: secret,
    fcmInstallationId: "test-installation-id",
    appVersion: "3.0.7",
    androidSdk: 35,
    manufacturer: "Test",
    model: "Phone",
  }), repository, push, registeredAt);
  assert.equal(registration.status, 201);
  assert.equal(repository.device?.secretHash, await hashSecret(secret));

  const hijack = await handleRequest(request("/v1/register", {
    deviceId: repository.device?.deviceId,
    deviceSecret: "abcdefghijklmnopqrstuvwxyz123456",
    fcmInstallationId: "attacker-installation",
    appVersion: "3.0.7",
    androidSdk: 35,
    manufacturer: "Test",
    model: "Phone",
  }), repository, push, registeredAt);
  assert.equal(hijack.status, 409);
  assert.equal(repository.device?.fcmInstallationId, "test-installation-id");

  const unauthorized = await handleRequest(request("/v1/heartbeat", {
    deviceId: repository.device?.deviceId,
  }, "wrong-secret"), repository, push, registeredAt);
  assert.equal(unauthorized.status, 401);

  const heartbeat = await handleRequest(request("/v1/heartbeat", {
    deviceId: repository.device?.deviceId,
    sentAt: registeredAt,
    protectionExpected: true,
    healthStatus: "ACTIVE",
    listeningState: "LISTENING",
    audioFrameAgeMs: 5,
    detectorHeartbeatAgeMs: 5,
    appVersion: "3.0.7",
  }, secret), repository, push, registeredAt);
  assert.equal(heartbeat.status, 200);

  const wrongPhoneClock = await handleRequest(request("/v1/heartbeat", {
    deviceId: repository.device?.deviceId,
    sentAt: 1,
    protectionExpected: true,
    healthStatus: "ACTIVE",
    listeningState: "LISTENING",
    audioFrameAgeMs: 5,
    detectorHeartbeatAgeMs: 5,
    appVersion: "3.0.7",
  }, secret), repository, push, registeredAt);
  assert.equal(wrongPhoneClock.status, 200);

  repository.device = repository.device && {...repository.device, deadlineAt: registeredAt - 1};
  const sweep = await runSweep(repository, push, registeredAt);
  assert.equal(sweep.sent, 1);
  assert.equal(push.calls, 1);
  const secondSweep = await runSweep(repository, push, registeredAt);
  assert.equal(secondSweep.sent, 0);
  assert.equal(push.calls, 1);
});

test("invalid, oversized and unknown requests are rejected without storage", async () => {
  const repository = new MemoryRepository();
  const push = new FakePushSender();
  assert.equal((await handleRequest(new Request(`${base}/v1/register`, {method: "POST", body: "{"}), repository, push)).status, 400);
  assert.equal((await handleRequest(request("/missing"), repository, push)).status, 404);
  const oversized = new Request(`${base}/v1/register`, {
    method: "POST",
    headers: {"content-length": "40000"},
    body: "{}",
  });
  assert.equal((await handleRequest(oversized, repository, push)).status, 413);
});
