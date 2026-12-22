package io.saasforge.fileparsing.core.workspace;

import io.saasforge.fileparsing.core.stage.FileParseStageCode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** The confirmed choice addresses a scoped group and an option frozen by ROUTE. */
public final class FileParseRouteConfirmation {

    private FileParseRouteConfirmation() {
    }

    public static Map<String, String> validatedSelections(
            FileParseCheckpoint checkpoint, Map<Long, String> selectedRoutes
    ) {
        Map<String, String> selections = new LinkedHashMap<>();
        selectedRoutes.forEach((groupId, routeCode) -> selections.put(groupId.toString(), routeCode));
        return validate(checkpoint, selections);
    }

    public static Map<Long, String> selectedRoutes(FileParseCheckpoint checkpoint) {
        if (checkpoint.state() != FileParseCheckpointState.CONFIRMED
                || !"SYS_USER".equals(checkpoint.resolvedByType())
                || !(checkpoint.safeSummary().get("resolution") instanceof Map<?, ?> resolution)
                || !"CONFIRMED".equals(resolution.get("decision"))
                || !(resolution.get("selectedRoutes") instanceof Map<?, ?> selections)) {
            throw new IllegalStateException("route choices require a confirmed checkpoint");
        }
        Map<Long, String> routes = new LinkedHashMap<>();
        validate(checkpoint, selections).forEach((id, route) -> routes.put(Long.valueOf(id), route));
        return Map.copyOf(routes);
    }

    public static boolean validRouteCode(String value) {
        return value != null && value.matches("[A-Za-z0-9_.:-]{1,128}");
    }

    private static Map<String, String> validate(FileParseCheckpoint checkpoint, Map<?, ?> selections) {
        if (checkpoint.stageCode() != FileParseStageCode.ROUTE
                || checkpoint.checkpointType() != FileParseCheckpointType.ROUTE_CONFIRMATION
                || !validDigest(checkpoint.safeSummary().get("releaseDigest"))
                || !(checkpoint.safeSummary().get("evidenceDigests") instanceof Map<?, ?> digests)
                || !(checkpoint.safeSummary().get("choices") instanceof Map<?, ?> choices)
                || choices.isEmpty()) {
            throw new IllegalStateException("route confirmation checkpoint has invalid frozen options");
        }
        if (!choices.keySet().equals(selections.keySet())) {
            throw new IllegalArgumentException("route confirmation must select exactly the unresolved groups");
        }
        Map<String, String> selected = new LinkedHashMap<>();
        for (var choice : choices.entrySet()) {
            if (!(choice.getKey() instanceof String id) || !validGroupId(id) || !validDigest(digests.get(id))
                    || !(choice.getValue() instanceof List<?> options) || options.isEmpty()
                    || options.stream().anyMatch(option -> !(option instanceof String route) || !validRouteCode(route))) {
                throw new IllegalStateException("route confirmation checkpoint has invalid frozen options");
            }
            if (!(selections.get(id) instanceof String route) || !options.contains(route)) {
                throw new IllegalArgumentException("selected route is outside the available route choices");
            }
            selected.put(id, route);
        }
        return Map.copyOf(selected);
    }

    private static boolean validGroupId(String value) {
        try {
            long id = Long.parseLong(value);
            return id > 0 && Long.toString(id).equals(value);
        } catch (NumberFormatException ex) {
            return false;
        }
    }

    private static boolean validDigest(Object value) {
        return value instanceof String digest && digest.matches("[a-f0-9]{64}");
    }
}
