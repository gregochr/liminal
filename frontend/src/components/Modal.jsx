import { useContext, useEffect, useRef } from 'react';
import { ToastHostContext } from '../notify/ToastHostContext.js';

/**
 * The bottom sheet every picker and form uses: a modal dialog, so that the page behind is inert. It takes
 * focus and gives it back. Notices are shown inside it while it is open, or they would be behind it.
 */
export default function Modal({ title, onClose, children }) {
  const dialog = useRef(null);
  const setToastHost = useContext(ToastHostContext);

  useEffect(() => {
    const node = dialog.current;
    const opener = document.activeElement;
    node.showModal();
    node.focus();
    setToastHost(node);
    return () => {
      setToastHost(null);
      node.close();
      opener?.focus?.();
    };
  }, [setToastHost]);

  // Escape. The state above decides whether the dialog is there, so the browser is not let close it itself.
  const cancel = (event) => {
    event.preventDefault();
    onClose();
  };
  // Some browsers close it regardless on a second Escape.
  const closed = (event) => {
    if (!event.currentTarget.open) onClose();
  };

  return (
    <dialog className="modal-overlay" aria-label={title} tabIndex={-1} ref={dialog} onCancel={cancel} onClose={closed}>
      <button type="button" className="modal-backdrop" tabIndex={-1} aria-hidden="true" onClick={onClose} />
      <div className="modal">
        <div className="modal-handle" />
        <div className="modal-title">{title}</div>
        {children}
      </div>
    </dialog>
  );
}
