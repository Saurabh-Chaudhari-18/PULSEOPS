import { describe, expect, it } from 'vitest';
import { openSessionChannel, type SessionMessage } from './sessionChannel';

/** Two "tabs" on one in-memory bus, the way BroadcastChannel delivers to every other listener. */
function bus() {
  const members: { onmessage: ((e: MessageEvent) => void) | null; closed: boolean }[] = [];
  return (name: string) => {
    expect(name).toBe('pulseops-session');
    const self = {
      onmessage: null as ((e: MessageEvent) => void) | null,
      closed: false,
      postMessage(data: unknown) {
        for (const other of members) {
          if (other !== self && !other.closed) other.onmessage?.({ data } as MessageEvent);
        }
      },
      close() {
        self.closed = true;
      },
    };
    members.push(self);
    return self as unknown as BroadcastChannel;
  };
}

describe('openSessionChannel', () => {
  it('tells the other tabs, not the sender', () => {
    const create = bus();
    const a: SessionMessage[] = [];
    const b: SessionMessage[] = [];
    const tabA = openSessionChannel((m) => a.push(m), create);
    openSessionChannel((m) => b.push(m), create);
    tabA.post('signedOut');
    expect(a).toEqual([]);
    expect(b).toEqual(['signedOut']);
  });

  it('ignores anything that is not a session message', () => {
    const create = bus();
    const received: SessionMessage[] = [];
    openSessionChannel((m) => received.push(m), create);
    const other = create('pulseops-session');
    other.postMessage({ accessToken: 'x' });
    other.postMessage('signedIn');
    expect(received).toEqual(['signedIn']);
  });

  it('works without BroadcastChannel', () => {
    const channel = openSessionChannel(
      () => {},
      () => null,
    );
    expect(() => channel.post('signedOut')).not.toThrow();
    expect(() => channel.close()).not.toThrow();
  });
});
