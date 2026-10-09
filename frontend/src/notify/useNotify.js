import { useContext } from 'react';
import { NotifyContext } from './NotifyContext.js';

/**
 * The one way a screen tells the user something went wrong.
 *
 *   const notify = useNotify();
 *
 *   // The user did something and it did not work. Red, stays until dismissed, announced
 *   // to screen readers immediately. For a user who tapped and walked away, this is the
 *   // message they come back to.
 *   notify.actionFailed("Couldn't start Sleep", error, { consequence: 'The fade has not started.' });
 *
 *   // Something we do on their behalf (a refresh, a list load) failed. Quiet, amber,
 *   // clears itself, never blocks anything.
 *   notify.backgroundFailed("Couldn't load speakers", error);
 *
 * Options (both failure methods):
 *   consequence  one line saying what state the user is now in ("Your alarm was not saved.")
 *   detail       overrides the text derived from `error`, for failures we can explain better
 *                than the server did
 *   key          failures sharing a key replace each other instead of stacking
 *   onRetry      adds a "Try again" button (loads only; re-tapping the button is the retry
 *                for an action)
 *   persist      background only: keep it until dismissed
 *
 *   // The cause went away (the stream reconnected): take its warning down by key.
 *   notify.clear('sse-ticket');
 *
 * Both methods also console.error the original error, so DevTools still gets the stack.
 */
export function useNotify() {
  const notify = useContext(NotifyContext);
  if (!notify) {
    // Failing loudly is the point. A screen that silently no-ops here is the exact defect
    // this module exists to remove.
    throw new Error('useNotify must be used inside <NotifyProvider>');
  }
  return notify;
}
