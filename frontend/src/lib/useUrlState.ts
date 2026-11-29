import { useCallback } from 'react';
import { useSearchParams } from 'react-router-dom';

/** A filter value kept in the address bar, so filtered views can be shared as links. */
export function useUrlState(key: string, fallback = ''): [string, (value: string) => void] {
  const [params, setParams] = useSearchParams();
  const value = params.get(key) ?? fallback;
  const set = useCallback(
    (next: string) => {
      setParams(
        (current) => {
          const p = new URLSearchParams(current);
          if (next === '' || next === fallback) p.delete(key);
          else p.set(key, next);
          return p;
        },
        { replace: true },
      );
    },
    [key, fallback, setParams],
  );
  return [value, set];
}
