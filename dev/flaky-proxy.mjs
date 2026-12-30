// Forwards to the real Teleparty server and drops every connection from second <from> to second <to>.
// Usage: node flaky-proxy.mjs <port> <from> <to>
import net from "node:net";
import tls from "node:tls";

const HOST = "ws.teleparty.com";
const [port, from, to] = process.argv.slice(2).map(Number);
const start = Date.now();
const seconds = () => (Date.now() - start) / 1000;
const isDown = () => seconds() >= from && seconds() < to;
const open = new Set();

net.createServer((client) => {
  if (isDown()) return client.destroy();
  const server = tls.connect({ host: HOST, port: 443, servername: HOST });
  client.once("data", (request) => {
    server.write(request.toString("latin1").replace(/^Host: .*$/m, `Host: ${HOST}`), "latin1");
    client.pipe(server);
  });
  server.pipe(client);
  open.add(client);
  const end = () => { open.delete(client); client.destroy(); server.destroy(); };
  for (const socket of [client, server]) socket.on("error", end).on("close", end);
}).listen(port, "127.0.0.1");

setTimeout(() => { console.log(`down at ${from}`); open.forEach((socket) => socket.destroy()); }, from * 1000);
setTimeout(() => console.log(`up at ${to}`), to * 1000);
