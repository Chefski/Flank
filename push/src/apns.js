// Apple's broadcast channels for Live Activities: every phone that follows a match listens
// to its channel, so there are no device tokens to keep.
// https://developer.apple.com/documentation/usernotifications/sending-channel-management-requests-to-apns

const HOSTS = {
  production: { send: "https://api.push.apple.com", manage: "https://api-manage-broadcast.push.apple.com:2196" },
  sandbox: {
    send: "https://api.sandbox.push.apple.com",
    manage: "https://api-manage-broadcast.sandbox.push.apple.com:2195",
  },
};
export const ENVIRONMENTS = Object.keys(HOSTS);

/** Apple refuses tokens older than an hour, and new ones more often than every 20 minutes. */
const TOKEN_LIFETIME = 45 * 60;

const base64url = (bytes) =>
  btoa(String.fromCharCode(...new Uint8Array(bytes))).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
const encode = (value) => base64url(new TextEncoder().encode(JSON.stringify(value)));

export async function signToken({ key, keyID, teamID }, now) {
  const der = Uint8Array.from(atob(key.replace(/-----[^-]+-----|\s/g, "")), (c) => c.charCodeAt(0));
  const algorithm = { name: "ECDSA", namedCurve: "P-256" };
  const signer = await crypto.subtle.importKey("pkcs8", der, algorithm, false, ["sign"]);
  const body = `${encode({ alg: "ES256", kid: keyID })}.${encode({ iss: teamID, iat: now })}`;
  const signature = await crypto.subtle.sign({ name: "ECDSA", hash: "SHA-256" }, signer, new TextEncoder().encode(body));
  return `${body}.${base64url(signature)}`;
}

export class APNsError extends Error {
  constructor(status, reason) {
    super(`APNs ${status} ${reason}`);
    this.reason = reason;
  }

  /** The channel is gone for good, so sending to it again is no use. */
  get isChannelGone() {
    return ["BadChannelId", "ChannelNotRegistered"].includes(this.reason);
  }
}

export class APNs {
  /**
   * `keys` has a `{ key, keyID }` for each environment, as Apple's keys work in only one.
   * `storage` keeps the tokens, so that a restart doesn't make new ones too soon.
   */
  constructor({ keys, teamID, bundleID, storage, fetch, now }) {
    Object.assign(this, { keys, teamID, bundleID, storage, fetch, now });
  }

  pendingTokens = new Map();

  token(environment) {
    if (!this.pendingTokens.has(environment)) {
      const work = this.loadToken(environment).finally(() => this.pendingTokens.delete(environment));
      this.pendingTokens.set(environment, work);
    }
    return this.pendingTokens.get(environment);
  }

  async loadToken(environment) {
    const { key, keyID } = this.keys[environment];
    const saved = await this.storage.get(`token:${environment}`);
    if (saved?.keyID === keyID && this.now() - saved.issuedAt < TOKEN_LIFETIME) return saved.value;
    const issuedAt = this.now();
    const value = await signToken({ key, keyID, teamID: this.teamID }, issuedAt);
    await this.storage.put(`token:${environment}`, { value, issuedAt, keyID });
    return value;
  }

  async request(environment, url, method, headers = {}, body) {
    const response = await this.fetch(url, {
      method,
      headers: { ...headers, authorization: `bearer ${await this.token(environment)}` },
      body: body && JSON.stringify(body),
      signal: AbortSignal.timeout(10_000),
    });
    const answer = await response.text();
    if (response.ok) return response;
    let reason = "Unknown";
    try {
      reason = JSON.parse(answer).reason ?? reason;
    } catch {}
    if (reason === "ExpiredProviderToken") await this.storage.delete(`token:${environment}`);
    throw new APNsError(response.status, reason);
  }

  async createChannel(environment) {
    const url = `${HOSTS[environment].manage}/1/apps/${this.bundleID}/channels`;
    // 1 keeps the latest update for phones that are offline, so the final score reaches them.
    const body = { "message-storage-policy": 1, "push-type": "LiveActivity" };
    const response = await this.request(environment, url, "POST", {}, body);
    const channel = response.headers.get("apns-channel-id");
    if (!channel) throw new APNsError(response.status, "NoChannelId");
    return channel;
  }

  async deleteChannel(environment, channel) {
    const url = `${HOSTS[environment].manage}/1/apps/${this.bundleID}/channels`;
    await this.request(environment, url, "DELETE", { "apns-channel-id": channel });
  }

  async broadcast(environment, channel, aps, { priority, expiration }) {
    await this.request(
      environment,
      `${HOSTS[environment].send}/4/broadcasts/apps/${this.bundleID}`,
      "POST",
      {
        "apns-channel-id": channel,
        "apns-push-type": "liveactivity",
        "apns-priority": String(priority),
        "apns-expiration": String(expiration),
      },
      { aps },
    );
  }
}
