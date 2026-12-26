package com.naachi.eigolog;

import java.io.*;
import java.nio.*;

/** 録音データの検査とWAV化（Android に依存しない部分） */
public final class Wav {
    public static final int RATE = 48000;
    /** 16bit・モノラル・48kHz の生データを、そのまま劣化なしの WAV にする */
    public static void write(File pcm, OutputStream out) throws IOException {
        long n = pcm.length() / 2 * 2;
        ByteBuffer h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
        h.put("RIFF".getBytes("US-ASCII")).putInt((int) (36 + n)).put("WAVEfmt ".getBytes("US-ASCII")).putInt(16).putShort((short) 1).putShort((short) 1)
            .putInt(RATE).putInt(RATE * 2).putShort((short) 2).putShort((short) 16).put("data".getBytes("US-ASCII")).putInt((int) n);
        out.write(h.array());
        try (InputStream in = new BufferedInputStream(new FileInputStream(pcm))) {
            byte[] b = new byte[65536]; int r;
            while (n > 0 && (r = in.read(b, 0, (int) Math.min(b.length, n))) > 0) { out.write(b, 0, r); n -= r; }
        }
        if (n != 0) throw new IOException("途中までしか書けませんでした");
    }
    public static double seconds(File pcm) { return pcm.length() / 2.0 / RATE; }
    /** 音が入っていた秒数（0.1秒ごとに最大音量を見る）。ほかのアプリにマイクを取られていると完全な無音になる */
    public static double sound(File pcm) throws IOException {
        int hit = 0; byte[] b = new byte[RATE / 10 * 2];
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(pcm)))) {
            while (true) {
                try { in.readFully(b); } catch (EOFException e) { break; }
                int max = 0; for (int i = 0; i < b.length; i += 2) max = Math.max(max, Math.abs((short) ((b[i] & 255) | b[i + 1] << 8)));
                if (max > 30) hit++;
            }
        }
        return hit / 10.0;
    }
}
