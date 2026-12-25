import { useEffect, useRef } from 'react';

const RETRY_MS = 30000;

/**
 * Reads the catalogue again when a service that was away is back: as soon as its "unreachable" banner goes,
 * and every 30 seconds while the catalogue itself says it is unavailable.
 */
export function useCatalogueRecovery(catalogue, banners, reload) {
  const unavailable = Boolean(catalogue) && !(catalogue.sonos.available && catalogue.hue.available);
  useEffect(() => {
    if (!unavailable) return undefined;
    const timer = setInterval(reload, RETRY_MS);
    return () => clearInterval(timer);
  }, [unavailable, reload]);

  const unreachable = banners.map(banner => banner.kind).filter(kind => kind.endsWith('_UNREACHABLE')).join(',');
  const before = useRef(unreachable);
  useEffect(() => {
    const gone = before.current.split(',').some(kind => kind && !unreachable.split(',').includes(kind));
    before.current = unreachable;
    if (gone) reload();
  }, [unreachable, reload]);
}
