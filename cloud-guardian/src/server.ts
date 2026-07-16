import {RECOVERY_PUSH_COOLDOWN_MS, hashSecret, heartbeatDeadline, verifySecret} from "./policy.js";
import type {DeviceRepository, GuardianDevice, RecoveryPushSender} from "./types.js";

const MAX_SWEEP_BATCH = 50;
const MAX_BODY_BYTES = 32 * 1024;
const STALE_DEVICE_RETENTION_MS = 30 * 24 * 60 * 60_000;

export async function handleRequest(
  request: Request,
  repository: DeviceRepository,
  pushSender: RecoveryPushSender,
  now: number = Date.now(),
): Promise<Response> {
  try {
    const url = new URL(request.url);
    if (request.method === "GET" && url.pathname === "/healthz") {
      return jsonResponse(200, {ok: true});
    }
    if (request.method !== "POST") throw new HttpError(404, "not_found");
    const body = await readJsonBody(request);

    if (url.pathname === "/v1/register") {
      const deviceId = requiredDeviceId(body.deviceId);
      const deviceSecret = requiredString(body.deviceSecret, 32, 160);
      const existing = await repository.get(deviceId);
      if (existing && !await verifySecret(deviceSecret, existing.secretHash)) {
        throw new HttpError(409, "device_already_registered");
      }
      await repository.upsertRegistration({
        deviceId,
        secretHash: await hashSecret(deviceSecret),
        fcmInstallationId: requiredString(body.fcmInstallationId, 10, 512),
        appVersion: requiredString(body.appVersion, 1, 40),
        androidSdk: boundedNumber(body.androidSdk, 26, 100),
        manufacturer: requiredString(body.manufacturer, 1, 80),
        model: requiredString(body.model, 1, 80),
      }, now);
      return jsonResponse(201, {ok: true, serverTime: now});
    }

    if (!["/v1/heartbeat", "/v1/recovery-ack", "/v1/unregister"].includes(url.pathname)) {
      throw new HttpError(404, "not_found");
    }
    const device = await authenticate(request, body, repository);
    if (url.pathname === "/v1/heartbeat") {
      // The device timestamp is validated only for shape. Recovery deadlines always use trusted server time,
      // so a phone with a badly configured clock cannot create a false recovery incident.
      boundedNumber(body.sentAt, 1, Number.MAX_SAFE_INTEGER);
      const protectionExpected = body.protectionExpected === true;
      const healthStatus = requiredString(body.healthStatus, 1, 40);
      const listeningState = requiredString(body.listeningState, 1, 80);
      const audioAge = boundedNumber(body.audioFrameAgeMs, -1, 86_400_000);
      const detectorAge = boundedNumber(body.detectorHeartbeatAgeMs, -1, 86_400_000);
      await repository.updateHeartbeat(device.deviceId, {
        appVersion: requiredString(body.appVersion, 1, 40),
        protectionExpected,
        healthStatus,
        listeningState,
        deadlineAt: heartbeatDeadline(now, protectionExpected, healthStatus, audioAge, detectorAge),
        now,
      });
      return jsonResponse(200, {ok: true, serverTime: now, nextHeartbeatInMs: 60_000});
    }
    if (url.pathname === "/v1/recovery-ack") {
      await repository.markRecoveryAck(device.deviceId, now, requiredString(body.outcome, 1, 80));
      return jsonResponse(200, {ok: true});
    }
    if (url.pathname === "/v1/unregister") {
      await repository.remove(device.deviceId);
      return new Response(null, {status: 204});
    }
    throw new HttpError(404, "not_found");
  } catch (failure) {
    const status = failure instanceof HttpError ? failure.status : 500;
    const code = failure instanceof HttpError ? failure.code : "internal_error";
    if (status >= 500) console.error("guardian_request_failed", failure instanceof Error ? failure.name : "unknown");
    return jsonResponse(status, {ok: false, error: code});
  }
}

export type SweepResult = {ok: true; inspected: number; sent: number; failed: number; removed: number};

export async function runSweep(
  repository: DeviceRepository,
  pushSender: RecoveryPushSender,
  now: number = Date.now(),
): Promise<SweepResult> {
  const due = await repository.listDue(now, MAX_SWEEP_BATCH);
  let sent = 0;
  let failed = 0;
  for (const candidate of due) {
    const claimed = await repository.claimRecovery(candidate.deviceId, now, RECOVERY_PUSH_COOLDOWN_MS);
    if (!claimed) continue;
    try {
      const messageId = await pushSender.sendRecovery(claimed);
      await repository.markPushResult(claimed.deviceId, Date.now(), messageId, "");
      sent++;
    } catch (failure) {
      const name = failure instanceof Error ? failure.name : "push_error";
      await repository.markPushResult(claimed.deviceId, Date.now(), "", name);
      failed++;
    }
  }
  const removed = await repository.removeStale(now - STALE_DEVICE_RETENTION_MS, MAX_SWEEP_BATCH);
  return {ok: true, inspected: due.length, sent, failed, removed};
}

async function authenticate(
  request: Request,
  body: Record<string, unknown>,
  repository: DeviceRepository,
): Promise<GuardianDevice> {
  const deviceId = requiredDeviceId(body.deviceId);
  const header = request.headers.get("Authorization") ?? "";
  if (!header.startsWith("Bearer ")) throw new HttpError(401, "unauthorized");
  const device = await repository.get(deviceId);
  if (!device || !await verifySecret(header.slice(7), device.secretHash)) throw new HttpError(401, "unauthorized");
  return device;
}

async function readJsonBody(request: Request): Promise<Record<string, unknown>> {
  const declaredLength = Number.parseInt(request.headers.get("content-length") ?? "0", 10);
  if (Number.isFinite(declaredLength) && declaredLength > MAX_BODY_BYTES) throw new HttpError(413, "request_too_large");
  const text = await request.text();
  if (new TextEncoder().encode(text).byteLength > MAX_BODY_BYTES) throw new HttpError(413, "request_too_large");
  try {
    const parsed: unknown = JSON.parse(text);
    if (!parsed || typeof parsed !== "object" || Array.isArray(parsed)) throw new Error("not_object");
    return parsed as Record<string, unknown>;
  } catch {
    throw new HttpError(400, "invalid_request");
  }
}

function jsonResponse(status: number, body: Record<string, unknown>): Response {
  return new Response(JSON.stringify(body), {
    status,
    headers: {"content-type": "application/json; charset=utf-8", "cache-control": "no-store"},
  });
}

function requiredString(value: unknown, min: number, max: number): string {
  if (typeof value !== "string" || value.length < min || value.length > max) throw new HttpError(400, "invalid_request");
  return value;
}

function requiredDeviceId(value: unknown): string {
  const deviceId = requiredString(value, 36, 36);
  if (!/^[0-9a-f]{8}-[0-9a-f]{4}-[1-5][0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}$/i.test(deviceId)) {
    throw new HttpError(400, "invalid_request");
  }
  return deviceId;
}

function boundedNumber(value: unknown, min: number, max: number): number {
  if (typeof value !== "number" || !Number.isFinite(value) || value < min || value > max) {
    throw new HttpError(400, "invalid_request");
  }
  return value;
}

class HttpError extends Error {
  constructor(readonly status: number, readonly code: string) {
    super(code);
  }
}
