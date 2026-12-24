import { useState } from 'react';
import { config as configApi } from '../api.js';
import { useNotify } from '../notify/useNotify.js';

/**
 * Changes are held as a draft of the whole configuration until saved, so that switching a service on and
 * making its choices go to the server together, and nothing the server sent is dropped. A save that fails
 * leaves the draft as typed.
 */
export function useSaveSettings({ config, draft, setDraft, onSaved }) {
  const notify = useNotify();
  const [fields, setFields] = useState({});
  const [saving, setSaving] = useState(false);

  const change = (patch) => setDraft(previous => ({ ...(previous ?? config), ...patch }));

  const discard = () => {
    setFields({});
    setDraft(null);
  };

  const save = async () => {
    const sent = draft;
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
        consequence: 'Nothing was saved. Alarms and Sleep keep using the previous settings.',
      });
    } finally {
      setSaving(false);
    }
  };

  return { fields, saving, change, discard, save };
}
