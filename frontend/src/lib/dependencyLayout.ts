import type { DependencyEdge, DependencyMap, DependencyNode } from '../api/types';

export const NODE_WIDTH = 196;
export const NODE_HEIGHT = 54;
export const COLUMN_GAP = 96;
export const ROW_GAP = 22;
export const PADDING = 16;

export interface PlacedNode extends DependencyNode {
  column: number;
  x: number;
  y: number;
}

export interface Layout {
  nodes: PlacedNode[];
  byId: Map<string, PlacedNode>;
  width: number;
  height: number;
}

const TYPE_ORDER: Record<DependencyNode['type'], number> = { SERVICE: 0, MESSAGING: 1, DATABASE: 2, EXTERNAL: 3 };

/**
 * Left-to-right layers: services nobody calls on the left, each service one column right of its
 * deepest caller, and databases, queues and external systems in a last column. Cycles cannot
 * push a service further than the number of services.
 */
export function layoutDependencies(map: Pick<DependencyMap, 'nodes' | 'edges'>): Layout {
  const services = map.nodes.filter((n) => n.type === 'SERVICE');
  const depth = new Map<string, number>(services.map((n) => [n.id, 0]));
  const serviceEdges = map.edges.filter((e) => depth.has(e.source) && depth.has(e.target) && e.source !== e.target);
  const limit = Math.max(0, services.length - 1);
  for (let pass = 0; pass < services.length; pass++) {
    let changed = false;
    for (const e of serviceEdges) {
      const next = Math.min(limit, (depth.get(e.source) ?? 0) + 1);
      if (next > (depth.get(e.target) ?? 0)) {
        depth.set(e.target, next);
        changed = true;
      }
    }
    if (!changed) break;
  }
  const serviceColumns = services.length === 0 ? 0 : Math.max(...services.map((n) => depth.get(n.id) ?? 0)) + 1;
  const columns = new Map<number, DependencyNode[]>();
  for (const n of map.nodes) {
    const column = n.type === 'SERVICE' ? (depth.get(n.id) ?? 0) : serviceColumns;
    columns.set(column, [...(columns.get(column) ?? []), n]);
  }
  const placed: PlacedNode[] = [];
  let tallest = 0;
  for (const [column, nodes] of [...columns.entries()].sort((a, b) => a[0] - b[0])) {
    nodes.sort((a, b) => TYPE_ORDER[a.type] - TYPE_ORDER[b.type] || a.name.localeCompare(b.name));
    nodes.forEach((n, row) => {
      placed.push({
        ...n,
        column,
        x: PADDING + column * (NODE_WIDTH + COLUMN_GAP),
        y: PADDING + row * (NODE_HEIGHT + ROW_GAP),
      });
    });
    tallest = Math.max(tallest, nodes.length);
  }
  const columnCount = columns.size === 0 ? 0 : Math.max(...columns.keys()) + 1;
  return {
    nodes: placed,
    byId: new Map(placed.map((n) => [n.id, n])),
    width: columnCount === 0 ? 0 : PADDING * 2 + columnCount * NODE_WIDTH + (columnCount - 1) * COLUMN_GAP,
    height: tallest === 0 ? 0 : PADDING * 2 + tallest * NODE_HEIGHT + (tallest - 1) * ROW_GAP,
  };
}

/** A smooth path from the right side of the caller to the left side of the callee (or a loop back). */
export function edgePath(from: PlacedNode, to: PlacedNode): string {
  const sx = from.x + NODE_WIDTH;
  const sy = from.y + NODE_HEIGHT / 2;
  const tx = to.x;
  const ty = to.y + NODE_HEIGHT / 2;
  if (tx > sx) {
    const bend = (tx - sx) / 2;
    return `M ${sx} ${sy} C ${sx + bend} ${sy}, ${tx - bend} ${ty}, ${tx} ${ty}`;
  }
  // The callee is in the same or an earlier column (a cycle): go around below.
  const below = Math.max(from.y, to.y) + NODE_HEIGHT + ROW_GAP / 2;
  return `M ${sx} ${sy} C ${sx + 60} ${below}, ${tx - 60} ${below}, ${tx} ${ty}`;
}

/** Line width grows with the call rate on a log scale: 1.5 px for a trickle, 5 px for the busiest. */
export function edgeWidth(edge: DependencyEdge, busiest: number): number {
  if (busiest <= 0 || edge.callsPerMinute <= 0) return 1.5;
  return 1.5 + 3.5 * (Math.log1p(edge.callsPerMinute) / Math.log1p(busiest));
}

/** Errors worth flagging on the map: at least 5% of at least 5 calls. */
export function isFailing(edge: DependencyEdge): boolean {
  return edge.calls >= 5 && (edge.errorRate ?? 0) >= 0.05;
}
