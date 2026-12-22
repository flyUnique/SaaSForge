package io.saasforge.app.im.provider.east;

import com.google.protobuf.CodedInputStream;
import com.google.protobuf.CodedOutputStream;
import com.google.protobuf.WireFormat;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import org.jspecify.annotations.Nullable;

record LarkSocketFrame(int service, int method, Map<String, String> headers, byte[] payload, byte[] correlation) {
    static final int LIMIT = 256 * 1024;
    private static final int CORRELATION_LIMIT = 16 * 1024;
    private static final long ASSEMBLY_WINDOW_NANOS = 5_000_000_000L;

    static LarkSocketFrame decode(byte[] raw) throws IOException {
        CodedInputStream input = CodedInputStream.newInstance(raw);
        boolean[] seen = new boolean[10];
        Map<String, String> headers = new HashMap<>();
        ByteArrayOutputStream correlation = new ByteArrayOutputStream();
        byte[] payload = new byte[0];
        int service = 0;
        int method = 0;
        while (!input.isAtEnd()) {
            int start = input.getTotalBytesRead();
            int tag = input.readTag();
            int number = WireFormat.getTagFieldNumber(tag);
            int type = WireFormat.getTagWireType(tag);
            if (type == WireFormat.WIRETYPE_START_GROUP || type == WireFormat.WIRETYPE_END_GROUP) {
                throw invalid();
            }
            if (number < seen.length && number != 5) {
                if (seen[number]) {
                    throw invalid();
                }
                seen[number] = true;
            }
            switch (number) {
                case 1, 2 -> {
                    require(type == WireFormat.WIRETYPE_VARINT);
                    input.readUInt64();
                }
                case 3 -> {
                    require(type == WireFormat.WIRETYPE_VARINT);
                    service = input.readInt32();
                }
                case 4 -> {
                    require(type == WireFormat.WIRETYPE_VARINT);
                    method = input.readInt32();
                }
                case 5 -> {
                    require(type == WireFormat.WIRETYPE_LENGTH_DELIMITED && headers.size() < 32);
                    readHeader(input.readByteArray(), headers);
                }
                case 8 -> {
                    require(type == WireFormat.WIRETYPE_LENGTH_DELIMITED);
                    payload = input.readByteArray();
                    continue;
                }
                default -> require(input.skipField(tag));
            }
            int length = input.getTotalBytesRead() - start;
            require(correlation.size() + length <= CORRELATION_LIMIT);
            correlation.write(raw, start, length);
        }
        require(seen[1] && seen[2] && seen[3] && seen[4]);
        return new LarkSocketFrame(service, method, headers, payload, correlation.toByteArray());
    }

    private static void readHeader(byte[] raw, Map<String, String> headers) throws IOException {
        CodedInputStream input = CodedInputStream.newInstance(raw);
        String key = null;
        String value = null;
        while (!input.isAtEnd()) {
            int tag = input.readTag();
            if (tag == 10 && key == null) {
                key = input.readStringRequireUtf8();
            } else if (tag == 18 && value == null) {
                value = input.readStringRequireUtf8();
            } else {
                throw invalid();
            }
        }
        require(key != null && !key.isEmpty() && key.length() <= 1024 && value != null && value.length() <= 1024);
        require(headers.putIfAbsent(key, value) == null);
    }

    static byte[] ping(int service) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(raw);
        output.writeUInt64(1, 0);
        output.writeUInt64(2, 0);
        output.writeInt32(3, service);
        output.writeInt32(4, 0);
        output.writeByteArray(5, header("type", "ping"));
        output.writeString(6, "");
        output.writeString(7, "");
        output.writeString(9, "");
        output.flush();
        return raw.toByteArray();
    }

    byte[] acknowledge(int code, long start) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        raw.writeBytes(correlation);
        CodedOutputStream output = CodedOutputStream.newInstance(raw);
        output.writeByteArray(5, header("biz_rt", Long.toString((System.nanoTime() - start) / 1_000_000)));
        output.writeByteArray(8, EastImProtocol.bytes("{\"code\":" + code + ",\"headers\":null,\"data\":null}"));
        output.flush();
        return raw.toByteArray();
    }

    private static byte[] header(String key, String value) throws IOException {
        ByteArrayOutputStream raw = new ByteArrayOutputStream();
        CodedOutputStream output = CodedOutputStream.newInstance(raw);
        output.writeString(1, key);
        output.writeString(2, value);
        output.flush();
        return raw.toByteArray();
    }

    private static void require(boolean valid) throws IOException {
        if (!valid) {
            throw invalid();
        }
    }

    private static IOException invalid() {
        return new IOException("IM_LARK_STREAM_INVALID_FRAME");
    }

    static final class Fragments {
        private final Map<String, Assembly> assemblies = new HashMap<>();

        @Nullable byte[] accept(LarkSocketFrame frame, long now) throws IOException {
            require(frame.payload.length > 0);
            String sum = frame.headers.getOrDefault("sum", "1");
            if ("1".equals(sum)) {
                return frame.payload;
            }
            int count;
            int sequence;
            try {
                count = Integer.parseInt(sum);
                sequence = Integer.parseInt(frame.headers.getOrDefault("seq", ""));
            } catch (NumberFormatException invalid) {
                throw invalid();
            }
            String id = frame.headers.getOrDefault("message_id", "");
            require(count >= 2 && count <= 16 && sequence >= 0 && sequence < count && !id.isBlank());
            assemblies.values().removeIf(part -> now - part.start >= ASSEMBLY_WINDOW_NANOS);
            Assembly assembly = assemblies.get(id);
            if (assembly == null) {
                require(assemblies.size() < 8);
                assembly = new Assembly(now, count);
                assemblies.put(id, assembly);
            }
            require(assembly.parts.length == count);
            byte[] previous = assembly.parts[sequence];
            if (previous != null) {
                require(Arrays.equals(previous, frame.payload));
                return null;
            }
            assembly.parts[sequence] = frame.payload;
            assembly.size += frame.payload.length;
            require(assembly.size <= LIMIT);
            if (++assembly.received < count) {
                return null;
            }
            assemblies.remove(id);
            ByteArrayOutputStream result = new ByteArrayOutputStream(assembly.size);
            for (byte[] part : assembly.parts) {
                result.writeBytes(part);
            }
            return result.toByteArray();
        }
    }

    private static final class Assembly {
        private final long start;
        private final byte[][] parts;
        private int received;
        private int size;

        private Assembly(long start, int count) {
            this.start = start;
            this.parts = new byte[count][];
        }
    }
}
