import { useCallback, useRef, useState } from 'react';
import { config as configApi } from '../api.js';
import { useNotify } from '../notify/useNotify.js';
import { isDefiniteNo } from '../notify/describeError.js';

/**
 * Changes are held as a draft of the whole configuration until saved, so that switching a service on and
 * making its choices go to the server together, and nothing the server sent is dropped. A save that fails
 * leaves the draft as typed.
 *
 * Held for the whole signed-in session: one save at a time, whatever screen is showing. `stamp()` returns a
 * test of whether anything has been saved since, so that an older read is never put over a newer answer.
 */
export function useSaveSettings({ config, draft, setDraft, onSaved }) {
  const notify = useNotify();
  const [fields, setFields] = useState({});
  const [saving, setSaving] = useState(false);
  const inFlight = useRef(false);
  const saves = useRef(0);

  const stamp = useCallback(() => {
    const at = saves.current;
    const busy = inFlight.current;
    return () => !busy && !inFlight.current && saves.current === at;
  }, []);

  const change = (patch) => setDraft(previous => ({ ...(previous ?? config), ...patch }));

  const discard = () => {
    setFields({});
    setDraft(null);
  };

  const save = async () => {
    if (inFlight.current) return;
    const sent = draft;
    inFlight.current = true;
    saves.current += 1;
    setFields({});
    setSaving(true);
    try {
      // The answer is what the server now holds, with its own names.
      onSaved(await configApi.update(sent));
      // Anything changed while the save was on its way is still unsaved.
      setDraft(current => (current === sent ? null : current));
    } catch (error) {
      setFields(error.fields ?? {});
      notify.actionFailed("Couldn't save your settings", error, {
        consequence: isDefiniteNo(error)
          ? 'Nothing was saved. Alarms and Sleep keep using the previous settings.'
          : 'It is not known whether they were saved. Save them again to be sure.',
      });
    } finally {
      inFlight.current = false;
      setSaving(false);
    }
  };

  return { fields, saving, change, discard, save, stamp };
}
