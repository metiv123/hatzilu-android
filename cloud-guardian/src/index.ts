import {D1DeviceRepository} from "./d1-repository.js";
import {FirebaseRecoveryPushSender} from "./firebase-push.js";
import {handleRequest, runSweep} from "./server.js";

export interface Env {
  DB: D1Database;
  FIREBASE_PROJECT_ID: string;
  FIREBASE_CLIENT_EMAIL: string;
  FIREBASE_PRIVATE_KEY: string;
}

function dependencies(environment: Env) {
  return {
    repository: new D1DeviceRepository(environment.DB),
    pushSender: new FirebaseRecoveryPushSender({
      projectId: environment.FIREBASE_PROJECT_ID,
      clientEmail: environment.FIREBASE_CLIENT_EMAIL,
      privateKey: environment.FIREBASE_PRIVATE_KEY,
    }),
  };
}

export default {
  async fetch(request: Request, environment: Env): Promise<Response> {
    const {repository, pushSender} = dependencies(environment);
    return handleRequest(request, repository, pushSender);
  },

  async scheduled(_controller: ScheduledController, environment: Env, context: ExecutionContext): Promise<void> {
    const {repository, pushSender} = dependencies(environment);
    context.waitUntil(runSweep(repository, pushSender).then(result => {
      console.log("guardian_sweep", JSON.stringify(result));
    }));
  },
} satisfies ExportedHandler<Env>;
