import {recoveryDue} from "./policy.js";
import type {DeviceRegistration, DeviceRepository, GuardianDevice, HeartbeatUpdate} from "./types.js";

type GuardianDeviceRow = {
  device_id: string;
  secret_hash: string;
  fcm_installation_id: string;
  app_version: string;
  android_sdk: number;
  manufacturer: string;
  model: string;
  registered_at: number;
  updated_at: number;
  last_heartbeat_at: number;
  protection_expected: number;
  health_status: string;
  listening_state: string;
  deadline_at: number;
  next_push_allowed_at: number;
  last_push_at: number;
  last_push_message_id: string;
  last_recovery_ack_at: number;
  last_recovery_outcome: string;
  disabled: number;
};

export class D1DeviceRepository implements DeviceRepository {
  constructor(private readonly database: D1Database) {}

  async upsertRegistration(registration: DeviceRegistration, now: number): Promise<void> {
    await this.database.prepare(`
      INSERT INTO guardian_devices (
        device_id, secret_hash, fcm_installation_id, app_version, android_sdk, manufacturer, model,
        registered_at, updated_at, last_heartbeat_at, protection_expected, health_status,
        listening_state, deadline_at, next_push_allowed_at, last_push_at, last_push_message_id,
        last_recovery_ack_at, last_recovery_outcome, disabled
      ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, 0, 0, 'UNKNOWN', 'UNKNOWN', 0, 0, 0, '', 0, '', 0)
      ON CONFLICT(device_id) DO UPDATE SET
        secret_hash = excluded.secret_hash,
        fcm_installation_id = excluded.fcm_installation_id,
        app_version = excluded.app_version,
        android_sdk = excluded.android_sdk,
        manufacturer = excluded.manufacturer,
        model = excluded.model,
        updated_at = excluded.updated_at,
        disabled = 0
      WHERE guardian_devices.secret_hash = excluded.secret_hash
    `).bind(
      registration.deviceId,
      registration.secretHash,
      registration.fcmInstallationId,
      registration.appVersion,
      registration.androidSdk,
      registration.manufacturer,
      registration.model,
      now,
      now,
    ).run();
  }

  async get(deviceId: string): Promise<GuardianDevice | null> {
    return mapRow(await this.database.prepare("SELECT * FROM guardian_devices WHERE device_id = ?")
      .bind(deviceId).first<GuardianDeviceRow>());
  }

  async updateHeartbeat(deviceId: string, update: HeartbeatUpdate): Promise<void> {
    const result = await this.database.prepare(`
      UPDATE guardian_devices SET
        app_version = ?, protection_expected = ?, health_status = ?, listening_state = ?,
        deadline_at = ?, last_heartbeat_at = ?, updated_at = ?, disabled = 0,
        last_recovery_outcome = CASE WHEN ? = 'ACTIVE' THEN 'healthy_heartbeat' ELSE last_recovery_outcome END
      WHERE device_id = ?
    `).bind(
      update.appVersion,
      update.protectionExpected ? 1 : 0,
      update.healthStatus,
      update.listeningState,
      update.deadlineAt,
      update.now,
      update.now,
      update.healthStatus,
      deviceId,
    ).run();
    if ((result.meta.changes ?? 0) === 0) throw new Error("device_not_found");
  }

  async listDue(now: number, limit: number): Promise<GuardianDevice[]> {
    const rows = await this.database.prepare(`
      SELECT * FROM guardian_devices
      WHERE disabled = 0 AND protection_expected = 1 AND deadline_at > 0
        AND deadline_at <= ? AND next_push_allowed_at <= ?
      ORDER BY deadline_at ASC LIMIT ?
    `).bind(now, now, limit).all<GuardianDeviceRow>();
    return rows.results.map(mapRequiredRow).filter(device => recoveryDue(device, now));
  }

  async claimRecovery(deviceId: string, now: number, cooldownMs: number): Promise<GuardianDevice | null> {
    const result = await this.database.prepare(`
      UPDATE guardian_devices SET
        last_push_at = ?, next_push_allowed_at = ?, last_recovery_outcome = 'push_claimed', updated_at = ?
      WHERE device_id = ? AND disabled = 0 AND protection_expected = 1 AND deadline_at > 0
        AND deadline_at <= ? AND next_push_allowed_at <= ?
    `).bind(now, now + cooldownMs, now, deviceId, now, now).run();
    if ((result.meta.changes ?? 0) === 0) return null;
    return this.get(deviceId);
  }

  async markPushResult(deviceId: string, now: number, messageId: string, error: string): Promise<void> {
    const outcome = error ? `push_failed:${error.slice(0, 80)}` : "push_sent";
    await this.database.prepare(`
      UPDATE guardian_devices SET last_push_message_id = ?, last_recovery_outcome = ?, updated_at = ?
      WHERE device_id = ?
    `).bind(messageId.slice(0, 512), outcome, now, deviceId).run();
  }

  async markRecoveryAck(deviceId: string, now: number, outcome: string): Promise<void> {
    await this.database.prepare(`
      UPDATE guardian_devices SET last_recovery_ack_at = ?, last_recovery_outcome = ?, updated_at = ?
      WHERE device_id = ?
    `).bind(now, outcome.slice(0, 80), now, deviceId).run();
  }

  async removeStale(before: number, limit: number): Promise<number> {
    const result = await this.database.prepare(`
      DELETE FROM guardian_devices WHERE device_id IN (
        SELECT device_id FROM guardian_devices WHERE updated_at < ? ORDER BY updated_at ASC LIMIT ?
      )
    `).bind(before, limit).run();
    return result.meta.changes ?? 0;
  }

  async remove(deviceId: string): Promise<void> {
    await this.database.prepare("DELETE FROM guardian_devices WHERE device_id = ?").bind(deviceId).run();
  }
}

function mapRow(row: GuardianDeviceRow | null): GuardianDevice | null {
  return row ? mapRequiredRow(row) : null;
}

function mapRequiredRow(row: GuardianDeviceRow): GuardianDevice {
  return {
    deviceId: row.device_id,
    secretHash: row.secret_hash,
    fcmInstallationId: row.fcm_installation_id,
    appVersion: row.app_version,
    androidSdk: row.android_sdk,
    manufacturer: row.manufacturer,
    model: row.model,
    registeredAt: row.registered_at,
    updatedAt: row.updated_at,
    lastHeartbeatAt: row.last_heartbeat_at,
    protectionExpected: row.protection_expected === 1,
    healthStatus: row.health_status,
    listeningState: row.listening_state,
    deadlineAt: row.deadline_at,
    nextPushAllowedAt: row.next_push_allowed_at,
    lastPushAt: row.last_push_at,
    lastPushMessageId: row.last_push_message_id,
    lastRecoveryAckAt: row.last_recovery_ack_at,
    lastRecoveryOutcome: row.last_recovery_outcome,
    disabled: row.disabled === 1,
  };
}
