import assert from "node:assert/strict";
import test from "node:test";
import {
  HEARTBEAT_HEALTHY_DEADLINE_MS,
  HEARTBEAT_UNHEALTHY_DEADLINE_MS,
  hashSecret,
  heartbeatDeadline,
  recoveryDue,
  verifySecret,
} from "./policy.js";
import type {GuardianDevice} from "./types.js";

test("healthy real audio heartbeat receives three minute deadline", () => {
  assert.equal(heartbeatDeadline(1_000, true, "ACTIVE", 100, 200), 1_000 + HEARTBEAT_HEALTHY_DEADLINE_MS);
});

test("process heartbeat without fresh audio becomes due quickly", () => {
  assert.equal(heartbeatDeadline(1_000, true, "ACTIVE", 90_000, 200), 1_000 + HEARTBEAT_UNHEALTHY_DEADLINE_MS);
});

test("disabled local protection is never considered due", () => {
  assert.equal(heartbeatDeadline(1_000, false, "INACTIVE", -1, -1), 0);
});

test("device secrets are compared without storing plaintext", async () => {
  const hash = await hashSecret("correct-secret");
  assert.equal(await verifySecret("correct-secret", hash), true);
  assert.equal(await verifySecret("wrong-secret", hash), false);
});

test("recovery respects expected state and cooldown", () => {
  const device = {disabled: false, protectionExpected: true, deadlineAt: 10, nextPushAllowedAt: 0} as GuardianDevice;
  assert.equal(recoveryDue(device, 11), true);
  assert.equal(recoveryDue({...device, protectionExpected: false}, 11), false);
  assert.equal(recoveryDue({...device, nextPushAllowedAt: 20}, 11), false);
});
