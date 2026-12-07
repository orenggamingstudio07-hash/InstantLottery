import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import { Eye, Search } from 'lucide-react';
import AdminLayout from '../../admin/AdminLayout';
import { adminApi } from '../../admin/adminApi';
import { DataTable, ErrorState, LoadingState, StatusBadge, formatCredits, formatDateTime } from '../../admin/AdminComponents';

export default function AdminBetsPage() {
  const [data, setData] = useState(null);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [page, setPage] = useState(0);
  const [filters, setFilters] = useState({
    userSearch: '',
    periodNumber: '',
    mode: '',
    betType: '',
    status: '',
    minAmount: '',
    maxAmount: '',
  });

  const loadBets = useCallback(async () => {
    setLoading(true);
    setError('');
    try {
      const params = { page, size: 20 };
      Object.entries(filters).forEach(([k, v]) => {
        if (v !== '') params[k] = v;
      });
      const res = await adminApi.getBets(params);
      setData(res);
    } catch (err) {
      setError(err.response?.data?.message || 'Failed to load bets.');
    } finally {
      setLoading(false);
    }
  }, [page, filters]);

  useEffect(() => {
    loadBets();
  }, [loadBets]);

  const columns = [
    { key: 'betId', label: 'Bet ID', render: (b) => <span className="font-mono text-xs font-semibold text-slate-800">{b.betNumber || b.betId}</span> },
    { key: 'username', label: 'User', render: (b) => <Link to={`/admin/users/${b.userId}`} className="text-[#F58220] font-semibold hover:underline">{b.username}</Link> },
    { key: 'periodNumber', label: 'Round ID', render: (b) => <span className="font-mono">{b.periodNumber || '—'}</span> },
    { key: 'gameMode', label: 'Mode' },
    { key: 'selectionType', label: 'Bet Type' },
    { key: 'selectedNumber', label: 'Num', render: (b) => b.selectedNumber ?? '—' },
    { key: 'stakeMinor', label: 'Amount', render: (b) => formatCredits(b.stakeMinor) },
    { key: 'multiplier', label: 'Mult', render: (b) => `${b.multiplier}x` },
    { key: 'resultNumber', label: 'Result', render: (b) => b.resultNumber ?? '—' },
    { key: 'payoutMinor', label: 'Payout', render: (b) => formatCredits(b.payoutMinor) },
    {
      key: 'netProfitMinor',
      label: 'Win / Loss',
      render: (b) => {
        if (b.status === 'WON') {
          const net = b.netProfitMinor ?? (b.payoutMinor - b.stakeMinor);
          return (
            <span className="font-bold text-[#16A34A]">
              +{formatCredits(b.payoutMinor)} <span className="text-[11px] font-medium">(Net +{formatCredits(net)})</span>
            </span>
          );
        }
        if (b.status === 'LOST') {
          return <span className="font-bold text-[#DC2626]">-{formatCredits(b.stakeMinor)}</span>;
        }
        if (b.status === 'REFUNDED') {
          return <span className="font-semibold text-amber-600">Refunded {formatCredits(b.stakeMinor)}</span>;
        }
        return <span className="text-slate-400">Pending</span>;
      },
    },
    { key: 'status', label: 'Status', render: (b) => <StatusBadge value={b.status} /> },
    { key: 'settledAt', label: 'Settled', render: (b) => (b.settledAt ? formatDateTime(b.settledAt) : 'Pending') },
    { key: 'createdAt', label: 'Created', render: (b) => formatDateTime(b.createdAt) },
    {
      key: 'action',
      label: 'Action',
      render: (b) => (
        <Link
          to={`/admin/bets/${b.betId}`}
          className="inline-flex items-center gap-1 px-2.5 py-1 rounded-lg bg-[#161B4D] text-white text-xs font-semibold hover:bg-[#232a6e]"
        >
          <Eye className="w-3.5 h-3.5" /> Details
        </Link>
      ),
    },
  ];

  return (
    <AdminLayout title="Bet Management" subtitle="Inspect bets, risk flags & support notes">
      <div className="bg-white rounded-[12px] p-4 shadow-sm border border-slate-100 grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-7 gap-3">
        <div className="relative">
          <Search className="w-4 h-4 text-slate-400 absolute left-3 top-2.5" />
          <input
            type="text"
            placeholder="Username / Bet ID..."
            value={filters.userSearch}
            onChange={(e) => { setPage(0); setFilters({ ...filters, userSearch: e.target.value }); }}
            className="w-full pl-9 pr-3 py-2 rounded-lg border border-slate-300 text-xs"
          />
        </div>
        <input
          type="text"
          placeholder="Round ID"
          value={filters.periodNumber}
          onChange={(e) => { setPage(0); setFilters({ ...filters, periodNumber: e.target.value }); }}
          className="rounded-lg border border-slate-300 px-3 py-2 text-xs"
        />
        <select
          value={filters.mode}
          onChange={(e) => { setPage(0); setFilters({ ...filters, mode: e.target.value }); }}
          className="rounded-lg border border-slate-300 px-3 py-2 text-xs"
        >
          <option value="">All Modes</option>
          <option value="LOTTERY_30S">Lottery 30s</option>
          <option value="LOTTERY_1M">Lottery 1Min</option>
          <option value="LOTTERY_3M">Lottery 3Min</option>
          <option value="LOTTERY_5M">Lottery 5Min</option>
        </select>
        <select
          value={filters.betType}
          onChange={(e) => { setPage(0); setFilters({ ...filters, betType: e.target.value }); }}
          className="rounded-lg border border-slate-300 px-3 py-2 text-xs"
        >
          <option value="">All Types</option>
          <option value="GREEN">GREEN</option>
          <option value="RED">RED</option>
          <option value="VIOLET">VIOLET</option>
          <option value="BIG">BIG</option>
          <option value="SMALL">SMALL</option>
          <option value="NUMBER">NUMBER</option>
        </select>
        <select
          value={filters.status}
          onChange={(e) => { setPage(0); setFilters({ ...filters, status: e.target.value }); }}
          className="rounded-lg border border-slate-300 px-3 py-2 text-xs"
        >
          <option value="">All Statuses</option>
          <option value="WON">WON</option>
          <option value="LOST">LOST</option>
          <option value="PENDING">PENDING</option>
          <option value="REFUNDED">REFUNDED</option>
        </select>
        <input
          type="number"
          placeholder="Min Stake"
          value={filters.minAmount}
          onChange={(e) => { setPage(0); setFilters({ ...filters, minAmount: e.target.value }); }}
          className="rounded-lg border border-slate-300 px-3 py-2 text-xs"
        />
        <input
          type="number"
          placeholder="Max Stake"
          value={filters.maxAmount}
          onChange={(e) => { setPage(0); setFilters({ ...filters, maxAmount: e.target.value }); }}
          className="rounded-lg border border-slate-300 px-3 py-2 text-xs"
        />
      </div>

      {loading && <LoadingState />}
      {error && <ErrorState message={error} onRetry={loadBets} />}
      {!loading && !error && data && (
        <DataTable
          columns={columns}
          rows={data.content || []}
          page={data.page}
          totalPages={data.totalPages}
          totalElements={data.totalElements}
          onPageChange={setPage}
        />
      )}
    </AdminLayout>
  );
}
