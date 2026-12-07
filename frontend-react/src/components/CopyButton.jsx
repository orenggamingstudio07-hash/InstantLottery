import { useState } from 'react';
import { Check, Copy } from 'lucide-react';
import { useToastStore } from '../store/toastStore';

function fallbackCopy(text) {
  const el = document.createElement('textarea');
  el.value = text;
  el.setAttribute('readonly', '');
  el.style.position = 'fixed';
  el.style.top = '0';
  el.style.left = '0';
  el.style.width = '1px';
  el.style.height = '1px';
  el.style.opacity = '0';
  document.body.appendChild(el);
  el.focus({ preventScroll: true });
  el.select();
  el.setSelectionRange(0, text.length);
  const ok = document.execCommand('copy');
  document.body.removeChild(el);
  return ok;
}

export default function CopyButton({ value, label = 'ID', className = '', iconClassName = 'w-3.5 h-3.5' }) {
  const [copied, setCopied] = useState(false);
  const addToast = useToastStore((s) => s.addToast);

  if (!value) return null;

  const handleCopy = async (e) => {
    e.preventDefault();
    e.stopPropagation();
    const text = String(value);
    let ok = false;

    if (navigator.clipboard?.writeText) {
      try {
        await navigator.clipboard.writeText(text);
        ok = true;
      } catch {
        ok = false;
      }
    }

    if (!ok) {
      try {
        ok = fallbackCopy(text);
      } catch {
        ok = false;
      }
    }

    if (ok) {
      setCopied(true);
      addToast(`${label} copied: ${text}`, 'success');
      setTimeout(() => setCopied(false), 1500);
    } else {
      addToast(`Failed to copy ${label}`, 'error');
    }
  };

  return (
    <button
      type="button"
      onClick={handleCopy}
      aria-label={`Copy ${label} ${value}`}
      title={`Copy ${label}`}
      className={`inline-flex items-center justify-center rounded p-1 cursor-pointer relative z-10 transition-colors ${className}`}
    >
      {copied ? <Check className={iconClassName} /> : <Copy className={iconClassName} />}
    </button>
  );
}
