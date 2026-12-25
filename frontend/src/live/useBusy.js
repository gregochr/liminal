import { useCallback, useRef, useState } from 'react';

/**
 * Which actions are on their way. A second run of a key that is still on its way is refused. Hold it above
 * the screens, so that leaving one does not forget what it sent.
 */
export function useBusy() {
  const inFlight = useRef(new Set());
  const [busy, setBusy] = useState(() => new Set());

  const isRunning = useCallback((key) => inFlight.current.has(key), []);

  const run = useCallback(async (key, action) => {
    if (inFlight.current.has(key)) return undefined;
    inFlight.current.add(key);
    setBusy(new Set(inFlight.current));
    try {
      return await action();
    } finally {
      inFlight.current.delete(key);
      setBusy(new Set(inFlight.current));
    }
  }, []);

  return { busy, run, isRunning };
}
