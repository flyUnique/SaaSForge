package io.saasforge.ocr.application;

import io.saasforge.ocr.domain.OcrExecutionProfile;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable server catalogue. Unknown, retired or changed accepted profiles never select a fallback. */
public final class OcrExecutionProfileRegistry {
    public record RegisteredProfile(Long sourceAppId, String code, String version, String providerCode,
            Map<String, String> options, boolean active) { }
    private record Key(Long appId, String code, String version) { }
    private record Entry(OcrExecutionProfile profile, boolean active) { }
    private final Map<Key, Entry> profiles;

    public OcrExecutionProfileRegistry(Collection<RegisteredProfile> registrations) {
        Map<Key, Entry> indexed = new LinkedHashMap<>();
        for (RegisteredProfile registration : Objects.requireNonNull(registrations, "registrations must not be null")) {
            OcrExecutionProfile profile = new OcrExecutionProfile(registration.sourceAppId(), registration.code(), registration.version(),
                    OcrProviderRegistry.canonicalCode(registration.providerCode()), registration.options(), null);
            if (indexed.putIfAbsent(new Key(profile.sourceAppId(), profile.code(), profile.version()),
                    new Entry(profile, registration.active())) != null) throw new IllegalArgumentException("Duplicate OCR profile registration");
        }
        profiles = Map.copyOf(indexed);
    }

    public static OcrExecutionProfileRegistry empty() { return new OcrExecutionProfileRegistry(List.of()); }

    public OcrExecutionProfile freeze(Long appId, OcrProfileSelection selection) {
        if (selection == null) return null;
        if (appId == null || appId <= 0) throw unavailable();
        Entry entry = profiles.get(new Key(appId, selection.code(), selection.version()));
        if (entry == null || !entry.active()) throw unavailable();
        return entry.profile();
    }

    public OcrExecutionProfile requireFrozen(Long appId, OcrExecutionProfile frozen) {
        if (frozen == null) return null;
        if (!Objects.equals(appId, frozen.sourceAppId())) throw unavailable();
        OcrExecutionProfile current = freeze(appId, new OcrProfileSelection(frozen.code(), frozen.version()));
        if (!current.equals(frozen)) throw unavailable();
        return frozen;
    }

    private static OcrCapabilityException unavailable() {
        return new OcrCapabilityException("OCR_EXECUTION_PROFILE_UNAVAILABLE", "OCR execution profile is unavailable or changed", false);
    }
}
