import { useLayoutEffect, useRef } from 'react';
import './PartnerLeadDialog.css';

export function PartnerLeadDialog({ labelledBy, busy = false, initialFocusRef, returnFocusRef, fallbackFocusRef, onClose, children, className = '' }) {
  const dialogRef = useRef(null);
  useLayoutEffect(() => {
    const dialog = dialogRef.current;
    const trigger = returnFocusRef?.current ?? document.activeElement;
    dialog.showModal();
    (initialFocusRef?.current ?? dialog.querySelector('button:not(:disabled)') ?? dialog).focus();
    return () => {
      dialog.close();
      const available = element => element?.isConnected && !element.matches(':disabled,[inert]') && !element.closest('[inert]') && element.getClientRects().length > 0;
      const target = available(trigger) ? trigger : fallbackFocusRef?.current;
      target?.focus({ preventScroll: true });
    };
  }, []);
  const dismiss = () => { if (!busy) onClose(); };
  return <dialog ref={dialogRef} className={`plb-dialog ${className}`} aria-labelledby={labelledBy} aria-modal="true" aria-busy={busy} tabIndex={-1}
    onKeyDown={event => {
      if (event.key !== 'Tab') return;
      const controls = [...event.currentTarget.querySelectorAll('button,input,select,textarea,a[href],[tabindex]')]
        .filter(element => !element.matches(':disabled,[tabindex="-1"],[type="hidden"]') && element.getClientRects().length > 0);
      event.preventDefault();
      if (!controls.length) { event.currentTarget.focus(); return; }
      // WebKit can skip buttons in native Tab traversal on macOS. Cycle the
      // dialog's controls explicitly so both directions stay in the modal.
      const current = controls.indexOf(document.activeElement);
      const next = current < 0 ? (event.shiftKey ? controls.length - 1 : 0)
        : (current + (event.shiftKey ? -1 : 1) + controls.length) % controls.length;
      controls[next].focus();
    }}
    onCancel={event => { event.preventDefault(); dismiss(); }}
    onClick={event => {
      if (event.target !== event.currentTarget) return;
      const rect = event.currentTarget.getBoundingClientRect();
      if (event.clientX < rect.left || event.clientX > rect.right || event.clientY < rect.top || event.clientY > rect.bottom) dismiss();
    }}>
    {children}
  </dialog>;
}
