import { describe, expect, it } from 'vitest';
import type { DependencyEdge, DependencyNode } from '../api/types';
import { edgePath, edgeWidth, isFailing, layoutDependencies, NODE_WIDTH } from './dependencyLayout';

const node = (id: string, type: DependencyNode['type'] = 'SERVICE'): DependencyNode => ({
  id,
  type,
  name: id.split(':')[1],
  serviceId: null,
  projectId: null,
  detail: null,
});
const edge = (source: string, target: string, callsPerMinute = 10, errorRate = 0, calls = 100): DependencyEdge => ({
  source,
  target,
  calls,
  callsPerMinute,
  errors: Math.round(calls * errorRate),
  errorRate,
  p95Ms: 10,
  avgMs: 5,
});

describe('layoutDependencies', () => {
  it('puts callers left of callees and other systems in a last column', () => {
    const layout = layoutDependencies({
      nodes: [node('service:gateway'), node('service:orders'), node('service:stock'), node('database:pg', 'DATABASE')],
      edges: [
        edge('service:gateway', 'service:orders'),
        edge('service:orders', 'service:stock'),
        edge('service:orders', 'database:pg'),
      ],
    });
    const column = (id: string) => layout.byId.get(id)?.column;
    expect(column('service:gateway')).toBe(0);
    expect(column('service:orders')).toBe(1);
    expect(column('service:stock')).toBe(2);
    expect(column('database:pg')).toBe(3);
    expect(layout.width).toBe(16 * 2 + 4 * NODE_WIDTH + 3 * 96);
  });

  it('survives cycles without running away', () => {
    const layout = layoutDependencies({
      nodes: [node('service:a'), node('service:b')],
      edges: [edge('service:a', 'service:b'), edge('service:b', 'service:a')],
    });
    expect(Math.max(...layout.nodes.map((n) => n.column))).toBeLessThanOrEqual(1);
  });

  it('handles an empty map', () => {
    const layout = layoutDependencies({ nodes: [], edges: [] });
    expect(layout.width).toBe(0);
    expect(layout.height).toBe(0);
  });
});

describe('edges', () => {
  it('scales width by call rate and flags real failure rates only', () => {
    expect(edgeWidth(edge('a', 'b', 100), 100)).toBeCloseTo(5);
    expect(edgeWidth(edge('a', 'b', 0), 100)).toBe(1.5);
    expect(isFailing(edge('a', 'b', 1, 0.5, 2))).toBe(false);
    expect(isFailing(edge('a', 'b', 1, 0.06, 50))).toBe(true);
  });

  it('draws forward edges left to right and cycles around below', () => {
    const layout = layoutDependencies({
      nodes: [node('service:a'), node('service:b')],
      edges: [edge('service:a', 'service:b')],
    });
    const a = layout.byId.get('service:a')!;
    const b = layout.byId.get('service:b')!;
    expect(edgePath(a, b).startsWith(`M ${a.x + NODE_WIDTH} `)).toBe(true);
    expect(edgePath(b, a)).toContain('C');
  });
});
