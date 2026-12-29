package io.github.albertzweistein2.lfmouse;

import java.io.*;
import java.nio.*;
import java.util.concurrent.*;

/** Writes the downscaled grey images for analysis. Only when started in the app, stays in app storage. */
final class Film {
    private final ExecutorService writer = Executors.newSingleThreadExecutor();
    private DataOutputStream out;

    Film(File f) {
        writer.execute(() -> { try { out = new DataOutputStream(new BufferedOutputStream(new FileOutputStream(f), 1 << 20)); } catch (IOException e) { out = null; } });
    }

    /** Per image: time (double), then brightness * 64 as 16 bit, all little-endian. */
    void add(double time, float[] g) {
        ByteBuffer b = ByteBuffer.allocate(8 + 2 * g.length).order(ByteOrder.LITTLE_ENDIAN);
        b.putDouble(time);
        for (float v : g) b.putShort((short) Math.round(v * 64));
        try { writer.execute(() -> { try { if (out != null) out.write(b.array()); } catch (IOException e) { out = null; } }); } catch (RejectedExecutionException e) { }
    }

    void close() { writer.execute(() -> { try { if (out != null) out.close(); } catch (IOException e) { } }); writer.shutdown(); }
}
