import type {
  WorkflowBranchSnapshot,
  WorkflowGraphEdge,
  WorkflowJoinSnapshot
} from '../../../packages/platform-console/src/entities/workflow/types';
import type { Fields } from './runtime';

// A loop body may revisit the same fork and join. Arrivals belong to one pass only.
export function nextIteration(path: string, loop: string, port: string) {
  const parts = path === 'root' ? [] : path.split('/');
  const inside = parts.length >= 2 && parts[parts.length - 2] === loop;
  const counter = inside ? Number(parts.pop()) : 0;
  if (inside) parts.pop();
  if (port === 'body') parts.push(loop, String(counter + 1));
  return parts.join('/') || 'root';
}

export function branchHistory(
  runId: string,
  edges: WorkflowGraphEdge[],
  event: (name: string, payload: Fields, at: string) => void
) {
  const branchSnapshots: WorkflowBranchSnapshot[] = [];
  const joinSnapshots: WorkflowJoinSnapshot[] = [];
  const arrivals = new Map<string, Set<string>>();
  function freeze(sourceNodeKey: string, sourceNodeRunId: string, path: string, ports: string[], at: string) {
    const selected = edges.filter((edge) => edge.sourceNodeKey === sourceNodeKey && ports.includes(edge.sourcePort));
    const branchActivationKey = sourceNodeKey + ':' + path;
    const selectedEdgeKeys = selected.map((edge) => edge.edgeKey);
    const selectedTargetNodeKeys = [...new Set(selected.map((edge) => edge.targetNodeKey))];
    branchSnapshots.push({
      runId,
      sourceNodeKey,
      sourceNodeRunId,
      branchActivationKey,
      selectedEdgeKeys,
      selectedTargetNodeKeys,
      createdAt: at,
      snapshotId: sourceNodeRunId + '3'
    });
    event(
      'BRANCH_SNAPSHOT_FROZEN',
      {
        nodeKey: sourceNodeKey,
        branchActivationKey,
        selectedEdges: selectedEdgeKeys,
        selectedTargets: selectedTargetNodeKeys
      },
      at
    );
  }

  // The first arrival freezes the incoming edges reachable from the selected branches.
  function expectedEdges(join: string, path: string) {
    const selected = new Set(
      branchSnapshots
        .filter((row) => row.branchActivationKey === row.sourceNodeKey + ':' + path)
        .flatMap((row) => row.selectedEdgeKeys)
    );
    const incoming = edges.filter((edge) => edge.targetNodeKey === join);
    const reachable = new Set(edges.filter((edge) => selected.has(edge.edgeKey)).map((edge) => edge.targetNodeKey));
    for (const source of reachable) {
      if (source === join) continue;
      for (const edge of edges) if (edge.sourceNodeKey === source) reachable.add(edge.targetNodeKey);
    }
    const expected = incoming.filter((edge) => selected.has(edge.edgeKey) || reachable.has(edge.sourceNodeKey));
    return (expected.length ? expected : incoming).map((edge) => edge.edgeKey).sort();
  }

  function arrive(edge: WorkflowGraphEdge, config: Fields, path: string, at: string) {
    const { edgeKey, sourceNodeKey, targetNodeKey: nodeKey } = edge;
    const joinActivationKey = nodeKey + ':' + path;
    let snapshot = joinSnapshots.find((row) => row.joinActivationKey === joinActivationKey);
    if (!snapshot) {
      const expectedEdgeKeys = expectedEdges(nodeKey, path);
      const joinMode = String(config.joinMode ?? 'ALL');
      const requiredArrivals =
        joinMode === 'ANY' ? 1 : joinMode === 'N_OF' ? Number(config.requiredArrivals) : expectedEdgeKeys.length;
      snapshot = {
        snapshotId: runId + '4' + String(joinSnapshots.length + 1).padStart(3, '0'),
        runId,
        joinNodeKey: nodeKey,
        joinActivationKey,
        joinMode,
        requiredArrivals,
        expectedEdgeKeys,
        frozenAt: at
      };
      joinSnapshots.push(snapshot);
      arrivals.set(joinActivationKey, new Set());
      event(
        'JOIN_SNAPSHOT_FROZEN',
        { nodeKey, joinActivationKey, joinMode, requiredArrivals, expectedEdges: expectedEdgeKeys },
        at
      );
    }
    const arrived = arrivals.get(joinActivationKey)!;
    if (arrived.has(edgeKey)) return;
    const { joinMode, requiredArrivals, expectedEdgeKeys, frozenAt } = snapshot;
    const fulfilled = ready(snapshot);
    arrived.add(edgeKey);
    event('JOIN_ARRIVED', { nodeKey, edgeKey, sourceNodeKey }, at);
    // A late branch after ANY / N_OF still has a receipt, but cannot reopen the join.
    if (fulfilled || !ready(snapshot)) return;
    return {
      arrivedEdges: [...arrived].sort(),
      joinMode,
      requiredArrivals,
      frozenExpectedEdges: expectedEdgeKeys,
      frozenAt
    };
  }
  function ready(snapshot: WorkflowJoinSnapshot) {
    const arrived = arrivals.get(snapshot.joinActivationKey)!;
    return snapshot.joinMode === 'ALL'
      ? snapshot.expectedEdgeKeys.every((key) => arrived.has(key))
      : arrived.size >= snapshot.requiredArrivals;
  }
  return { branchSnapshots, joinSnapshots, freeze, arrive, allJoined: () => joinSnapshots.every(ready) };
}
