export type GuardianDevice = {
  deviceId: string;
  secretHash: string;
  fcmInstallationId: string;
  appVersion: string;
  androidSdk: number;
  manufacturer: string;
  model: string;
  registeredAt: number;
  updatedAt: number;
  lastHeartbeatAt: number;
  protectionExpected: boolean;
  healthStatus: string;
  listeningState: string;
  deadlineAt: number;
  nextPushAllowedAt: number;
  lastPushAt: number;
  lastPushMessageId: string;
  lastRecoveryAckAt: number;
  lastRecoveryOutcome: string;
  disabled: boolean;
};

export type DeviceRegistration = Omit<GuardianDevice,
  "registeredAt" | "updatedAt" | "lastHeartbeatAt" | "protectionExpected" | "healthStatus" |
  "listeningState" | "deadlineAt" | "nextPushAllowedAt" | "lastPushAt" | "lastPushMessageId" |
  "lastRecoveryAckAt" | "lastRecoveryOutcome" | "disabled">;

export type HeartbeatUpdate = {
  appVersion: string;
  protectionExpected: boolean;
  healthStatus: string;
  listeningState: string;
  deadlineAt: number;
  now: number;
};

export interface DeviceRepository {
  upsertRegistration(registration: DeviceRegistration, now: number): Promise<void>;
  get(deviceId: string): Promise<GuardianDevice | null>;
  updateHeartbeat(deviceId: string, update: HeartbeatUpdate): Promise<void>;
  listDue(now: number, limit: number): Promise<GuardianDevice[]>;
  claimRecovery(deviceId: string, now: number, cooldownMs: number): Promise<GuardianDevice | null>;
  markPushResult(deviceId: string, now: number, messageId: string, error: string): Promise<void>;
  markRecoveryAck(deviceId: string, now: number, outcome: string): Promise<void>;
  removeStale(before: number, limit: number): Promise<number>;
  remove(deviceId: string): Promise<void>;
}

export interface RecoveryPushSender {
  sendRecovery(device: GuardianDevice): Promise<string>;
}
