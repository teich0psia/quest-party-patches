// Stand-in for wss://ws.teleparty.com, written from the browser extension's client code.
// Usage: node mock-server.mjs <port>   (needs the "ws" package)
import { WebSocketServer } from "ws";
import { randomBytes } from "node:crypto";

const LATENCY_MS = Number(process.argv[3] ?? 0);
const SKEW_MS = 7_000; // The server clock differs from the client clock on purpose.
const hex = (n) => randomBytes(n).toString("hex");
const now = () => Date.now() + SKEW_MS;
const sessions = new Map();
const server = new WebSocketServer({ port: Number(process.argv[2]) });

server.on("connection", (socket) => {
  const me = { id: hex(8), socket, session: null };
  const reply = (type, data) => socket.send(JSON.stringify({ type, data }));
  const later = (send) => (LATENCY_MS ? setTimeout(send, LATENCY_MS) : send());
  const all = (type, data) => { const to = [...(me.session?.members ?? [])]; later(() => to.forEach((m) => m.socket.send(JSON.stringify({ type, data })))); };
  const users = () => all("userList", [...me.session.members].map((m) => ({ permId: m.permId, userSettings: m.settings })));
  const enter = (session, data) => {
    me.session = session; me.permId = data.permId; me.settings = data.userSettings; session.members.add(me);
    setTimeout(users, 5);
    // Numbers and flags as strings: the real client accepts both.
    return { sessionId: session.id, videoId: session.videoId, state: session.state,
      lastKnownTime: String(session.time), lastKnownTimeUpdatedAt: String(session.at),
      controlLock: String(session.lock), messages: session.messages, errorMessage: null };
  };
  const leave = () => { if (!me.session) return; me.session.members.delete(me); if (me.session.members.size) users(); me.session = null; };

  setTimeout(() => reply("userId", { userId: me.id }), 10);
  socket.on("close", leave);
  socket.on("message", (raw) => {
    const { type, data, callbackId } = JSON.parse(raw);
    const done = (value) => callbackId !== "null" && callbackId && socket.send(JSON.stringify({ type, callbackId, data: value }));
    const s = me.session;
    switch (type) {
      case "ping": break;
      case "getServerTime": return done({ serverTime: now() });
      case "leaveSession": leave(); return done({});
      case "createSession": {
        for (const k of ["videoId", "videoDuration", "videoType", "serviceDomain", "videoService", "permId", "userSettings"])
          if (data[k] === undefined) return done({ errorMessage: "Invalid " + k });
        const session = { id: hex(8), videoId: data.videoId, state: "paused", time: 0, at: now(), lock: false, members: new Set(), messages: [] };
        sessions.set(session.id, session);
        return done(enter(session, data));
      }
      case "joinSession": case "reboot": {
        const session = sessions.get(data.sessionId);
        if (!session) return done({ errorMessage: "Invalid session id." });
        if (type === "reboot") session.lastReboot = data;
        if (type === "reboot" && session.ignoreReboots > 0) { session.ignoreReboots--; setTimeout(() => socket.terminate(), 200); return; }
        if (type === "reboot" && session.refuseReboot) return done({ errorMessage: "You are not in a session." });
        if (type === "joinSession" && data.videoId !== session.videoId) return done({ errorMessage: "That session is for a different video." });
        return done(enter(session, data));
      }
      case "updateSession":
        if (s.lock) return done({ errorMessage: "Locked Session" });
        Object.assign(s, { state: data.state, time: data.lastKnownTime, at: data.lastKnownTimeUpdatedAt });
        s.updates = (s.updates ?? 0) + 1;
        all("updateSession", data); return done({});
      case "nextEpisode":
        if (s.lock) return done({ errorMessage: "Locked Session" });
        Object.assign(s, { videoId: data.nextEpisode, state: "paused", time: 0, at: now() });
        all("jumpToNextEpisode", { videoId: data.nextEpisode, isNextEpisode: data.isNextEpisode }); return done({});
      case "setAdsPresence":
        me.ads = data.watchingAds;
        return all("setAdsPresence", { usersWatchingAds: [...s.members].filter((m) => m.ads).map((m) => m.id), anyoneWatchingAds: [...s.members].some((m) => m.ads) });
      case "sendMessage": {
        const message = { messageId: hex(8), body: data.body, permId: me.permId, isSystemMessage: false, timestamp: now(), userNickname: me.settings.userNickname };
        s.messages.push(message); return all("sendMessage", message);
      }
      // Test controls, not part of the real protocol.
      case "test.session": { const x = sessions.get(data.sessionId); return done({ videoId: x.videoId, updates: x.updates ?? 0, state: x.state, time: Number(x.time), lastReboot: x.lastReboot ?? null }); }
      case "test.lock": sessions.get(data.sessionId).lock = data.lock; return done({});
      case "test.ignoreReboots": sessions.get(data.sessionId).ignoreReboots = data.count; return done({});
      case "test.refuseReboot": sessions.get(data.sessionId).refuseReboot = true; return done({});
      case "test.drop": [...sessions.get(data.sessionId).members].forEach((m) => m.socket.terminate()); return done({});
    }
  });
});
