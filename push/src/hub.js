// Keeps the channel of every followed match, and sends what changes to it.

import { canFollow, contentState, isSameNews } from "./state.js";

/** The API's own answers are up to 30 s old while a match is live, so asking more is no use. */
const POLL_LIVE = 30;
const POLL_WAITING = 120;
/** Below the 10 minutes after which the activity says that its updates have paused. */
const HEARTBEAT = 5 * 60;
const STALE_AFTER = 10 * 60;
/** How long a final score stays on the Lock Screen. */
const LINGERS_FOR = 30 * 60;
/** The system ends an activity after eight hours, so no one is left on a channel by then. */
const LIFETIME = 8 * 60 * 60;
/** A check takes up to three requests, and one run may make 50. */
const CHECKS_PER_RUN = 15;

export class NotFollowable extends Error {}

export class Hub {
  /** `now` is in Unix seconds. `storage` is a Durable Object's, or a stand-in for it. */
  constructor({ storage, apns, apiHost, fetch, now, log = console.log }) {
    Object.assign(this, { storage, apns, apiHost, fetch, now, log, pending: new Map() });
  }

  retiring = new Map();

  /** The channel to follow a match on. Everyone who asks gets the same one. */
  channel(environment, matchID) {
    const key = `match:${environment}:${matchID}`;
    const cleanup = this.retiring.get(key);
    if (cleanup) return cleanup.then(() => this.channel(environment, matchID));
    // Two that ask at once must not get a channel each.
    if (!this.pending.has(key)) {
      const work = this.findChannel(key, environment, matchID).finally(() => this.pending.delete(key));
      this.pending.set(key, work);
    }
    return this.pending.get(key);
  }

  async findChannel(key, environment, matchID) {
    const now = this.now();
    const record = await this.storage.get(key);
    if (record?.retiring) throw new Error("Channel cleanup pending");
    if (record?.endedAt) throw new NotFollowable("The match is over");
    if (record) {
      // `sentAt` has the next check send how the match stands, as the app may know an older
      // answer than the last one sent.
      await this.storage.put(key, { ...record, sentAt: 0, expiresAt: now + LIFETIME });
      // A previous follow may have persisted the channel but failed to arm the alarm.
      const alarm = await this.storage.getAlarm();
      if (alarm === null || alarm > Math.max(record.checkAt, now + 1) * 1000) await this.schedule();
      return record.channel;
    }

    const { match, isStale } = await this.match(matchID);
    if (isStale) throw new Error("Stale match");
    if (!canFollow(match, now)) throw new NotFollowable("The match can't be followed now");
    const channel = await this.apns.createChannel(environment);
    const state = contentState(match, null, now);
    await this.storage.put(key, {
      environment, matchID, channel, state, sentAt: 0, checkAt: now + POLL_LIVE, expiresAt: now + LIFETIME,
    });
    await this.schedule();
    this.log(`following ${matchID} (${environment})`);
    return channel;
  }

  async match(matchID) {
    const response = await this.fetch(`${this.apiHost}/v3/matches/${matchID}?light=true`, {
      headers: { accept: "application/json" },
      signal: AbortSignal.timeout(20_000),
    });
    if (response.status === 404) throw new NotFollowable("No such match");
    if (!response.ok) throw new Error(`API ${response.status}`);
    const { data } = await response.json();
    if (data?.id !== matchID) throw new Error("API sent another match");
    return { match: data, isStale: response.headers.get("x-data-stale") === "1" };
  }

  /** Checks the matches that are due, then sets the time of the next run. */
  async run() {
    const now = this.now();
    const due = [...(await this.storage.list({ prefix: "match:" }))]
      .filter(([, record]) => record.checkAt <= now)
      .sort(([, a], [, b]) => a.checkAt - b.checkAt)
      .slice(0, CHECKS_PER_RUN);
    await Promise.all(
      due.map(async ([key, record]) => {
        try {
          await this.check(key, record);
        } catch (error) {
          this.log(`match ${record.matchID} (${record.environment}): ${error.message}`);
          await this.save(key, { checkAt: this.now() + POLL_LIVE });
        }
      }),
    );
    await this.schedule();
  }

  async check(key, record) {
    const { environment, channel, matchID } = record;
    if (record.endedAt || record.expiresAt <= this.now()) {
      if (record.expiresAt > this.now()) return this.save(key, { checkAt: record.expiresAt });
      const cleanup = this.retire(key, channel).finally(() => this.retiring.delete(key));
      this.retiring.set(key, cleanup);
      return cleanup;
    }

    const now = this.now();
    const { match, isStale } = await this.match(matchID);
    // An older answer said again is no news, and must not pass for a sign of life either.
    if (isStale) return this.save(key, { checkAt: now + POLL_LIVE });

    const state = contentState(match, record.state, now);
    const hasNews = !isSameNews(state, record.state);
    const hasEnded = state.phase === "ended";
    const start = state.startsAt ?? now;
    const isWaiting = state.phase === "scheduled" && start - now > 2 * POLL_WAITING;
    const next = { checkAt: now + (isWaiting ? POLL_WAITING : POLL_LIVE) };

    if (hasNews || hasEnded || now - record.sentAt >= HEARTBEAT) {
      const aps = { timestamp: now, event: hasEnded ? "end" : "update", "content-state": state };
      if (hasEnded) aps["dismissal-date"] = now + LINGERS_FOR;
      else aps["stale-date"] = now + STALE_AFTER;
      try {
        await this.apns.broadcast(environment, channel, aps, {
          priority: hasNews || hasEnded ? 10 : 5,
          // An update is worth nothing once it would be stale. The final score is.
          expiration: hasEnded ? now + LIFETIME : now + STALE_AFTER,
        });
      } catch (error) {
        // The next one to follow the match gets a new channel.
        if (error.isChannelGone) await this.storage.delete(key);
        throw error;
      }
      Object.assign(next, { state, sentAt: now });
      if (hasEnded) Object.assign(next, { endedAt: now, expiresAt: now + LIFETIME, checkAt: now + LIFETIME });
    }
    await this.save(key, next);
  }

  async retire(key, channel) {
    // A follow that started before the alarm may have extended the lifetime.
    await this.pending.get(key);
    const current = await this.storage.get(key);
    if (!current || current.channel !== channel || current.expiresAt > this.now()) return;
    // Keep the tombstone across restarts and ambiguous DELETE failures until Apple confirms.
    await this.storage.put(key, { ...current, retiring: true });
    await this.apns.deleteChannel(current.environment, channel).catch((error) => {
      if (!error.isChannelGone) throw error;
    });
    await this.storage.delete(key);
  }

  /** Changes a record unless it is gone. Someone may have started following meanwhile. */
  async save(key, changes) {
    const record = await this.storage.get(key);
    if (record) await this.storage.put(key, { ...record, ...changes });
  }

  async schedule() {
    const times = [...(await this.storage.list({ prefix: "match:" })).values()].map((record) => record.checkAt);
    if (!times.length) return;
    await this.storage.setAlarm(Math.max(Math.min(...times), this.now() + 1) * 1000);
  }
}
