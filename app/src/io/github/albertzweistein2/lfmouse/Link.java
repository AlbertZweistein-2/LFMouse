package io.github.albertzweistein2.lfmouse;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.LinkedBlockingQueue;

/** Connection to server.py on the Mac over USB, as a minimal WebSocket. */
final class Link extends Thread implements Out {
    private final LinkedBlockingQueue<String> queue = new LinkedBlockingQueue<>(400);
    volatile boolean connected, stop;

    private void sendText(String s) { if (connected) queue.offer(s); }
    @Override public void move(double dx, double dy) { sendText(String.format(java.util.Locale.ROOT, "{\"t\":\"m\",\"x\":%.2f,\"y\":%.2f}", dx, dy)); }
    @Override public void button(int b, boolean down) { sendText("{\"t\":\"b\",\"b\":\"" + "lrm".charAt(b) + "\",\"d\":" + down + "}"); }
    @Override public void wheel(int n) { sendText("{\"t\":\"s\",\"n\":" + n + "}"); }
    @Override public void key(int usage, boolean down) { sendText("{\"t\":\"k\",\"k\":" + usage + ",\"d\":" + down + "}"); }
    @Override public boolean connected() { return connected; }
    @Override public int state() { return connected ? R.string.cable_connected : R.string.cable_waiting; }
    @Override public void close() { stop = true; }

    @Override public void run() {
        while (!stop) {
            try (Socket s = new Socket()) {
                s.setTcpNoDelay(true);
                s.connect(new InetSocketAddress("127.0.0.1", 8765), 1000);
                OutputStream out = s.getOutputStream();
                InputStream in = s.getInputStream();
                out.write(("GET /ws HTTP/1.1\r\nHost: localhost:8765\r\nOrigin: http://localhost:8765\r\nUpgrade: websocket\r\n"
                    + "Connection: Upgrade\r\nSec-WebSocket-Version: 13\r\nSec-WebSocket-Key: aGFuZHktbWF1cy1hcHAhIQ==\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                s.setSoTimeout(2000);
                StringBuilder head = new StringBuilder();
                while (head.indexOf("\r\n\r\n") < 0) { int c = in.read(); if (c < 0) throw new java.io.IOException("zu"); head.append((char) c); }
                if (!head.toString().startsWith("HTTP/1.1 101")) throw new java.io.IOException("abgelehnt");
                queue.clear(); connected = true;
                while (!stop) {
                    String m = queue.poll(500, java.util.concurrent.TimeUnit.MILLISECONDS);
                    if (m == null) m = "{\"t\":\"ping\",\"at\":0}"; // notices when the cable is gone
                    byte[] d = m.getBytes(StandardCharsets.UTF_8);
                    int e = d.length < 126 ? 2 : 4;
                    byte[] f = new byte[e + 4 + d.length]; // mask stays 0, the connection is local
                    f[0] = (byte) 0x81;
                    if (e == 2) f[1] = (byte) (0x80 | d.length); else { f[1] = (byte) 0xFE; f[2] = (byte) (d.length >> 8); f[3] = (byte) d.length; }
                    System.arraycopy(d, 0, f, e + 4, d.length);
                    out.write(f);
                    while (in.available() > 0) in.skip(in.available());
                }
            } catch (Exception ignored) { }
            connected = false;
            try { Thread.sleep(700); } catch (InterruptedException e) { return; }
        }
    }
}
