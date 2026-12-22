package io.saasforge.file.application;

import java.security.SecureRandom;
import java.util.Locale;

public class RandomFileCodeGenerator implements FileCodeGenerator {

    private static final char[] ALPHABET = "0123456789abcdefghjkmnpqrstvwxyz".toCharArray();

    private final SecureRandom random = new SecureRandom();

    @Override
    public String nextFileCode() {
        char[] value = new char[26];
        for (int index = 0; index < value.length; index++) {
            value[index] = ALPHABET[random.nextInt(ALPHABET.length)];
        }
        return ("file_" + new String(value)).toLowerCase(Locale.ROOT);
    }
}
