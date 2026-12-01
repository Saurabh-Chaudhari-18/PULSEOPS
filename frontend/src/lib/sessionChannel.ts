/**
 * Keeps every open tab of PulseOps in step with sign-in and sign-out.
 *
 * Without this, signing out in one tab left other tabs showing the organization's data, with a
 * working access token, for up to 15 minutes. Messages carry no data: only what happened.
 */
export type SessionMessage = 'signedOut' | 'signedIn';

export interface SessionChannel {
  post: (message: SessionMessage) => void;
  close: () => void;
}

const NAME = 'pulseops-session';

export function openSessionChannel(
  onMessage: (message: SessionMessage) => void,
  create: (name: string) => BroadcastChannel | null = (name) =>
    typeof BroadcastChannel === 'undefined' ? null : new BroadcastChannel(name),
): SessionChannel {
  let channel: BroadcastChannel | null = null;
  try {
    channel = create(NAME);
  } catch {
    channel = null; // some embedded browsers refuse; tabs then catch up on their next request
  }
  if (channel) {
    channel.onmessage = (event: MessageEvent) => {
      if (event.data === 'signedOut' || event.data === 'signedIn') onMessage(event.data);
    };
  }
  return {
    post: (message) => {
      try {
        channel?.postMessage(message);
      } catch {
        // closed channel: nothing to tell
      }
    },
    close: () => channel?.close(),
  };
}
