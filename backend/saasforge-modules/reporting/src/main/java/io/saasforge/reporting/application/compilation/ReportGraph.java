package io.saasforge.reporting.application.compilation;

import java.util.*;

public final class ReportGraph {
    private final SortedMap<String, SortedSet<String>> dependencies;
    public ReportGraph(Map<String, ? extends Set<String>> dependencies) {
        this.dependencies = new TreeMap<>();
        dependencies.forEach((node, deps) -> this.dependencies.put(node, new TreeSet<>(deps)));
        this.dependencies.values().forEach(deps -> deps.forEach(dep -> this.dependencies.putIfAbsent(dep, new TreeSet<>())));
    }
    public List<String> cycle() { Set<String> done = new HashSet<>(); List<String> path = new ArrayList<>(); for (String node : dependencies.keySet()) { List<String> found = visit(node, done, new LinkedHashSet<>(), path); if (!found.isEmpty()) return found; } return List.of(); }
    private List<String> visit(String node, Set<String> done, LinkedHashSet<String> active, List<String> ignored) { if (done.contains(node)) return List.of(); if (!active.add(node)) { List<String> result = new ArrayList<>(); boolean capture = false; for (String item : active) { if (item.equals(node)) capture = true; if (capture) result.add(item); } result.add(node); return result; } for (String dep : dependencies.get(node)) { List<String> cycle = visit(dep, done, active, ignored); if (!cycle.isEmpty()) return cycle; } active.remove(node); done.add(node); return List.of(); }
    public List<List<String>> topologicalLayers() { if (!cycle().isEmpty()) throw new IllegalStateException("graph contains a cycle"); Map<String, Integer> indegree = new TreeMap<>(); Map<String, SortedSet<String>> dependents = new TreeMap<>(); dependencies.forEach((node, deps) -> { indegree.put(node, deps.size()); deps.forEach(dep -> dependents.computeIfAbsent(dep, ignored -> new TreeSet<>()).add(node)); }); List<List<String>> layers = new ArrayList<>(); SortedSet<String> ready = new TreeSet<>(); for (Map.Entry<String, Integer> entry : indegree.entrySet()) if (entry.getValue() == 0) ready.add(entry.getKey()); while (!ready.isEmpty()) { List<String> layer = List.copyOf(ready); layers.add(layer); SortedSet<String> next = new TreeSet<>(); for (String node : layer) for (String dependent : dependents.getOrDefault(node, new TreeSet<>())) if (indegree.merge(dependent, -1, Integer::sum) == 0) next.add(dependent); ready = next; } return List.copyOf(layers); }
}
