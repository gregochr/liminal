import { useCallback, useEffect, useState } from 'react';
import { catalogue as catalogueApi } from '../api.js';
import { useNotify } from '../notify/useNotify.js';

const EMPTY = {
  sonos: { available: false, rooms: [], favourites: [] },
  hue: { available: false, rooms: [], zones: [] },
};

/**
 * The rooms, favourites and lights on offer. `catalogue` is null while it is first read; if it cannot be
 * read, both services count as unavailable. `reload` reads it again.
 */
export function useCatalogue() {
  const [catalogue, setCatalogue] = useState(null);
  const [attempt, setAttempt] = useState(0);
  const notify = useNotify();

  useEffect(() => {
    let cancelled = false;
    catalogueApi.get()
      .then((data) => {
        if (!cancelled) setCatalogue(data);
      })
      .catch((error) => {
        if (cancelled) return;
        setCatalogue(EMPTY);
        notify.backgroundFailed("Couldn't load your speakers and lights", error, { key: 'load-catalogue' });
      });
    return () => { cancelled = true; };
  }, [attempt, notify]);

  const reload = useCallback(() => setAttempt(n => n + 1), []);
  return { catalogue, reload };
}
