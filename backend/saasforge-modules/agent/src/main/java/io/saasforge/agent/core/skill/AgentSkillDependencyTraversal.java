package io.saasforge.agent.core.skill;

import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Shared closure limits for release admission and native loading, including reused DAG branches. */
public final class AgentSkillDependencyTraversal {
    public static final int MAX_SKILLS = 1_000;
    public static final int MAX_DEPTH = 64;

    private final ArrayDeque<Frame> path = new ArrayDeque<>();
    private final Set<Long> visiting = new HashSet<>();
    private final Map<Long, Integer> heights = new HashMap<>();

    /** Returns false for an already validated subtree after checking its depth at this location. */
    public boolean enter(Long id) {
        if (visiting.contains(id)) throw invalid("AGENT_SKILL_DEPENDENCY_CYCLE");
        Integer height = heights.get(id);
        if (height != null) {
            requireDepth(path.size() + height);
            includeChild(height);
            return false;
        }
        requireDepth(path.size() + 1);
        if (visiting.size() + heights.size() >= MAX_SKILLS) {
            throw invalid("AGENT_SKILL_DEPENDENCY_LIMIT");
        }
        visiting.add(id);
        path.addLast(new Frame(id));
        return true;
    }

    public void leave(Long id) {
        Frame frame = path.getLast();
        if (!frame.id.equals(id)) throw new IllegalStateException("skill traversal order mismatch");
        path.removeLast();
        visiting.remove(id);
        heights.put(id, frame.height);
        includeChild(frame.height);
    }

    private void includeChild(int height) {
        if (!path.isEmpty()) {
            Frame parent = path.getLast();
            parent.height = Math.max(parent.height, height + 1);
        }
    }

    private static void requireDepth(int depth) {
        if (depth > MAX_DEPTH) throw invalid("AGENT_SKILL_DEPENDENCY_LIMIT");
    }

    private static ApplicationException invalid(String code) {
        return new ApplicationException(ErrorType.BUSINESS, code, code);
    }

    private static final class Frame {
        private final Long id;
        private int height = 1;

        private Frame(Long id) {
            this.id = id;
        }
    }
}
