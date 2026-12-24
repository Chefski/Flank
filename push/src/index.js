import { DurableObject } from "cloudflare:workers";

import { APNs, ENVIRONMENTS } from "./apns.js";
import { Hub, NotFollowable } from "./hub.js";

/** One for all matches, so that they share Apple's token and one alarm. */
export class MatchHub extends DurableObject {
  constructor(ctx, env) {
    super(ctx, env);
    const now = () => Math.floor(Date.now() / 1000);
    const request = (...args) => fetch(...args);
    const apns = new APNs({
      keys: {
        production: { key: env.APNS_KEY_PRODUCTION, keyID: env.APNS_KEY_ID_PRODUCTION },
        sandbox: { key: env.APNS_KEY_SANDBOX, keyID: env.APNS_KEY_ID_SANDBOX },
      },
      teamID: env.TEAM_ID, bundleID: env.BUNDLE_ID,
      storage: ctx.storage, fetch: request, now,
    });
    this.hub = new Hub({ storage: ctx.storage, apns, apiHost: env.API_HOST, fetch: request, now });
  }

  /** Errors lose their type on the way out of a Durable Object, so this returns an answer. */
  async channel(environment, matchID) {
    try {
      return { status: 200, body: { channel: await this.hub.channel(environment, matchID) } };
    } catch (error) {
      if (error instanceof NotFollowable) return { status: 409, body: { error: error.message } };
      console.error(`following ${matchID} (${environment}): ${error.message}`);
      return { status: 503, body: { error: "Try again later" } };
    }
  }

  async alarm() {
    await this.hub.run();
  }
}

export default {
  async fetch(request, env) {
    const answer = (status, body) => Response.json(body, { status, headers: { "cache-control": "no-store" } });
    const [, environment, id] =
      new URL(request.url).pathname.match(/^\/v1\/([a-z]+)\/matches\/([1-9]\d{0,8})\/channel$/) ?? [];
    if (!ENVIRONMENTS.includes(environment)) return answer(404, { error: "Not found" });
    if (request.method !== "POST") return answer(405, { error: "Use POST" });

    const { success } = await env.LIMITER.limit({ key: request.headers.get("cf-connecting-ip") ?? "none" });
    if (!success) return answer(429, { error: "Too many requests" });

    const { status, body } = await env.HUB.getByName("hub").channel(environment, Number(id));
    return answer(status, body);
  },
};
