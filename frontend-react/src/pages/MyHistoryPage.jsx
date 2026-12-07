import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import apiClient, { extractApiError } from '../api/client';
import { useToastStore } from '../store/toastStore';
import { ArrowLeft, RefreshCw } from 'lucide-react';
import CopyButton from '../components/CopyButton';
import { formatBetId } from '../utils/formatBetId';

export default function MyHistoryPage() {
  const [bets, setBets] = useState([]);
  const [page, setPage] = useState(0);
  const [totalPages, setTotalPages] = useState(1);
  const [loading, setLoading] = useState(true);
  const addToast = useToastStore((s) => s.addToast);

  const loadBets = async (targetPage = page) => {
    setLoading(true);
    try {
      const res = await apiClient.get(`/bets/my-history?page=${targetPage}&size=20`);
      setBets(res.data.content || []);
      setTotalPages(Math.max(1, res.data.totalPages || 1));
    } catch (err) {
      addToast(extractApiError(err).message, 'error');
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadBets(page);
  }, [page]);

  return (
    <div className="min-h-screen py-4 px-3 flex justify-center bg-[#f5f6fa]">
      <div className="w-full max-w-[430px] space-y-4">
        <header className="flex items-center justify-between bg-gradient-to-r from-orange-600 to-amber-500 text-white rounded-2xl px-4 py-3 shadow-md">
          <Link to="/" className="flex items-center gap-1.5 text-xs text-white/95 hover:text-white font-medium">
            <ArrowLeft className="w-4 h-4" />
            <span>Back to Game</span>
          </Link>
          <span className="font-bold text-sm">My Bet History</span>
          <button
            type="button"
            onClick={() => loadBets(page)}
            className="p-1.5 rounded-lg bg-white/20 hover:bg-white/30 text-white"
            aria-label="Refresh history"
          >
            <RefreshCw className="w-4 h-4" />
          </button>
        </header>

        <section className="rounded-2xl bg-white border border-slate-100 p-4 shadow-sm">
          {loading ? (
            <div className="text-center py-8 text-xs text-slate-400">Loading bets...</div>
          ) : bets.length === 0 ? (
            <div className="text-center py-8 text-xs text-slate-400">No bets placed yet.</div>
          ) : (
            <div className="space-y-2.5">
              {bets.map((b) => {
                const statusBadge =
                  b.status === 'WON'
                    ? 'bg-emerald-50 text-emerald-700 border-emerald-200'
                    : b.status === 'LOST'
                      ? 'bg-rose-50 text-rose-700 border-rose-200'
                      : b.status === 'REFUNDED'
                        ? 'bg-amber-50 text-amber-700 border-amber-200'
                        : 'bg-sky-50 text-sky-700 border-sky-200';

                return (
                  <div
                    key={b.betId}
                    className="rounded-xl bg-slate-50 border border-slate-100 p-3 text-xs space-y-1.5"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <span className="font-semibold text-slate-800 inline-flex items-center gap-1 flex-wrap">
                        <span className="text-slate-500 font-normal">Round ID:</span>
                        <span className="font-mono">{b.periodNumber || '—'}</span>
                        <CopyButton
                          value={b.periodNumber}
                          label="Round ID"
                          className="text-slate-400 hover:text-slate-700 hover:bg-slate-200/70"
                          iconClassName="w-3 h-3"
                        />
                        <span>• {b.gameMode}</span>
                      </span>
                      <span className={`px-2 py-0.5 rounded-full border text-[10px] font-bold shrink-0 ${statusBadge}`}>
                        {b.status}
                      </span>
                    </div>
                    <div className="flex items-center gap-1 text-[11px] text-slate-500">
                      <span>Bet ID:</span>
                      <span className="font-mono font-semibold text-slate-700">{formatBetId(b)}</span>
                      <CopyButton
                        value={formatBetId(b)}
                        label="Bet ID"
                        className="text-slate-400 hover:text-slate-700 hover:bg-slate-200/70"
                        iconClassName="w-3 h-3"
                      />
                    </div>
                    <div className="flex items-center justify-between text-slate-600">
                      <span>
                        Pick:{' '}
                        <strong className="text-orange-600">
                          {b.selectionType}
                          {b.selectedNumber !== null ? ` #${b.selectedNumber}` : ''}
                        </strong>{' '}
                        ({b.multiplier}x)
                      </span>
                      <span>
                        Result:{' '}
                        <strong>
                          {b.roundResultNumber !== null && b.roundResultNumber !== undefined
                            ? b.roundResultNumber
                            : '—'}
                        </strong>
                      </span>
                    </div>
                    <div className="flex items-center justify-between text-slate-500">
                      <span className="font-semibold text-indigo-600">
                        Stake: {b.stakeMinor.toLocaleString()}
                      </span>
                      <span className={b.payoutMinor > 0 ? 'text-emerald-600 font-bold' : ''}>
                        Payout: {b.payoutMinor.toLocaleString()}
                      </span>
                    </div>
                  </div>
                );
              })}
            </div>
          )}

          <div className="flex items-center justify-between mt-4 text-xs text-slate-600">
            <button
              type="button"
              disabled={page <= 0}
              onClick={() => setPage((p) => p - 1)}
              className="px-3 py-1.5 rounded-lg bg-slate-100 hover:bg-slate-200 disabled:opacity-40"
            >
              Prev
            </button>
            <span>
              Page {page + 1} / {totalPages}
            </span>
            <button
              type="button"
              disabled={page + 1 >= totalPages}
              onClick={() => setPage((p) => p + 1)}
              className="px-3 py-1.5 rounded-lg bg-slate-100 hover:bg-slate-200 disabled:opacity-40"
            >
              Next
            </button>
          </div>
        </section>
      </div>
    </div>
  );
}
