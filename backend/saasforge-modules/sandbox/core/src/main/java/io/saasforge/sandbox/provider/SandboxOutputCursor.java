package io.saasforge.sandbox.provider;

/** Byte offsets, not text offsets: a UTF-8 code point may span two output chunks. */
public record SandboxOutputCursor(long stdoutOffset, long stderrOffset) {

    public SandboxOutputCursor {
        if (stdoutOffset < 0 || stderrOffset < 0) {
            throw new IllegalArgumentException("process output cursor must not be negative");
        }
    }

    public static SandboxOutputCursor parse(String value) {
        if (value == null || !value.matches("[0-9]{1,19}:[0-9]{1,19}")) {
            throw new IllegalArgumentException("process output cursor is invalid");
        }
        String[] offsets = value.split(":", -1);
        try {
            return new SandboxOutputCursor(Long.parseLong(offsets[0]), Long.parseLong(offsets[1]));
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("process output cursor is invalid");
        }
    }

    public String encode() {
        return stdoutOffset + ":" + stderrOffset;
    }
}
