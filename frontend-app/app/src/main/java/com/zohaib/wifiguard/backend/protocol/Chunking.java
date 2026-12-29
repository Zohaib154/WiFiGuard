package com.zohaib.wifiguard.backend.protocol;

import java.util.ArrayList;
import java.util.List;

/**
 * MTU-aware chunking with 6-byte headers: [msgHi, msgLo, indexHi, indexLo, totalHi, totalLo].
 * The message id lets the reassembler drop a partial message when a new one starts.
 * Payload per chunk = max(1, mtuPayload - 4).
 */
public class Chunking {

    private static final int HEADER_LEN = 6;
    private static final java.util.concurrent.atomic.AtomicInteger NEXT_MSG_ID =
            new java.util.concurrent.atomic.AtomicInteger(1);

    private Chunking() { }

    public static List<byte[]> split(byte[] data, int mtuPayload) {
        if (data == null) {
            throw new IllegalArgumentException("data must not be null");
        }
        if (mtuPayload < HEADER_LEN + 1) {
            throw new IllegalArgumentException("mtuPayload too small: " + mtuPayload);
        }
        int payloadPerChunk = Math.max(1, mtuPayload - HEADER_LEN);
        int total = (data.length + payloadPerChunk - 1) / payloadPerChunk;
        if (total < 1) {
            total = 1;
        }
        if (total > 0xFFFF) {
            throw new IllegalArgumentException("too many chunks for 16-bit count: " + total);
        }
        List<byte[]> chunks = new ArrayList<byte[]>(total);
        int msgId = NEXT_MSG_ID.getAndIncrement() & 0xFFFF;
        int offset = 0;
        for (int index = 0; index < total; index++) {
            int len = Math.min(payloadPerChunk, data.length - offset);
            if (len < 0) {
                len = 0;
            }
            byte[] chunk = new byte[HEADER_LEN + len];
            chunk[0] = (byte) ((msgId >> 8) & 0xFF);
            chunk[1] = (byte) (msgId & 0xFF);
            chunk[2] = (byte) ((index >> 8) & 0xFF);
            chunk[3] = (byte) (index & 0xFF);
            chunk[4] = (byte) ((total >> 8) & 0xFF);
            chunk[5] = (byte) (total & 0xFF);
            if (len > 0) {
                System.arraycopy(data, offset, chunk, HEADER_LEN, len);
            }
            offset += len;
            chunks.add(chunk);
        }
        return chunks;
    }

    /** Thread-safe reassembly buffer; resets itself after delivering a complete payload. */
    public static class Reassembler {

        private int expectedTotal = -1;
        private int expectedMsgId = -1;
        private int receivedCount;
        private byte[][] parts;
        private boolean[] seen;

        /** Returns the fully reassembled data once all chunks arrived, else null. */
        public synchronized byte[] accept(byte[] chunk) {
            if (chunk == null || chunk.length < HEADER_LEN) {
                return null;
            }
            int msgId = ((chunk[0] & 0xFF) << 8) | (chunk[1] & 0xFF);
            int index = ((chunk[2] & 0xFF) << 8) | (chunk[3] & 0xFF);
            int total = ((chunk[4] & 0xFF) << 8) | (chunk[5] & 0xFF);
            if (total < 1 || index >= total) {
                return null;
            }
            if (expectedTotal < 0 || expectedMsgId != msgId || expectedTotal != total) {
                // New message (or first chunk): drop any partial previous one.
                reset();
                expectedMsgId = msgId;
                expectedTotal = total;
                parts = new byte[total][];
                seen = new boolean[total];
                receivedCount = 0;
            }
            if (seen[index]) {
                return null; // duplicate
            }
            seen[index] = true;
            int payloadLen = chunk.length - HEADER_LEN;
            byte[] payload = new byte[payloadLen];
            System.arraycopy(chunk, HEADER_LEN, payload, 0, payloadLen);
            parts[index] = payload;
            receivedCount++;
            if (receivedCount < expectedTotal) {
                return null;
            }
            int totalLen = 0;
            for (byte[] p : parts) {
                totalLen += p.length;
            }
            byte[] result = new byte[totalLen];
            int offset = 0;
            for (byte[] p : parts) {
                System.arraycopy(p, 0, result, offset, p.length);
                offset += p.length;
            }
            reset();
            return result;
        }

        public synchronized void reset() {
            expectedTotal = -1;
            expectedMsgId = -1;
            receivedCount = 0;
            parts = null;
            seen = null;
        }
    }
}
