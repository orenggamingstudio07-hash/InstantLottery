import { Trophy, X } from 'lucide-react';
import NumberBall from './NumberBall';
import CopyButton from './CopyButton';

export default function ResultModal({ resultEvent, onClose }) {
  if (!resultEvent) return null;

  const won = Boolean(resultEvent.won);

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-sm">
      <div className="w-full max-w-xs rounded-2xl bg-white border border-orange-200 p-6 text-center shadow-2xl relative">
        <button
          type="button"
          onClick={onClose}
          className="absolute top-3 right-3 text-slate-400 hover:text-slate-700"
          aria-label="Close result"
        >
          <X className="w-5 h-5" />
        </button>

        {won && (
          <div className="flex justify-center mb-3">
            <div className="w-14 h-14 rounded-full bg-amber-100 border border-amber-300 flex items-center justify-center">
              <Trophy className="w-8 h-8 text-amber-500" />
            </div>
          </div>
        )}

        <h3 className={`text-xl font-extrabold mb-1 ${won ? 'text-emerald-600' : 'text-slate-800'}`}>
          {won ? 'You Won!' : 'Better Luck Next Time'}
        </h3>
        <div className="inline-flex items-center justify-center gap-1 text-xs text-slate-500 mb-4">
          <span>Round ID</span>
          <span className="font-mono font-semibold text-slate-700">{resultEvent.periodNumber}</span>
          <CopyButton
            value={resultEvent.periodNumber}
            label="Round ID"
            className="text-slate-400 hover:text-slate-700 hover:bg-slate-100"
            iconClassName="w-3 h-3"
          />
        </div>

        <div className="flex justify-center mb-4">
          <NumberBall number={resultEvent.resultNumber} size="lg" />
        </div>

        {won && (
          <div className="mb-4 rounded-xl bg-emerald-50 border border-emerald-200 py-2 px-3">
            <div className="text-xs text-emerald-700">Total Payout</div>
            <div className="text-xl font-extrabold text-emerald-600">
              +{Number(resultEvent.totalWinMinor || 0).toLocaleString()} Credits
            </div>
          </div>
        )}

        <button
          type="button"
          onClick={onClose}
          className="w-full py-2.5 rounded-full bg-gradient-to-r from-orange-600 to-amber-500 hover:from-orange-500 hover:to-amber-400 font-semibold text-white text-sm transition shadow"
        >
          Continue Playing
        </button>
      </div>
    </div>
  );
}
