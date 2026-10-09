import { createContext } from 'react';

// Kept apart from NotifyProvider.jsx: react-refresh requires a component file to export
// only components, and the hook and context are not components.
export const NotifyContext = createContext(null);
