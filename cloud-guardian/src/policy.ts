import type {GuardianDevice} from "./types.js";

export const HEARTBEAT_HEALTHY_DEADLINE_MS = 180_000;
export const HEARTBEAT_UNHEALTHY_DEADLINE_MS = 30_000;
export const RECOVERY_PUSH_COOLDOWN_MS = 10 * 60_000;

export async function hashSecret(secret: string): Promise<string> {
  const digest = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(secret));
  return [...new Uint8Array(digest)].map(value => value.toString(16).padStart(2, "0")).join("");
}

export async function verifySecret(secret: string, expectedHash: string): Promise<boolean> {
  const actual = await hashSecret(secret);
  if (actual.length !== expectedHash.length) return false;
  let difference = 0;
  for (let index = 0; index < actual.length; index++) {
    difference |= actual.charCodeAt(index) ^ expectedHash.charCodeAt(index);
  }
  return difference === 0;
}

export function heartbeatDeadline(
  now: number,
  protectionExpected: boolean,
  healthStatus: string,
  audioFrameAgeMs: number,
  detectorHeartbeatAgeMs: number,
): number {
  if (!protectionExpected) return 0;
  const healthy = healthStatus === "ACTIVE" && inRange(audioFrameAgeMs, 0, 60_000) &&
    inRange(detectorHeartbeatAgeMs, 0, 60_000);
  return now + (healthy ? HEARTBEAT_HEALTHY_DEADLINE_MS : HEARTBEAT_UNHEALTHY_DEADLINE_MS);
}

function inRange(value: number, min: number, max: number): boolean {
  return Number.isFinite(value) && value >= min && value <= max;
}

export function recoveryDue(device: GuardianDevice, now: number): boolean {
  return !device.disabled && device.protectionExpected && device.deadlineAt > 0 &&
    device.deadlineAt <= now && device.nextPushAllowedAt <= now;
}
