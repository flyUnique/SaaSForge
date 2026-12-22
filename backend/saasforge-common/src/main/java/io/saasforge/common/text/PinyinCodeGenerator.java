package io.saasforge.common.text;

import net.sourceforge.pinyin4j.PinyinHelper;

import java.util.Locale;
import java.util.Objects;
import java.util.Set;

public final class PinyinCodeGenerator {

    private PinyinCodeGenerator() {
    }

    public static String generate(String text, String blankMessage) {
        String code = toBaseCode(text);
        if (code.isBlank()) {
            throw new IllegalArgumentException(blankMessage);
        }
        return code;
    }

    public static String generateUnique(String text, Set<String> existingCodes, String blankMessage) {
        Objects.requireNonNull(existingCodes, "existingCodes must not be null");
        String baseCode = generate(text, blankMessage);
        if (!existingCodes.contains(baseCode)) {
            return baseCode;
        }
        for (int suffix = 2; ; suffix++) {
            String candidate = baseCode + "_" + suffix;
            if (!existingCodes.contains(candidate)) {
                return candidate;
            }
        }
    }

    public static String generateInitials(String text, int maxLength, String blankMessage) {
        String initials = toInitials(text, maxLength);
        if (initials.isBlank()) {
            throw new IllegalArgumentException(blankMessage);
        }
        return initials;
    }

    private static String toBaseCode(String text) {
        Objects.requireNonNull(text, "text must not be null");
        StringBuilder builder = new StringBuilder();
        for (char character : text.trim().toCharArray()) {
            String[] pinyin = PinyinHelper.toHanyuPinyinStringArray(character);
            if (pinyin != null) {
                builder.append(pinyin[0].replaceAll("[1-5]$", ""));
            } else if (Character.isLetterOrDigit(character)) {
                builder.append(character);
            }
        }
        return builder.toString().toUpperCase(Locale.ROOT);
    }

    private static String toInitials(String text, int maxLength) {
        Objects.requireNonNull(text, "text must not be null");
        if (maxLength < 1) {
            throw new IllegalArgumentException("maxLength must be positive");
        }
        StringBuilder builder = new StringBuilder();
        for (char character : text.trim().toCharArray()) {
            String[] pinyin = PinyinHelper.toHanyuPinyinStringArray(character);
            if (pinyin != null && pinyin[0] != null && !pinyin[0].isBlank()) {
                builder.append(pinyin[0].charAt(0));
            } else if (Character.isLetterOrDigit(character)) {
                builder.append(character);
            }
            if (builder.length() >= maxLength) {
                break;
            }
        }
        return builder.toString().toUpperCase(Locale.ROOT);
    }
}
