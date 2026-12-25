import { createContext } from 'react';

/** Set by an open modal dialog to its own element, so that notices are shown above it and can be used. */
export const ToastHostContext = createContext(() => {});
