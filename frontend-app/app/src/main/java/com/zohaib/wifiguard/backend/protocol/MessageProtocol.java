package com.zohaib.wifiguard.backend.protocol;

import com.zohaib.wifiguard.backend.core.Core;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Pipe-delimited wire encoding for Core.Message plus a bounded-memory deduper.
 *
 * Wire format (7 fields, escaped):
 *   messageId|sessionId|workerId|typeOrdinal|sequence|timestampMs|payload
 *
 * Escaping: '\' -> "\\", '|' -> "\|", '\n' -> "\n" (literal backslash-n), '\r' -> "\r".
 */
public class MessageProtocol {

    private static final char SEP = '|';
    private static final char ESC = '\\';
    private static final int FIELD_COUNT = 7;

    private MessageProtocol() { }

    public static String encode(Core.Message m) {
        if (m == null) {
            throw new IllegalArgumentException("message must not be null");
        }
        StringBuilder sb = new StringBuilder(128);
        sb.append(escape(m.messageId)).append(SEP);
        sb.append(escape(m.sessionId)).append(SEP);
        sb.append(escape(m.workerId)).append(SEP);
        sb.append(m.type == null ? -1 : m.type.ordinal()).append(SEP);
        sb.append(m.sequence).append(SEP);
        sb.append(m.timestampMs).append(SEP);
        sb.append(escape(m.payload == null ? "" : m.payload));
        return sb.toString();
    }

    public static Core.Message decode(String line) {
        if (line == null) {
            return null;
        }
        java.util.List<String> fields = new java.util.ArrayList<String>(FIELD_COUNT);
        StringBuilder cur = new StringBuilder();
        boolean escaped = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (escaped) {
                if (c == ESC || c == SEP) {
                    cur.append(c);
                } else if (c == 'n') {
                    cur.append('\n');
                } else if (c == 'r') {
                    cur.append('\r');
                } else {
                    return null; // invalid escape sequence
                }
                escaped = false;
            } else if (c == ESC) {
                escaped = true;
            } else if (c == SEP) {
                fields.add(cur.toString());
                cur.setLength(0);
            } else {
                cur.append(c);
            }
        }
        if (escaped || cur.length() > 0) {
            fields.add(cur.toString());
        }
        if (fields.size() != FIELD_COUNT) {
            return null;
        }
        int typeOrdinal;
        long sequence;
        long timestampMs;
        try {
            typeOrdinal = Integer.parseInt(fields.get(3));
            sequence = Long.parseLong(fields.get(4));
            timestampMs = Long.parseLong(fields.get(5));
        } catch (NumberFormatException e) {
            return null;
        }
        Core.MessageType[] types = Core.MessageType.values();
        if (typeOrdinal < 0 || typeOrdinal >= types.length) {
            return null;
        }
        return new Core.Message(fields.get(0), fields.get(1), fields.get(2),
                types[typeOrdinal], sequence, fields.get(6));
    }

    private static String escape(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ESC || c == SEP) {
                sb.append(ESC).append(c);
            } else if (c == '\n') {
                sb.append(ESC).append('n');
            } else if (c == '\r') {
                sb.append(ESC).append('r');
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    /** Bounded, thread-safe duplicate/sequence filter keyed by workerId. */
    public static class Deduper {

        private static final int MAX_IDS = 512;

        private final Map<String, Long> lastSequenceByWorker = new HashMap<String, Long>();
        private final ArrayDeque<String> idOrder = new ArrayDeque<String>(MAX_IDS);
        private final java.util.HashSet<String> seenIds = new java.util.HashSet<String>();

        /** Returns true if the message is new; false for duplicate ids or non-increasing sequences. */
        public synchronized boolean accept(Core.Message m) {
            if (m == null || m.messageId == null || m.workerId == null) {
                return false;
            }
            if (seenIds.contains(m.messageId)) {
                return false;
            }
            Long last = lastSequenceByWorker.get(m.workerId);
            if (last != null && m.sequence <= last.longValue()) {
                return false;
            }
            seenIds.add(m.messageId);
            idOrder.addLast(m.messageId);
            while (idOrder.size() > MAX_IDS) {
                String oldest = idOrder.pollFirst();
                if (oldest != null) {
                    seenIds.remove(oldest);
                }
            }
            lastSequenceByWorker.put(m.workerId, Long.valueOf(m.sequence));
            return true;
        }
    }
}
