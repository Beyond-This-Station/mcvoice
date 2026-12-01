package com.mcvoice.phone;

import com.mcvoice.McVoice;
import com.mcvoice.audio.FloatRing;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

/**
 * Serves a tiny web page that streams the phone microphone to the game, and accepts that
 * stream over a WebSocket.
 * <p>
 * It only listens on 127.0.0.1: the phone reaches it through {@code adb reverse tcp:PORT tcp:PORT}
 * (see {@link AdbHelper}), which makes the page run on {@code http://localhost:PORT} *on the
 * phone*. That matters: browsers only allow microphone access on secure origins, and localhost
 * is one, while a plain http://LAN-IP address is not.
 * <p>
 * Wire format: binary WebSocket frames containing raw little-endian PCM16, mono, 16 kHz
 * (exactly what the browser script produces).
 */
public final class PhoneMicServer {

    public static final int DEFAULT_PORT = 8765;
    public static final int WIRE_RATE = 16000;

    private static final String WS_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static volatile PhoneMicServer instance;

    private final int port;
    private final Consumer<String> status;
    private final FloatRing ring = new FloatRing(16000);
    private final Set<Socket> sockets = ConcurrentHashMap.newKeySet();
    private final AtomicReference<Socket> activeAudio = new AtomicReference<>();

    private volatile boolean running;
    private volatile ServerSocket serverSocket;
    private Thread acceptThread;
    private String page;
    private volatile long lastAudioNanos;
    private volatile int sampleCount;

    private PhoneMicServer(int port, Consumer<String> status) {
        this.port = port;
        this.status = status;
    }

    // ------------------------------------------------------------------ lifecycle

    public static synchronized PhoneMicServer start(int port, Consumer<String> status) {
        PhoneMicServer current = instance;
        if (current != null && current.running && current.port == port) {
            return current;
        }
        stop();
        PhoneMicServer server = new PhoneMicServer(port, status);
        try {
            server.page = loadPage();
            server.running = true;
            ServerSocket socket = new ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"));
            server.serverSocket = socket;
            Thread t = new Thread(() -> server.acceptLoop(socket), "McVoice-PhoneMic");
            t.setDaemon(true);
            server.acceptThread = t;
            t.start();
            instance = server;
            status.accept("手机麦克风服务已启动: http://localhost:" + port + "/");
            return server;
        } catch (Exception e) {
            status.accept("手机麦克风服务启动失败: " + e.getMessage());
            return null;
        }
    }

    public static synchronized void stop() {
        PhoneMicServer server = instance;
        instance = null;
        if (server != null) {
            server.shutdown();
        }
    }

    public static PhoneMicServer instance() {
        return instance;
    }

    public FloatRing ring() {
        return ring;
    }

    public int port() {
        return port;
    }

    /** true when a page is connected and has sent audio in the last 2 seconds */
    public boolean hasAudio() {
        return System.nanoTime() - lastAudioNanos < 2_000_000_000L;
    }

    public String url() {
        return "http://localhost:" + port + "/";
    }

    private void shutdown() {
        running = false;
        // closing the listening socket is what unblocks accept(); interrupt() alone does not
        ServerSocket listener = serverSocket;
        serverSocket = null;
        if (listener != null) {
            try {
                listener.close();
            } catch (IOException ignored) {
            }
        }
        for (Socket s : sockets) {
            closeQuietly(s);
        }
        sockets.clear();
        activeAudio.set(null);
        Thread t = acceptThread;
        acceptThread = null;
        if (t != null) {
            t.interrupt();
        }
        status.accept("手机麦克风服务已停止");
    }

    // ------------------------------------------------------------------ http

    private void acceptLoop(ServerSocket listener) {
        try {
            while (running) {
                Socket socket = listener.accept();
                sockets.add(socket);
                Thread t = new Thread(() -> handle(socket), "McVoice-PhoneMic-Conn");
                t.setDaemon(true);
                t.start();
            }
        } catch (IOException e) {
            if (running) {
                McVoice.LOG.warn("[Voice] phone mic server stopped: {}", e.toString());
            }
        } finally {
            try {
                listener.close();
            } catch (IOException ignored) {
            }
            if (serverSocket == listener) {
                serverSocket = null;
            }
            running = false;
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            socket.setSoTimeout(30000);
            socket.setTcpNoDelay(true);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();

            String headerText = readHeaders(in);
            if (headerText == null) return;
            String[] lines = headerText.split("\r\n");
            String requestLine = lines.length > 0 ? lines[0] : "";
            String path = "/";
            String[] parts = requestLine.split(" ");
            if (parts.length >= 2) path = parts[1];

            String key = null;
            boolean wantsUpgrade = false;
            for (int i = 1; i < lines.length; i++) {
                int colon = lines[i].indexOf(':');
                if (colon <= 0) continue;
                String name = lines[i].substring(0, colon).trim().toLowerCase();
                String value = lines[i].substring(colon + 1).trim();
                if (name.equals("sec-websocket-key")) key = value;
                else if (name.equals("upgrade")) wantsUpgrade = true;
            }

            if (path.startsWith("/ws") && wantsUpgrade && key != null) {
                String accept = Base64.getEncoder().encodeToString(
                        MessageDigest.getInstance("SHA-1").digest((key + WS_GUID).getBytes(StandardCharsets.US_ASCII)));
                String response = "HTTP/1.1 101 Switching Protocols\r\n"
                        + "Upgrade: websocket\r\n"
                        + "Connection: Upgrade\r\n"
                        + "Sec-WebSocket-Accept: " + accept + "\r\n\r\n";
                out.write(response.getBytes(StandardCharsets.US_ASCII));
                out.flush();
                Socket previous = activeAudio.getAndSet(socket);
                if (previous != null && previous != socket) {
                    closeQuietly(previous);
                }
                status.accept("手机已连接，正在接收手机麦克风音频");
                readFrames(in, out);
                if (activeAudio.compareAndSet(socket, null)) {
                    status.accept("手机麦克风已断开");
                }
                return;
            }

            if (path.equals("/") || path.equals("/index.html") || path.startsWith("/phone-mic.html")) {
                serveHttp(out, "text/html; charset=utf-8", page);
            } else if (path.equals("/favicon.ico")) {
                serveHttp(out, "text/plain", "");
            } else if (path.equals("/health")) {
                serveHttp(out, "text/plain", "ok " + (hasAudio() ? "streaming" : "idle"));
            } else {
                serveHttp(out, "text/plain", "not found");
            }
        } catch (Exception e) {
            McVoice.LOG.debug("[Voice] phone mic connection error: {}", e.toString());
        } finally {
            sockets.remove(socket);
        }
    }

    private static void serveHttp(OutputStream out, String type, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        String head = "HTTP/1.1 200 OK\r\n"
                + "Content-Type: " + type + "\r\n"
                + "Content-Length: " + bytes.length + "\r\n"
                + "Cache-Control: no-store\r\n"
                + "Connection: close\r\n\r\n";
        out.write(head.getBytes(StandardCharsets.US_ASCII));
        out.write(bytes);
        out.flush();
    }

    private static String readHeaders(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream(2048);
        int w0 = -1, w1 = -1, w2 = -1, w3 = -1;
        while (buffer.size() < 16384) {
            int b = in.read();
            if (b < 0) return null;
            buffer.write(b);
            w3 = w2;
            w2 = w1;
            w1 = w0;
            w0 = b;
            if (w3 == '\r' && w2 == '\n' && w1 == '\r' && w0 == '\n') break;
        }
        return buffer.toString(StandardCharsets.ISO_8859_1);
    }

    // ------------------------------------------------------------------ websocket

    private void readFrames(InputStream in, OutputStream out) throws IOException {
        ByteArrayOutputStream message = new ByteArrayOutputStream(8192);
        float[] floats = new float[4096];
        int messageOpcode = -1;
        while (running) {
            int b0 = in.read();
            if (b0 < 0) return;
            int b1 = in.read();
            if (b1 < 0) return;
            boolean fin = (b0 & 0x80) != 0;
            int opcode = b0 & 0x0F;
            boolean masked = (b1 & 0x80) != 0;
            long length = b1 & 0x7F;
            if (length == 126) {
                length = ((long) in.read() << 8) | in.read();
            } else if (length == 127) {
                length = 0;
                for (int i = 0; i < 8; i++) length = (length << 8) | in.read();
            }
            if (length < 0 || length > 1_000_000) return;
            byte[] mask = new byte[4];
            if (masked) {
                readFully(in, mask, 4);
            }
            byte[] payload = new byte[(int) length];
            readFully(in, payload, (int) length);
            if (masked) {
                for (int i = 0; i < payload.length; i++) payload[i] ^= mask[i & 3];
            }

            switch (opcode) {
                case 0x8 -> { // close
                    return;
                }
                case 0x9 -> { // ping
                    writeFrame(out, 0xA, payload);
                    continue;
                }
                case 0xA -> { // pong
                    continue;
                }
                case 0x1, 0x2, 0x0 -> {
                    if (opcode != 0x0) messageOpcode = opcode;
                    message.write(payload, 0, payload.length);
                    if (!fin) continue;
                    byte[] data = message.toByteArray();
                    message.reset();
                    if (messageOpcode == 0x2) {
                        onAudio(data, floats);
                    }
                    // text frames are keep-alives from the page, nothing to do
                }
                default -> {
                    // ignore
                }
            }
        }
    }

    private void onAudio(byte[] data, float[] scratch) {
        int samples = data.length / 2;
        if (samples <= 0) return;
        if (scratch.length < samples) return;
        for (int i = 0; i < samples; i++) {
            int lo = data[i * 2] & 0xFF;
            int hi = data[i * 2 + 1];
            scratch[i] = (short) (lo | (hi << 8)) / 32768f;
        }
        ring.write(scratch, 0, samples);
        // keep at most ~1 s buffered so a slow frame cannot add latency
        ring.trimTo(WIRE_RATE);
        lastAudioNanos = System.nanoTime();
        sampleCount += samples;
    }

    private static void writeFrame(OutputStream out, int opcode, byte[] payload) throws IOException {
        ByteArrayOutputStream frame = new ByteArrayOutputStream(payload.length + 10);
        frame.write(0x80 | opcode);
        if (payload.length < 126) {
            frame.write(payload.length);
        } else if (payload.length < 65536) {
            frame.write(126);
            frame.write((payload.length >> 8) & 0xFF);
            frame.write(payload.length & 0xFF);
        } else {
            frame.write(127);
            for (int i = 7; i >= 0; i--) frame.write((int) (((long) payload.length >> (8 * i)) & 0xFF));
        }
        frame.write(payload, 0, payload.length);
        synchronized (out) {
            out.write(frame.toByteArray());
            out.flush();
        }
    }

    private static void readFully(InputStream in, byte[] buf, int len) throws IOException {
        int read = 0;
        while (read < len) {
            int n = in.read(buf, read, len - read);
            if (n < 0) throw new IOException("eof");
            read += n;
        }
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (Exception ignored) {
        }
    }

    private static String loadPage() throws IOException {
        try (InputStream in = PhoneMicServer.class.getResourceAsStream("/assets/mcvoice/phone/mic.html")) {
            if (in == null) {
                return "<html><body><h1>mcvoice</h1><p>mic.html missing from jar</p></body></html>";
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }
}
