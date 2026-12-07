import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { ArrowLeft, Download, Flag, ShieldCheck } from 'lucide-react';
import { Bar, BarChart, CartesianGrid, ResponsiveContainer, Tooltip, XAxis, YAxis } from 'recharts';
import AdminLayout from '../../admin/AdminLayout';
import { adminApi, triggerBlobDownload } from '../../admin/adminApi';
import {
  ConfirmModal,
  DataTable,
  ErrorState,
  LoadingState,
  StatCard,
  StatusBadge,
  formatCredits,
  formatDateTime,
} from '../../admin/AdminComponents';

export default function AdminRoundDetailPage() {
  const { roundId } = useParams();
  const [detail, setDetail] = useState(null);
  const [bets, setBets] = useState(null);
  const [page, setPage] = useState(0);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [reviewOpen, setReviewOpen] = useState(false);

  const load = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const [d, b] = await Promise.all([
        adminApi.getRoundDetail(roundId),
        adminApi.getRoundBets(roundId, { page, size: 20 }),
      ]);
      setDetail(d);
      setBets(b);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load round details.');
    } finally {
      setLoading(false);
    }
  }, [roundId, page]);

  useEffect(() => {
    load();
  }, [load]);

  const handleMarkReview = async (reason) => {
    await adminApi.markRoundForReview(roundId, reason);
    setReviewOpen(false);
    load();
  };

  const handleExport = async () => {
    const blob = await adminApi.exportRoundCsv(roundId);
    triggerBlobDownload(blob, `round-${detail?.periodNumber || roundId}.csv`);
  };

  const distChart = detail?.selectionDistribution
    ? Object.entries(detail.selectionDistribution).map(([type, stake]) => ({ type, stake }))
    : [];

  return (
    <AdminLayout
      title={`Round ${detail?.periodNumber || ''}`}
      subtitle="Provably fair seed verification, round bets & audit trail"
      actions={
        <div className="flex items-center gap-2">
          <Link to="/admin/rounds" className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg border border-slate-200 text-xs font-semibold text-slate-700 hover:bg-slate-50">
            <ArrowLeft className="w-3.5 h-3.5" /> Back
          </Link>
          <button onClick={handleExport} className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-[#161B4D] text-white text-xs font-semibold">
            <Download className="w-3.5 h-3.5" /> Export CSV
          </button>
          <button onClick={() => setReviewOpen(true)} className="inline-flex items-center gap-1 px-3 py-1.5 rounded-lg bg-[#F58220] text-white text-xs font-semibold">
            <Flag className="w-3.5 h-3.5" /> Mark for Review
          </button>
        </div>
      }
    >
      {loading && <LoadingState />}
      {error && <ErrorState message={error} onRetry={load} />}

      {!loading && !error && detail && (
        <>
          <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-5 gap-4">
            <StatCard title="Result Number" value={detail.resultNumber ?? 'Pending'} subtitle={(detail.resultColors || []).join(', ')} accent="orange" />
            <StatCard title="Total Players" value={detail.totalPlayers} accent="navy" />
            <StatCard title="Total Stake" value={formatCredits(detail.totalStakeMinor)} accent="gold" />
            <StatCard title="Total Payouts" value={formatCredits(detail.totalPayoutMinor)} accent="red" />
            <StatCard title="Net Revenue" value={formatCredits(detail.netRevenueMinor)} accent="green" />
          </div>

          <div className="grid grid-cols-1 lg:grid-cols-2 gap-5">
            <div className="bg-white rounded-[12px] p-5 shadow-sm border border-slate-100 space-y-3 text-sm">
              <div className="flex items-center justify-between">
                <h3 className="font-bold text-[#161B4D] flex items-center gap-2">
                  <ShieldCheck className="w-4 h-4 text-[#16A34A]" /> Fairness Verification
                </h3>
                <StatusBadge value={detail.verified ? 'TRUE' : detail.status} />
              </div>
              <div className="space-y-2 text-xs">
                <div>
                  <p className="text-slate-500 font-semibold">Server Seed Hash</p>
                  <p className="font-mono break-all bg-slate-50 p-2 rounded-lg mt-0.5">{detail.serverSeedHash || '—'}</p>
                </div>
                <div>
                  <p className="text-slate-500 font-semibold">Revealed Server Seed</p>
                  <p className="font-mono break-all bg-slate-50 p-2 rounded-lg mt-0.5">{detail.revealedServerSeed || 'Hidden until settlement'}</p>
                </div>
                <div className="grid grid-cols-2 gap-2 pt-1">
                  <div><span className="text-slate-500">Opens:</span> {formatDateTime(detail.opensAt)}</div>
                  <div><span className="text-slate-500">Settled:</span> {formatDateTime(detail.settledAt)}</div>
                </div>
              </div>
            </div>

            <div className="bg-white rounded-[12px] p-5 shadow-sm border border-slate-100">
              <h3 className="text-sm font-bold text-[#161B4D] mb-3">Stake Distribution by Selection</h3>
              <div className="h-52">
                <ResponsiveContainer width="100%" height="100%">
                  <BarChart data={distChart}>
                    <CartesianGrid strokeDasharray="3 3" stroke="#E2E8F0" />
                    <XAxis dataKey="type" tick={{ fontSize: 10 }} />
                    <YAxis tick={{ fontSize: 10 }} />
                    <Tooltip />
                    <Bar dataKey="stake" fill="#F58220" radius={[4, 4, 0, 0]} />
                  </BarChart>
                </ResponsiveContainer>
              </div>
            </div>
          </div>

          <DataTable
            columns={[
              { key: 'betId', label: 'Bet ID', render: (b) => <Link to={`/admin/bets/${b.betId}`} className="text-[#F58220] font-mono text-xs font-semibold hover:underline">{b.betNumber || b.betId}</Link> },
              { key: 'username', label: 'Player' },
              { key: 'selectionType', label: 'Type' },
              { key: 'selectedNumber', label: 'Number', render: (b) => b.selectedNumber ?? '—' },
              { key: 'stakeMinor', label: 'Stake', render: (b) => formatCredits(b.stakeMinor) },
              { key: 'payoutMinor', label: 'Payout', render: (b) => formatCredits(b.payoutMinor) },
              { key: 'status', label: 'Status', render: (b) => <StatusBadge value={b.status} /> },
            ]}
            rows={bets?.content || []}
            page={bets?.page || 0}
            totalPages={bets?.totalPages || 1}
            totalElements={bets?.totalElements || 0}
            onPageChange={setPage}
          />
        </>
      )}

      <ConfirmModal
        open={reviewOpen}
        title="Mark Round for Review"
        description="This flags the round for compliance inspection without altering any result or settlement."
        onCancel={() => setReviewOpen(false)}
        onConfirm={handleMarkReview}
      />
    </AdminLayout>
  );
}
