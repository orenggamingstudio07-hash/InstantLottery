import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft, Flag } from 'lucide-react';
import AdminLayout from '../../admin/AdminLayout';
import { adminApi } from '../../admin/adminApi';
import { ErrorState, LoadingState, StatusBadge, formatCredits, formatDateTime } from '../../admin/AdminComponents';

export default function AdminBetDetailPage() {
  const { betId } = useParams();
  const [bet, setBet] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [reason, setReason] = useState('');
  const [note, setNote] = useState('');
  const [saving, setSaving] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const res = await adminApi.getBetDetail(betId);
      setBet(res);
      setNote(res.supportNote || '');
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load bet details.');
    } finally {
      setLoading(false);
    }
  }, [betId]);

  useEffect(() => {
    load();
  }, [load]);

  const handleSave = async (e) => {
    e.preventDefault();
    setSaving(true);
    try {
      const updated = await adminApi.flagBet(betId, { reason, note });
      setBet(updated);
      setReason('');
    } finally {
      setSaving(false);
    }
  };

  return (
    <AdminLayout
      title="Bet Details"
      subtitle={`Bet ID: ${bet?.betNumber || betId}`}
      actions={
        <Link to="/admin/bets" className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg border border-slate-200 text-xs font-semibold text-slate-700 hover:bg-slate-50">
          <ArrowLeft className="w-3.5 h-3.5" /> Back to Bets
        </Link>
      }
    >
      {loading && <LoadingState />}
      {error && <ErrorState message={error} onRetry={load} />}

      {!loading && !error && bet && (
        <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
          <div className="bg-white rounded-[12px] p-5 shadow-sm border border-slate-100 space-y-3 text-sm">
            <div className="flex items-center justify-between">
              <h3 className="font-bold text-[#161B4D]">Bet & Wallet Snapshot</h3>
              <StatusBadge value={bet.status} />
            </div>
            <div className="grid grid-cols-2 gap-3 text-xs">
              <div><span className="text-slate-500">Player:</span> <strong>{bet.username}</strong></div>
              <div><span className="text-slate-500">Round ID:</span> <strong className="font-mono">{bet.periodNumber}</strong></div>
              <div><span className="text-slate-500">Selection:</span> <strong>{bet.selectionType} {bet.selectedNumber ?? ''}</strong></div>
              <div><span className="text-slate-500">Round Status:</span> <StatusBadge value={bet.roundStatus || 'PENDING'} /></div>
              <div><span className="text-slate-500">Result Number:</span> <strong>{bet.resultNumber ?? 'Pending'}</strong></div>
              <div><span className="text-slate-500">Stake:</span> <strong>{formatCredits(bet.stakeMinor)}</strong></div>
              <div><span className="text-slate-500">Payout:</span> <strong>{formatCredits(bet.payoutMinor)}</strong></div>
              <div>
                <span className="text-slate-500">Win / Loss:</span>{' '}
                {bet.status === 'WON' ? (
                  <strong className="text-[#16A34A]">
                    +{formatCredits(bet.payoutMinor)} (Net +{formatCredits(bet.netProfitMinor ?? (bet.payoutMinor - bet.stakeMinor))})
                  </strong>
                ) : bet.status === 'LOST' ? (
                  <strong className="text-[#DC2626]">-{formatCredits(bet.stakeMinor)}</strong>
                ) : bet.status === 'REFUNDED' ? (
                  <strong className="text-amber-600">Refunded {formatCredits(bet.stakeMinor)}</strong>
                ) : (
                  <strong className="text-slate-400">Pending</strong>
                )}
              </div>
              <div><span className="text-slate-500">Settled At:</span> <strong>{bet.settledAt ? formatDateTime(bet.settledAt) : 'Pending'}</strong></div>
              <div><span className="text-slate-500">Balance Before:</span> <strong>{formatCredits(bet.walletBalanceBeforeMinor)}</strong></div>
              <div><span className="text-slate-500">Balance After:</span> <strong>{formatCredits(bet.walletBalanceAfterMinor)}</strong></div>
              <div><span className="text-slate-500">IP Address:</span> <strong className="font-mono">{bet.ipAddress || '—'}</strong></div>
              <div><span className="text-slate-500">Placed At:</span> <strong>{formatDateTime(bet.createdAt)}</strong></div>
            </div>
          </div>

          <form onSubmit={handleSave} className="bg-white rounded-[12px] p-5 shadow-sm border border-slate-100 space-y-4">
            <h3 className="text-sm font-bold text-[#161B4D] flex items-center gap-2">
              <Flag className="w-4 h-4 text-[#F58220]" /> Risk Flag & Support Note
            </h3>
            <div>
              <label className="block text-xs font-semibold text-slate-600 mb-1">Risk Flag Reason (optional)</label>
              <input
                type="text"
                value={reason}
                onChange={(e) => setReason(e.target.value)}
                placeholder={bet.riskFlagged ? `Already flagged: ${bet.riskReason}` : 'Enter risk reason to flag bet...'}
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-xs"
              />
            </div>
            <div>
              <label className="block text-xs font-semibold text-slate-600 mb-1">Support Note</label>
              <textarea
                rows={3}
                value={note}
                onChange={(e) => setNote(e.target.value)}
                placeholder="Add internal support note..."
                className="w-full rounded-lg border border-slate-300 px-3 py-2 text-xs"
              />
            </div>
            <button
              type="submit"
              disabled={saving}
              className="px-4 py-2 rounded-lg bg-[#F58220] text-white text-xs font-semibold hover:bg-[#e07316] disabled:opacity-50"
            >
              {saving ? 'Saving...' : 'Save Flag / Note'}
            </button>
          </form>
        </div>
      )}
    </AdminLayout>
  );
}
