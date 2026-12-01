import { createContext, useCallback, useContext, useEffect, useMemo, useRef, useState, type ReactNode } from 'react';
import { useQueryClient } from '@tanstack/react-query';
import { logout as apiLogout, onSessionChanged, refreshSession, setSession, type SessionUser } from '../api/client';
import { authApi } from '../api/endpoints';
import { openSessionChannel, type SessionChannel } from '../lib/sessionChannel';

type Status = 'restoring' | 'signedIn' | 'signedOut' | 'offline';

interface AuthState {
  status: Status;
  user: SessionUser | null;
  signIn: (email: string, password: string) => Promise<void>;
  signOut: () => Promise<void>;
  /** After a password change or "sign out everywhere": forget the session locally. */
  endSession: () => void;
  updateUser: (user: Partial<SessionUser>) => void;
  retryRestore: () => void;
}

const AuthContext = createContext<AuthState | null>(null);

export function AuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient();
  const [status, setStatus] = useState<Status>('restoring');
  const [user, setUser] = useState<SessionUser | null>(null);
  const statusRef = useRef<Status>('restoring');
  useEffect(() => {
    statusRef.current = status;
  }, [status]);
  const channel = useRef<SessionChannel | null>(null);
  /** Whose data the query cache holds. */
  const userId = useRef<string | null>(null);

  const restore = useCallback(() => {
    setStatus('restoring');
    refreshSession()
      .then((session) => {
        setUser(session?.user ?? null);
        setStatus(session ? 'signedIn' : 'signedOut');
      })
      .catch(() => setStatus('offline'));
  }, []);

  /** Forget the session in this tab only. */
  const forget = useCallback(() => {
    setSession(null);
    userId.current = null;
    setUser(null);
    setStatus('signedOut');
    queryClient.clear();
  }, [queryClient]);

  useEffect(() => {
    // A refresh triggered by any API call keeps this state in step (e.g. session revoked elsewhere).
    onSessionChanged((session) => {
      // No session, or a different person signed in on this browser: drop the cached data.
      if (!session || (userId.current !== null && session.user.id !== userId.current)) queryClient.clear();
      userId.current = session?.user.id ?? null;
      setUser(session?.user ?? null);
      setStatus(session ? 'signedIn' : 'signedOut');
    });
    restore();
  }, [queryClient, restore]);

  useEffect(() => {
    // Signing out in one tab signs out every tab, so no tab keeps showing data on a shared screen.
    // Signing in in one tab lets the others pick up the session from the shared cookie.
    channel.current = openSessionChannel((message) => {
      if (message === 'signedOut') {
        forget();
      } else if (statusRef.current === 'signedOut') {
        restore();
      } else if (statusRef.current === 'signedIn') {
        // It may be someone else: check now rather than at the next token refresh.
        refreshSession().catch(() => undefined);
      }
    });
    return () => channel.current?.close();
  }, [forget, restore]);

  const signIn = useCallback(
    async (email: string, password: string) => {
      const session = await authApi.login(email, password);
      queryClient.clear();
      setSession(session);
      userId.current = session.user.id;
      setUser(session.user);
      setStatus('signedIn');
      channel.current?.post('signedIn');
    },
    [queryClient],
  );

  const endSession = useCallback(() => {
    forget();
    channel.current?.post('signedOut');
  }, [forget]);

  const signOut = useCallback(async () => {
    try {
      await apiLogout();
    } finally {
      endSession();
    }
  }, [endSession]);

  const updateUser = useCallback((changes: Partial<SessionUser>) => {
    setUser((current) => (current ? { ...current, ...changes } : current));
  }, []);

  const value = useMemo(
    () => ({ status, user, signIn, signOut, endSession, updateUser, retryRestore: restore }),
    [status, user, signIn, signOut, endSession, updateUser, restore],
  );
  return <AuthContext.Provider value={value}>{children}</AuthContext.Provider>;
}

export function useAuth(): AuthState {
  const value = useContext(AuthContext);
  if (!value) throw new Error('useAuth must be used inside AuthProvider');
  return value;
}
