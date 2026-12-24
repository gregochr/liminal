import { useEffect, useRef } from 'react';

/** The bottom sheet every picker and form uses: a labelled dialog that takes focus and gives it back. */
export default function Modal({ title, onClose, children }) {
  const panel = useRef(null);

  useEffect(() => {
    const opener = document.activeElement;
    panel.current.focus();
    return () => opener?.focus?.();
  }, []);

  useEffect(() => {
    const closeOnEscape = (event) => {
      if (event.key === 'Escape') onClose();
    };
    document.addEventListener('keydown', closeOnEscape);
    return () => document.removeEventListener('keydown', closeOnEscape);
  }, [onClose]);

  return (
    <div className="modal-overlay">
      <button type="button" className="modal-backdrop" tabIndex={-1} aria-hidden="true" onClick={onClose} />
      <dialog open className="modal" aria-modal="true" aria-label={title} tabIndex={-1} ref={panel}>
        <div className="modal-handle" />
        <div className="modal-title">{title}</div>
        {children}
      </dialog>
    </div>
  );
}
