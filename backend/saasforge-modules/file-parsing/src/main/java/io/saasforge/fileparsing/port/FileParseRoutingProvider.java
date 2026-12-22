package io.saasforge.fileparsing.port;

import io.saasforge.fileparsing.core.flow.FileParseExecutionScope;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Objects;

/** A server-installed adapter for a business-owned, immutable routing catalog. */
public interface FileParseRoutingProvider {
    String code();

    /** Change this version when the matching semantics change. */
    String version();

    ReleaseRef currentRelease(Long appId, Long tenantId);

    Release readRelease(Long appId, Long tenantId, String version);

    /** Resolve only against the supplied release and use evidence only as input to matching. */
    Match match(FileParseExecutionScope scope, ReleaseRef release, JsonNode evidence);

    record ReleaseRef(Long appId, String version, String digest) {
        public ReleaseRef {
            if (appId == null || appId < 1 || !validCode(version)
                    || digest == null || !digest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("routing release requires App, version and digest");
            }
        }
    }

    record Release(ReleaseRef reference, List<Route> routes) {
        public Release {
            Objects.requireNonNull(reference);
            routes = List.copyOf(routes);
            if (routes.isEmpty() || routes.stream().map(Route::code).distinct().count() != routes.size()) {
                throw new IllegalArgumentException("routing release requires distinct routes");
            }
        }
    }

    enum Granularity { PAGE, GROUP }

    record Route(String code, String profileCode, int profileVersionNo, Granularity granularity, JsonNode cleaning) {
        public Route {
            if (!validCode(code) || profileCode == null || profileCode.isBlank()
                    || !profileCode.equals(profileCode.strip()) || profileVersionNo < 1) {
                throw new IllegalArgumentException("route requires explicit code and target Profile version");
            }
            Objects.requireNonNull(granularity);
            cleaning = Objects.requireNonNull(cleaning).deepCopy();
        }

        @Override public JsonNode cleaning() {
            return cleaning.deepCopy();
        }
    }

    enum MatchStatus { MATCHED, UNKNOWN, AMBIGUOUS, LOW_CONFIDENCE }

    record Match(MatchStatus status, String routeCode, List<String> candidateRouteCodes) {
        public Match {
            Objects.requireNonNull(status);
            candidateRouteCodes = List.copyOf(candidateRouteCodes);
            if (status == MatchStatus.MATCHED ? !validCode(routeCode) || !candidateRouteCodes.isEmpty()
                    : routeCode != null || candidateRouteCodes.stream().anyMatch(code -> !validCode(code))
                            || candidateRouteCodes.stream().distinct().count() != candidateRouteCodes.size()) {
                throw new IllegalArgumentException("invalid routing match");
            }
        }
    }

    private static boolean validCode(String code) {
        return code != null && code.matches("[A-Za-z0-9][A-Za-z0-9_.:-]{0,127}");
    }
}
