CREATE TABLE IF NOT EXISTS guardian_devices (
  device_id TEXT PRIMARY KEY NOT NULL,
  secret_hash TEXT NOT NULL,
  fcm_installation_id TEXT NOT NULL,
  app_version TEXT NOT NULL,
  android_sdk INTEGER NOT NULL,
  manufacturer TEXT NOT NULL,
  model TEXT NOT NULL,
  registered_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  last_heartbeat_at INTEGER NOT NULL DEFAULT 0,
  protection_expected INTEGER NOT NULL DEFAULT 0 CHECK (protection_expected IN (0, 1)),
  health_status TEXT NOT NULL DEFAULT 'UNKNOWN',
  listening_state TEXT NOT NULL DEFAULT 'UNKNOWN',
  deadline_at INTEGER NOT NULL DEFAULT 0,
  next_push_allowed_at INTEGER NOT NULL DEFAULT 0,
  last_push_at INTEGER NOT NULL DEFAULT 0,
  last_push_message_id TEXT NOT NULL DEFAULT '',
  last_recovery_ack_at INTEGER NOT NULL DEFAULT 0,
  last_recovery_outcome TEXT NOT NULL DEFAULT '',
  disabled INTEGER NOT NULL DEFAULT 0 CHECK (disabled IN (0, 1))
);

CREATE INDEX IF NOT EXISTS guardian_devices_due
  ON guardian_devices (protection_expected, disabled, deadline_at, next_push_allowed_at);

CREATE INDEX IF NOT EXISTS guardian_devices_updated
  ON guardian_devices (updated_at);
