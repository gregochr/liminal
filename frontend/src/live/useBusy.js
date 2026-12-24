import { useState } from 'react';

/** Which actions are on their way, so that each button is disabled only for its own request. */
export function useBusy() {
  const [busy, setBusy] = useState(() => new Set());

  const run = async (key, action) => {
    setBusy(prev => new Set(prev).add(key));
    try {
      await action();
    } finally {
      setBusy(prev => {
        const next = new Set(prev);
        next.delete(key);
        return next;
      });
    }
  };

  return { busy, run };
}
