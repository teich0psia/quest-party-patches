package app.questparty.extension.net;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;

import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.SSLSocketFactory;

/**
 * Small RFC 6455 client. The app's own OkHttp cannot be used, because R8 removed its
 * WebSocket entry points, and bundling a second OkHttp would clash with the app's copy.
 */
public final class WsClient {

    public interface Listener {
        void onOpen(WsClient socket);

        void onText(WsClient socket, String text);

        /** Called exactly once, for both failures and normal closes. */
        void onClosed(WsClient socket, int code, String reason);
    }

    public static final int CLOSE_NORMAL = 1000;
    public static final int CLOSE_ABNORMAL = 1006;

    private static final String GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int CONNECT_TIMEOUT_MS = 5_000;
    /** The client pings every 15 seconds, so a silent minute means the connection is dead. */
    private static final int READ_TIMEOUT_MS = 60_000;
    private static final long MAX_MESSAGE_BYTES = 8L * 1024 * 1024;

    private static final int OP_CONTINUATION = 0x0;
    private static final int OP_TEXT = 0x1;
    private static final int OP_BINARY = 0x2;
    private static final int OP_CLOSE = 0x8;
    private static final int OP_PING = 0x9;
    private static final int OP_PONG = 0xA;

    private final URI uri;
    private final String origin;
    private final Listener listener;
    private final SecureRandom random = new SecureRandom();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> daemon(r, "tp-ws-write"));

    private volatile Socket socket;
    private OutputStream out;
    private volatile boolean open;
    private volatile boolean closeRequested;
    private boolean closedReported;

    public WsClient(String url, String origin, Listener listener) {
        this.uri = URI.create(url);
        this.origin = origin;
        this.listener = listener;
    }

    public void connect() {
        daemon(this::run, "tp-ws-read").start();
    }

    public boolean isOpen() {
        return open;
    }

    public void send(String text) {
        enqueue(OP_TEXT, text.getBytes(StandardCharsets.UTF_8));
    }

    public void close() {
        closeRequested = true;
        try {
            writer.execute(() -> {
                try {
                    if (open) writeFrame(OP_CLOSE, new byte[]{(byte) (CLOSE_NORMAL >> 8), (byte) CLOSE_NORMAL});
                } catch (IOException ignored) {
                    // The socket is closed below in any case.
                } finally {
                    closeSocket();
                }
            });
        } catch (RejectedExecutionException ignored) {
            closeSocket();
        }
    }

    private void run() {
        int code = CLOSE_ABNORMAL;
        String reason = "";
        try {
            DataInputStream in = handshake();
            open = true;
            listener.onOpen(this);
            code = readLoop(in);
        } catch (Exception e) {
            reason = String.valueOf(e);
        } finally {
            open = false;
            closeSocket();
            writer.shutdown();
            reportClosed(closeRequested ? CLOSE_NORMAL : code, reason);
        }
    }

    private synchronized void reportClosed(int code, String reason) {
        if (closedReported) return;
        closedReported = true;
        listener.onClosed(this, code, reason);
    }

    private DataInputStream handshake() throws Exception {
        boolean secure = "wss".equalsIgnoreCase(uri.getScheme());
        String host = uri.getHost();
        int port = uri.getPort() != -1 ? uri.getPort() : (secure ? 443 : 80);

        Socket plain = new Socket();
        socket = plain;
        if (closeRequested) throw new IOException("Closed before connecting");
        plain.connect(new InetSocketAddress(host, port), CONNECT_TIMEOUT_MS);
        plain.setTcpNoDelay(true);
        plain.setSoTimeout(CONNECT_TIMEOUT_MS);

        Socket active = plain;
        if (secure) {
            SSLSocket ssl = (SSLSocket) ((SSLSocketFactory) SSLSocketFactory.getDefault())
                    .createSocket(plain, host, port, true);
            socket = ssl;
            // A raw SSLSocket does not check the host name unless asked to.
            SSLParameters parameters = ssl.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            ssl.setSSLParameters(parameters);
            ssl.startHandshake();
            active = ssl;
        }

        byte[] nonce = new byte[16];
        random.nextBytes(nonce);
        String key = base64(nonce);
        String path = uri.getRawPath() == null || uri.getRawPath().isEmpty() ? "/" : uri.getRawPath();
        if (uri.getRawQuery() != null) path += "?" + uri.getRawQuery();
        String hostHeader = uri.getPort() == -1 ? host : host + ":" + port;

        String request = "GET " + path + " HTTP/1.1\r\n"
                + "Host: " + hostHeader + "\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Key: " + key + "\r\n"
                + "Sec-WebSocket-Version: 13\r\n"
                + (origin == null ? "" : "Origin: " + origin + "\r\n")
                + "\r\n";
        out = active.getOutputStream();
        out.write(request.getBytes(StandardCharsets.US_ASCII));
        out.flush();

        BufferedInputStream in = new BufferedInputStream(active.getInputStream(), 16 * 1024);
        String status = readLine(in);
        if (!status.startsWith("HTTP/1.1 101")) throw new IOException("Upgrade refused: " + status);

        String accept = null;
        for (String line = readLine(in); !line.isEmpty(); line = readLine(in)) {
            int colon = line.indexOf(':');
            if (colon > 0 && line.substring(0, colon).trim().toLowerCase(Locale.ROOT).equals("sec-websocket-accept")) {
                accept = line.substring(colon + 1).trim();
            }
        }
        byte[] digest = MessageDigest.getInstance("SHA-1").digest((key + GUID).getBytes(StandardCharsets.US_ASCII));
        if (!base64(digest).equals(accept)) throw new IOException("Bad Sec-WebSocket-Accept");

        active.setSoTimeout(READ_TIMEOUT_MS);
        return new DataInputStream(in);
    }

    /** @return The close code. */
    private int readLoop(DataInputStream in) throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream();
        int messageOpcode = -1;

        while (true) {
            int first = in.readUnsignedByte();
            int second = in.readUnsignedByte();
            boolean fin = (first & 0x80) != 0;
            int opcode = first & 0x0F;
            if ((first & 0x70) != 0) throw new IOException("Unexpected extension bits");
            if ((second & 0x80) != 0) throw new IOException("Server frames must not be masked");

            long length = second & 0x7F;
            if (length == 126) length = in.readUnsignedShort();
            else if (length == 127) length = in.readLong();
            if (length < 0 || length + message.size() > MAX_MESSAGE_BYTES) throw new IOException("Message too large");

            byte[] payload = new byte[(int) length];
            in.readFully(payload);

            switch (opcode) {
                case OP_PING:
                    enqueue(OP_PONG, payload);
                    break;
                case OP_PONG:
                    break;
                case OP_CLOSE:
                    enqueue(OP_CLOSE, payload);
                    return payload.length >= 2 ? ((payload[0] & 0xFF) << 8) | (payload[1] & 0xFF) : 1005;
                case OP_TEXT:
                case OP_BINARY:
                case OP_CONTINUATION:
                    if (opcode != OP_CONTINUATION) {
                        messageOpcode = opcode;
                        message.reset();
                    }
                    message.write(payload);
                    if (fin) {
                        if (messageOpcode == OP_TEXT) {
                            listener.onText(this, new String(message.toByteArray(), StandardCharsets.UTF_8));
                        }
                        message.reset();
                        messageOpcode = -1;
                    }
                    break;
                default:
                    throw new IOException("Unknown opcode " + opcode);
            }
        }
    }

    private void enqueue(int opcode, byte[] payload) {
        try {
            writer.execute(() -> {
                try {
                    if (open) writeFrame(opcode, payload);
                } catch (IOException e) {
                    // The read loop notices the closed socket and reports it.
                    closeSocket();
                }
            });
        } catch (RejectedExecutionException ignored) {
            // Already closed.
        }
    }

    private void writeFrame(int opcode, byte[] payload) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(payload.length + 14);
        frame.write(0x80 | opcode);
        int length = payload.length;
        if (length < 126) {
            frame.write(0x80 | length);
        } else if (length < 65536) {
            frame.write(0x80 | 126);
            frame.write(length >> 8);
            frame.write(length);
        } else {
            frame.write(0x80 | 127);
            for (int shift = 56; shift >= 0; shift -= 8) frame.write((int) (((long) length) >> shift));
        }
        byte[] mask = new byte[4];
        random.nextBytes(mask);
        frame.write(mask);
        for (int i = 0; i < length; i++) frame.write(payload[i] ^ mask[i & 3]);
        out.write(frame.toByteArray());
        out.flush();
    }

    private void closeSocket() {
        Socket current = socket;
        if (current == null) return;
        try {
            current.close();
        } catch (IOException ignored) {
            // Nothing left to release.
        }
    }

    private static String readLine(InputStream in) throws IOException {
        StringBuilder line = new StringBuilder();
        while (true) {
            int c = in.read();
            if (c == -1) throw new EOFException("Connection closed during the handshake");
            if (c == '\n') return line.toString();
            if (c != '\r') line.append((char) c);
            if (line.length() > 16 * 1024) throw new IOException("Header line too long");
        }
    }

    private static Thread daemon(Runnable runnable, String name) {
        Thread thread = new Thread(runnable, name);
        thread.setDaemon(true);
        return thread;
    }

    private static final char[] BASE64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/".toCharArray();

    private static String base64(byte[] data) {
        StringBuilder text = new StringBuilder((data.length + 2) / 3 * 4);
        for (int i = 0; i < data.length; i += 3) {
            int left = data.length - i;
            int bits = (data[i] & 0xFF) << 16
                    | (left > 1 ? (data[i + 1] & 0xFF) << 8 : 0)
                    | (left > 2 ? data[i + 2] & 0xFF : 0);
            text.append(BASE64[bits >> 18 & 63]).append(BASE64[bits >> 12 & 63])
                    .append(left > 1 ? BASE64[bits >> 6 & 63] : '=')
                    .append(left > 2 ? BASE64[bits & 63] : '=');
        }
        return text.toString();
    }
}
