package io.saasforge.workflow.core.runtime;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;

public final class WorkflowIterationPath {

    public static final String ROOT = "root";

    private WorkflowIterationPath() {
    }

    public static String activationKey(String nodeKey, String iterationPath) {
        return WorkflowRuntimeContracts.requireText(nodeKey, "nodeKey") + ":" + require(iterationPath);
    }

    public static String pathFromActivationKey(String activationKey) {
        String normalized = WorkflowRuntimeContracts.requireText(activationKey, "activationKey");
        int separator = normalized.indexOf(':');
        if (separator < 0 || separator == normalized.length() - 1) {
            return ROOT;
        }
        String path = normalized.substring(separator + 1);
        if ("0".equals(path)) {
            return ROOT;
        }
        return require(path);
    }

    public static String childPath(String parentPath, String loopNodeKey, int iterationNo) {
        String parent = require(parentPath);
        String loopSegment = requireSegment(loopNodeKey, "loopNodeKey");
        if (iterationNo < 1) {
            throw new IllegalArgumentException("iterationNo must be positive");
        }
        String child = loopSegment + "/" + iterationNo;
        if (ROOT.equals(parent)) {
            return child;
        }
        return parent + "/" + child;
    }

    public static String parentPathForLoop(String iterationPath, String loopNodeKey) {
        String normalized = require(iterationPath);
        String loopSegment = requireSegment(loopNodeKey, "loopNodeKey");
        if (ROOT.equals(normalized)) {
            return ROOT;
        }
        List<String> segments = segments(normalized);
        int loopSegmentIndex = segments.size() - 2;
        if (loopSegmentIndex >= 0 && segments.get(loopSegmentIndex).equals(loopSegment)) {
            if (loopSegmentIndex == 0) {
                return ROOT;
            }
            return String.join("/", segments.subList(0, loopSegmentIndex));
        }
        return normalized;
    }

    public static int localIterationNo(String iterationPath) {
        String normalized = require(iterationPath);
        if (ROOT.equals(normalized)) {
            return 0;
        }
        List<String> segments = segments(normalized);
        return parseIterationNo(segments.getLast());
    }

    public static OptionalInt directChildIterationNo(
            String candidatePath,
            String parentPath,
            String loopNodeKey
    ) {
        String candidate = require(candidatePath);
        String parent = require(parentPath);
        String loopSegment = requireSegment(loopNodeKey, "loopNodeKey");
        if (ROOT.equals(candidate)) {
            return OptionalInt.empty();
        }
        List<String> candidateSegments = segments(candidate);
        List<String> expectedPrefix = ROOT.equals(parent) ? List.of() : segments(parent);
        if (candidateSegments.size() != expectedPrefix.size() + 2) {
            return OptionalInt.empty();
        }
        for (int index = 0; index < expectedPrefix.size(); index += 1) {
            if (!candidateSegments.get(index).equals(expectedPrefix.get(index))) {
                return OptionalInt.empty();
            }
        }
        if (!candidateSegments.get(expectedPrefix.size()).equals(loopSegment)) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(parseIterationNo(candidateSegments.get(expectedPrefix.size() + 1)));
    }

    public static Optional<String> parentPathForAncestorLoop(String iterationPath, String loopNodeKey) {
        String normalized = require(iterationPath);
        String loopSegment = requireSegment(loopNodeKey, "loopNodeKey");
        if (ROOT.equals(normalized)) {
            return Optional.empty();
        }
        List<String> pathSegments = segments(normalized);
        for (int index = 0; index < pathSegments.size(); index += 2) {
            if (!pathSegments.get(index).equals(loopSegment)) {
                continue;
            }
            if (index == 0) {
                return Optional.of(ROOT);
            }
            return Optional.of(String.join("/", pathSegments.subList(0, index)));
        }
        return Optional.empty();
    }

    public static boolean isInsideLoopScope(String candidatePath, String parentPath, String loopNodeKey) {
        String candidate = require(candidatePath);
        String parent = require(parentPath);
        String loopSegment = requireSegment(loopNodeKey, "loopNodeKey");
        if (ROOT.equals(candidate)) {
            return false;
        }
        List<String> candidateSegments = segments(candidate);
        List<String> expectedPrefix = ROOT.equals(parent) ? List.of() : segments(parent);
        if (candidateSegments.size() < expectedPrefix.size() + 2) {
            return false;
        }
        for (int index = 0; index < expectedPrefix.size(); index += 1) {
            if (!candidateSegments.get(index).equals(expectedPrefix.get(index))) {
                return false;
            }
        }
        if (!candidateSegments.get(expectedPrefix.size()).equals(loopSegment)) {
            return false;
        }
        parseIterationNo(candidateSegments.get(expectedPrefix.size() + 1));
        return true;
    }

    public static String require(String iterationPath) {
        String normalized = WorkflowRuntimeContracts.requireText(iterationPath, "iterationPath");
        if (ROOT.equals(normalized)) {
            return normalized;
        }
        List<String> segments = segments(normalized);
        if (segments.size() % 2 != 0) {
            throw new IllegalArgumentException("iterationPath must contain loop/iteration pairs");
        }
        for (int index = 0; index < segments.size(); index += 2) {
            requireSegment(segments.get(index), "loopNodeKey");
            parseIterationNo(segments.get(index + 1));
        }
        return normalized;
    }

    private static List<String> segments(String iterationPath) {
        if (iterationPath.startsWith("/") || iterationPath.endsWith("/") || iterationPath.contains("//")) {
            throw new IllegalArgumentException("iterationPath must not contain empty segments");
        }
        String[] rawSegments = iterationPath.split("/");
        List<String> segments = new ArrayList<>(rawSegments.length);
        for (String rawSegment : rawSegments) {
            segments.add(requireSegment(rawSegment, "iterationPathSegment"));
        }
        return List.copyOf(segments);
    }

    private static String requireSegment(String value, String name) {
        String segment = WorkflowRuntimeContracts.requireText(value, name);
        if (segment.contains("/") || segment.contains(":")) {
            throw new IllegalArgumentException(name + " must not contain '/' or ':'");
        }
        if (ROOT.equals(segment)) {
            throw new IllegalArgumentException(name + " must not be root");
        }
        return segment;
    }

    private static int parseIterationNo(String value) {
        try {
            int iterationNo = Integer.parseInt(value);
            if (iterationNo < 1) {
                throw new IllegalArgumentException("iterationPath iteration number must be positive");
            }
            return iterationNo;
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException("iterationPath iteration number must be an integer", exception);
        }
    }
}
