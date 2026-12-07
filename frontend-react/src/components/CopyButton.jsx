import { useState } from 'react';
import { Check, Copy } from 'lucide-react';
import { useToastStore } from '../store/toastStore';

export default function CopyButton({ value, label = 'ID', className = '', iconClassName = 'w-3.5 h-3.5' }) {
  const [copied, setCopied] = useState(false);
  const addToast = useToastStore((s) => s.addToast);

  if (!value) return null;

  const handleCopy = async (e) => {
    e.stopPropagation();
    try {
      if (navigator.clipboard?.writeText) {
        await navigator.clipboard.writeText(String(value));
      } else {
        const el = document.createElement('textarea');
        el.value = String(value);
        el.setAttribute('readonly', '');
        el.style.position = 'absolute';
        el.style.left = '-9999px';
        document.body.appendChild(el);
        el.select();
        document.execCommand('copy');
        document.body.removeChild(el);
      }
      setCopied(true);
      addToast(`${label} copied`, 'success');
      setTimeout(() => setCopied(false), 1500);
    } catch {
      addToast(`Failed to copy ${label}`, 'error');
    }
  };

  return (
    <button
      type="button"
      onClick={handleCopy}
      aria-label={`Copy ${label} ${value}`}
      title={`Copy ${label}`}
      className={`inline-flex items-center justify-center rounded p-0.5 transition-colors ${className}`}
    >
      {copied ? <Check className={iconClassName} /> : <Copy className={iconClassName} />}
    </button>
  );
}
