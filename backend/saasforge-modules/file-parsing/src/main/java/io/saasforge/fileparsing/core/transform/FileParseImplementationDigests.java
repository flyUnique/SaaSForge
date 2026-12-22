package io.saasforge.fileparsing.core.transform;

import io.saasforge.common.crypto.Sha256Digests;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/** Fingerprints the explicitly declared implementation closure, including each class's nested classes. */
public final class FileParseImplementationDigests {
    private FileParseImplementationDigests() { }
    public static String of(Class<?>... implementations) {
        List<String> frames = new ArrayList<>();
        var closure=new java.util.LinkedHashSet<Class<?>>();
        for(var implementation:implementations) {
            closure.add(implementation);
            // Reflection's getDeclaredClasses omits local and anonymous execution bodies.
            Arrays.stream(implementation.getNestMembers()).filter(type -> type.getName().startsWith(implementation.getName()+"$"))
                    .forEach(closure::add);
        }
        closure.stream().sorted(Comparator.comparing(Class::getName)).forEach(type -> collect(type, frames));
        return Sha256Digests.framed(frames.toArray(String[]::new));
    }
    private static void collect(Class<?> implementation, List<String> frames) {
        String path = "/" + implementation.getName().replace('.', '/') + ".class";
        try (var source = implementation.getResourceAsStream(path)) {
            if (source == null) throw new IllegalStateException("transform implementation bytecode is unavailable");
            frames.add(implementation.getName());
            frames.add(Sha256Digests.bytes(source.readAllBytes()));
        } catch (IOException invalid) {
            throw new IllegalStateException("cannot fingerprint transform implementation", invalid);
        }
    }
}
