// SPDX-License-Identifier: Apache-2.0
package com.android.server.tripwire;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.zip.CRC32C;

/**
 * Deterministic binary codec with CRC-32C integrity check and strict bounds for
 * Tripwire history ({@code history.v1}) and settings ({@code config.v1}).
 * Corrupt or oversize inputs fail safe to empty/default without throwing (ADR-449).
 */
public final class HistoryCodec {
    public static final int HISTORY_MAGIC = 0x54574831; // "TWH1"
    public static final int CONFIG_MAGIC = 0x54574331;  // "TWC1"
    public static final int UPDATE_MAGIC = 0x54575531;  // "TWU1"
    public static final int VERSION = 1;
    private static final int UPDATE_FRAME_BYTES = 4 + 1 + 4 + 4; // magic, version, count, CRC
    public static final int MAX_BYTES = 2 * 1024 * 1024;

    private HistoryCodec() {}

    public static byte[] encodeHistory(Map<String, List<TripwireStore.ChannelCounters>> byPackage) {
        TreeMap<String, List<TripwireStore.ChannelCounters>> sorted = new TreeMap<>();
        if (byPackage != null) {
            for (Map.Entry<String, List<TripwireStore.ChannelCounters>> e : byPackage.entrySet()) {
                if (SurfaceCatalog.validPackage(e.getKey()) && e.getValue() != null && !e.getValue().isEmpty()) {
                    sorted.put(e.getKey(), e.getValue());
                }
            }
        }
        if (sorted.size() > TripwireStore.MAX_PACKAGES_PER_USER) {
            throw new IllegalStateException("too many packages: " + sorted.size());
        }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(baos);
            dos.writeInt(HISTORY_MAGIC);
            dos.writeByte(VERSION);
            dos.writeInt(sorted.size());
            for (Map.Entry<String, List<TripwireStore.ChannelCounters>> e : sorted.entrySet()) {
                writeString(dos, e.getKey());
                List<TripwireStore.ChannelCounters> chs = e.getValue();
                if (chs.size() > SurfaceCatalog.CHANNEL_COUNT) {
                    throw new IllegalStateException("too many channels: " + chs.size());
                }
                dos.writeInt(chs.size());
                for (TripwireStore.ChannelCounters c : chs) {
                    dos.writeInt(c.channel);
                    dos.writeInt(c.fgSessions);
                    dos.writeInt(c.bgSessions);
                    dos.writeInt(c.deniedAttempts);
                    dos.writeInt(c.decoyHits);
                    dos.writeInt(c.substituteSessions);
                    dos.writeLong(c.firstSeenSec);
                    dos.writeLong(c.lastSeenSec);
                    dos.writeByte(c.label);
                }
            }
            dos.flush();
            return appendCrc(baos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("encodeHistory failed", e);
        }
    }

    public static Map<String, List<TripwireStore.ChannelCounters>> decodeHistory(byte[] raw) {
        byte[] payload = verifyFrame(raw, HISTORY_MAGIC);
        if (payload == null) {
            return Collections.emptyMap();
        }
        try {
            ByteArrayInputStream bais = new ByteArrayInputStream(payload);
            DataInputStream dis = new DataInputStream(bais);
            dis.skipBytes(5); // magic (4) + version (1)
            int pkgCount = dis.readInt();
            if (pkgCount < 0 || pkgCount > TripwireStore.MAX_PACKAGES_PER_USER) {
                return Collections.emptyMap();
            }
            Map<String, List<TripwireStore.ChannelCounters>> out = new TreeMap<>();
            for (int i = 0; i < pkgCount; i++) {
                String pkg = readString(dis, SurfaceCatalog.MAX_PACKAGE_CHARS);
                if (!SurfaceCatalog.validPackage(pkg) || out.containsKey(pkg)) {
                    return Collections.emptyMap();
                }
                int chCount = dis.readInt();
                if (chCount <= 0 || chCount > SurfaceCatalog.CHANNEL_COUNT) {
                    return Collections.emptyMap();
                }
                int seenChannelMask = 0;
                List<TripwireStore.ChannelCounters> list = new ArrayList<>(chCount);
                for (int j = 0; j < chCount; j++) {
                    int ch = dis.readInt();
                    if (!SurfaceCatalog.isValidChannel(ch) || (seenChannelMask & (1 << ch)) != 0) {
                        return Collections.emptyMap();
                    }
                    seenChannelMask |= (1 << ch);
                    int fg = dis.readInt();
                    int bg = dis.readInt();
                    int den = dis.readInt();
                    int dec = dis.readInt();
                    int sub = dis.readInt();
                    long first = dis.readLong();
                    long last = dis.readLong();
                    int lbl = dis.readUnsignedByte();
                    list.add(new TripwireStore.ChannelCounters(ch, fg, bg, den, dec, sub, first, last, lbl));
                }
                out.put(pkg, list);
            }
            if (bais.available() != 0) {
                return Collections.emptyMap();
            }
            return out;
        } catch (IOException | IllegalArgumentException e) {
            return Collections.emptyMap();
        }
    }

    public static byte[] encodeUpdates(Map<String, UpdateLog.Entry> byPackage) {
        TreeMap<String, UpdateLog.Entry> sorted = new TreeMap<>(byPackage);
        sorted.keySet().removeIf(pkg -> !SurfaceCatalog.validPackage(pkg));
        if (sorted.size() > TripwireStore.MAX_PACKAGES_PER_USER) {
            throw new IllegalStateException("too many packages: " + sorted.size());
        }
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(baos);
            // Whole entries only, as many as fit: a full file is cut, never a crash of system_server.
            ByteArrayOutputStream body = new ByteArrayOutputStream();
            int count = 0;
            for (Map.Entry<String, UpdateLog.Entry> e : sorted.entrySet()) {
                byte[] one = encodeUpdate(e.getKey(), e.getValue());
                if (body.size() + one.length + UPDATE_FRAME_BYTES > MAX_BYTES) {
                    break;
                }
                body.write(one);
                count++;
            }
            dos.writeInt(UPDATE_MAGIC);
            dos.writeByte(VERSION);
            dos.writeInt(count);
            body.writeTo(dos);
            dos.flush();
            return appendCrc(baos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("encodeUpdates failed", e);
        }
    }

    private static byte[] encodeUpdate(String packageName, UpdateLog.Entry entry)
            throws IOException {
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        DataOutputStream dos = new DataOutputStream(baos);
        writeString(dos, packageName);
        dos.writeLong(entry.oldVersion);
        dos.writeLong(entry.newVersion);
        dos.writeLong(entry.updatedSec);
        dos.writeInt(entry.storedFg);
        dos.writeInt(entry.storedBg);
        dos.writeInt(entry.newPermissions.size());
        for (String permission : entry.newPermissions) {
            writeString(dos, permission);
        }
        dos.flush();
        return baos.toByteArray();
    }

    public static Map<String, UpdateLog.Entry> decodeUpdates(byte[] raw) {
        byte[] payload = verifyFrame(raw, UPDATE_MAGIC);
        if (payload == null) {
            return Collections.emptyMap();
        }
        try {
            ByteArrayInputStream bais = new ByteArrayInputStream(payload);
            DataInputStream dis = new DataInputStream(bais);
            dis.skipBytes(5); // magic (4) + version (1)
            int count = dis.readInt();
            if (count < 0 || count > TripwireStore.MAX_PACKAGES_PER_USER) {
                return Collections.emptyMap();
            }
            Map<String, UpdateLog.Entry> out = new TreeMap<>();
            for (int i = 0; i < count; i++) {
                String pkg = readString(dis, SurfaceCatalog.MAX_PACKAGE_CHARS);
                long oldVersion = dis.readLong();
                long newVersion = dis.readLong();
                long updatedSec = dis.readLong();
                int seenFg = dis.readInt();
                int seenBg = dis.readInt();
                int permissions = dis.readInt();
                if (!SurfaceCatalog.validPackage(pkg) || out.containsKey(pkg) || updatedSec < 0L
                        || ((seenFg | seenBg) >>> SurfaceCatalog.CHANNEL_COUNT) != 0
                        || permissions < 0 || permissions > UpdateLog.MAX_PERMISSIONS) {
                    return Collections.emptyMap();
                }
                List<String> names = new ArrayList<>(permissions);
                for (int j = 0; j < permissions; j++) {
                    names.add(readString(dis, UpdateLog.MAX_PERMISSION_BYTES));
                }
                out.put(pkg, new UpdateLog.Entry(oldVersion, newVersion, updatedSec, names,
                        seenFg, seenBg, seenFg, seenBg, true));
            }
            return bais.available() == 0 ? out : Collections.emptyMap();
        } catch (IOException e) {
            return Collections.emptyMap();
        }
    }

    public static byte[] encodeConfig(DecoyPolicy config) {
        DecoyPolicy safe = config == null ? DecoyPolicy.DEFAULT : config;
        try {
            ByteArrayOutputStream baos = new ByteArrayOutputStream();
            DataOutputStream dos = new DataOutputStream(baos);
            dos.writeInt(CONFIG_MAGIC);
            dos.writeByte(VERSION);
            dos.writeByte(safe.historyEnabled() ? 1 : 0);
            dos.writeInt(safe.retentionDays());
            dos.writeByte(safe.defaultBaitEnabled() ? 1 : 0);
            Map<DecoyPolicy.OverrideKey, Integer> ovs = safe.overrides();
            dos.writeInt(ovs.size());
            for (Map.Entry<DecoyPolicy.OverrideKey, Integer> e : ovs.entrySet()) {
                DecoyPolicy.OverrideKey k = e.getKey();
                dos.writeInt(k.userId);
                writeString(dos, k.packageName);
                dos.writeByte(k.surface);
                dos.writeByte(e.getValue());
            }
            dos.writeByte(safe.clipboardDecoyGlobal() ? 1 : 0);
            dos.flush();
            return appendCrc(baos.toByteArray());
        } catch (IOException e) {
            throw new IllegalStateException("encodeConfig failed", e);
        }
    }

    public static DecoyPolicy decodeConfig(byte[] raw) {
        byte[] payload = verifyFrame(raw, CONFIG_MAGIC);
        if (payload == null) {
            return DecoyPolicy.DEFAULT;
        }
        try {
            ByteArrayInputStream bais = new ByteArrayInputStream(payload);
            DataInputStream dis = new DataInputStream(bais);
            dis.skipBytes(5); // magic (4) + version (1)
            int histByte = dis.readUnsignedByte();
            if (histByte != 0 && histByte != 1) {
                return DecoyPolicy.DEFAULT;
            }
            int days = dis.readInt();
            int baitByte = dis.readUnsignedByte();
            if (baitByte != 0 && baitByte != 1) {
                return DecoyPolicy.DEFAULT;
            }
            int count = dis.readInt();
            if (count < 0 || count > DecoyPolicy.MAX_OVERRIDES) {
                return DecoyPolicy.DEFAULT;
            }
            TreeMap<DecoyPolicy.OverrideKey, Integer> ovs = new TreeMap<>();
            for (int i = 0; i < count; i++) {
                int userId = dis.readInt();
                String pkg = readString(dis, SurfaceCatalog.MAX_PACKAGE_CHARS);
                int surface = dis.readUnsignedByte();
                int mode = dis.readUnsignedByte();
                DecoyPolicy.OverrideKey key = new DecoyPolicy.OverrideKey(userId, pkg, surface);
                if (ovs.containsKey(key) || !DecoyPolicy.isValidMode(mode)) {
                    return DecoyPolicy.DEFAULT;
                }
                ovs.put(key, mode);
            }
            // the clipboard switch is absent in a config written before it existed
            int clipByte = bais.available() == 0 ? 0 : dis.readUnsignedByte();
            if (clipByte != 0 && clipByte != 1) {
                return DecoyPolicy.DEFAULT;
            }
            if (bais.available() != 0) {
                return DecoyPolicy.DEFAULT;
            }
            return new DecoyPolicy(histByte == 1, days, baitByte == 1, ovs, clipByte == 1);
        } catch (IOException | IllegalArgumentException e) {
            return DecoyPolicy.DEFAULT;
        }
    }

    private static byte[] appendCrc(byte[] payload) {
        if (payload.length + 4 > MAX_BYTES) {
            throw new IllegalStateException("encoded frame exceeds MAX_BYTES: " + (payload.length + 4));
        }
        CRC32C crc = new CRC32C();
        crc.update(payload);
        int val = (int) crc.getValue();
        byte[] out = new byte[payload.length + 4];
        System.arraycopy(payload, 0, out, 0, payload.length);
        out[payload.length] = (byte) (val >>> 24);
        out[payload.length + 1] = (byte) (val >>> 16);
        out[payload.length + 2] = (byte) (val >>> 8);
        out[payload.length + 3] = (byte) val;
        return out;
    }

    static byte[] verifyFrame(byte[] raw, int expectedMagic) {
        if (raw == null || raw.length < 9 || raw.length > MAX_BYTES) {
            return null;
        }
        int payloadLen = raw.length - 4;
        int expectedCrc = ((raw[payloadLen] & 0xFF) << 24)
                | ((raw[payloadLen + 1] & 0xFF) << 16)
                | ((raw[payloadLen + 2] & 0xFF) << 8)
                | (raw[payloadLen + 3] & 0xFF);
        CRC32C crc = new CRC32C();
        crc.update(raw, 0, payloadLen);
        if ((int) crc.getValue() != expectedCrc) {
            return null;
        }
        int magic = ((raw[0] & 0xFF) << 24)
                | ((raw[1] & 0xFF) << 16)
                | ((raw[2] & 0xFF) << 8)
                | (raw[3] & 0xFF);
        if (magic != expectedMagic) {
            return null;
        }
        int version = raw[4] & 0xFF;
        if (version != VERSION) {
            return null;
        }
        byte[] payload = new byte[payloadLen];
        System.arraycopy(raw, 0, payload, 0, payloadLen);
        return payload;
    }

    private static void writeString(DataOutputStream dos, String s) throws IOException {
        byte[] b = s.getBytes(StandardCharsets.UTF_8);
        dos.writeShort(b.length);
        dos.write(b);
    }

    private static String readString(DataInputStream dis, int maxLen) throws IOException {
        int len = dis.readUnsignedShort();
        if (len <= 0 || len > maxLen) {
            throw new IOException("string length out of bounds: " + len);
        }
        byte[] b = new byte[len];
        dis.readFully(b);
        return new String(b, StandardCharsets.UTF_8);
    }
}
