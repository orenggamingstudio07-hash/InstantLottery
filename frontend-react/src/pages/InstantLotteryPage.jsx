import { useCallback, useEffect, useMemo, useState } from 'react';
import { Link, useNavigate } from 'react-router-dom';
import {
  ArrowLeft,
  Wallet,
  RefreshCw,
  FileText,
  LogOut,
  Clock,
  CheckCircle2,
} from 'lucide-react';
import apiClient, { extractApiError } from '../api/client';
import { useAuthStore } from '../store/authStore';
import { useToastStore } from '../store/toastStore';
import {
  GAME_MODES,
  getSelectionKey,
  useGameStore,
} from '../store/gameStore';
import { useLotterySocket } from '../hooks/useLotterySocket';
import NumberBall from '../components/NumberBall';
import CountdownTimer from '../components/CountdownTimer';
import HowToPlayModal from '../components/HowToPlayModal';
import ResultModal from '../components/ResultModal';
import BetPopupModal from '../components/BetPopupModal';
import CopyButton from '../components/CopyButton';
import { formatBetId } from '../utils/formatBetId';

export function exitGame(closeUrl) {
  if (!closeUrl) return window.close();
  try {
    (window.top || window).location.href = closeUrl;
  } catch {
    window.location.href = closeUrl;
  }
}

export default function InstantLotteryPage() {
  const user = useAuthStore((s) => s.user);
  const isAuthenticated = useAuthStore((s) => s.isAuthenticated);
  const logout = useAuthStore((s) => s.logout);
  const addToast = useToastStore((s) => s.addToast);
  const navigate = useNavigate();

  const selectedMode = useGameStore((s) => s.selectedMode);
  const setSelectedMode = useGameStore((s) => s.setSelectedMode);
  const currentRound = useGameStore((s) => s.currentRound);
  const balanceMinor = useGameStore((s) => s.balanceMinor);
  const selectedBets = useGameStore((s) => s.selectedBets);
  const lastResultEvent = useGameStore((s) => s.lastResultEvent);
  const setLastResultEvent = useGameStore((s) => s.setLastResultEvent);
  const toggleSelection = useGameStore((s) => s.toggleSelection);
  const clearSelections = useGameStore((s) => s.clearSelections);
  const fetchWalletBalance = useGameStore((s) => s.fetchWalletBalance);
  const fetchCurrentRound = useGameStore((s) => s.fetchCurrentRound);

  const [howToPlayOpen, setHowToPlayOpen] = useState(false);
  const [popupSelection, setPopupSelection] = useState(null);
  const [betConfirmedInfo, setBetConfirmedInfo] = useState(null);
  const [sessionExpiredError, setSessionExpiredError] = useState('');
  const [submitting, setSubmitting] = useState(false);
  const [showIntro, setShowIntro] = useState(true);
  const [introFading, setIntroFading] = useState(false);

  useEffect(() => {
    const t1 = setTimeout(() => setIntroFading(true), 1850);
    const t2 = setTimeout(() => setShowIntro(false), 2250);
    return () => {
      clearTimeout(t1);
      clearTimeout(t2);
    };
  }, []);
  const [historyTab, setHistoryTab] = useState('GAME');
  const [gameHistory, setGameHistory] = useState([]);
  const [myHistory, setMyHistory] = useState([]);
  const [historyPage, setHistoryPage] = useState(0);
  const [historyTotalPages, setHistoryTotalPages] = useState(1);

  const loadHistory = useCallback(
    async (tab = historyTab, page = historyPage, mode = selectedMode) => {
      try {
        if (tab === 'GAME') {
          const res = await apiClient.get(`/game/rounds/history?mode=${mode}&page=${page}&size=10`);
          setGameHistory(res.data.content || []);
          setHistoryTotalPages(Math.max(1, res.data.totalPages || 1));
        } else if (isAuthenticated) {
          const res = await apiClient.get(`/bets/my-history?page=${page}&size=10`);
          setMyHistory(res.data.content || []);
          setHistoryTotalPages(Math.max(1, res.data.totalPages || 1));
        } else {
          setMyHistory([]);
          setHistoryTotalPages(1);
        }
      } catch {
        // silent fallback
      }
    },
    [historyTab, historyPage, selectedMode, isAuthenticated]
  );

  useLotterySocket(() => {
    loadHistory(historyTab, 0, selectedMode);
    if (isAuthenticated) {
      fetchWalletBalance().catch(() => { });
    }
  });

  useEffect(() => {
    if (isAuthenticated) {
      fetchWalletBalance().catch(() => { });
    }
  }, [fetchWalletBalance, isAuthenticated]);

  useEffect(() => {
    loadHistory(historyTab, historyPage, selectedMode);
  }, [historyTab, historyPage, selectedMode, loadHistory]);

  const isLocked =
    !currentRound ||
    currentRound.status !== 'OPEN' ||
    (currentRound.bettingRemainingSeconds ?? 0) <= 0;

  useEffect(() => {
    if (isLocked && popupSelection) {
      setPopupSelection(null);
    }
  }, [isLocked, popupSelection]);

  const showClosingOverlay =
    Boolean(currentRound) &&
    isLocked &&
    (currentRound.remainingSeconds ?? 0) > 0 &&
    (currentRound.remainingSeconds ?? 0) <= 5;

  const closingSec = Math.max(0, Number(currentRound?.remainingSeconds ?? 0));
  const closingD1 = Math.floor(closingSec / 10);
  const closingD2 = closingSec % 10;

  const handleSelectChoice = (selectionType, selectedNumber = null) => {
    if (isLocked) return;
    toggleSelection(selectionType, selectedNumber);
    setPopupSelection({ selectionType, selectedNumber });
  };

  const handlePopupConfirm = async (totalAmount) => {
    if (!isAuthenticated) {
      setPopupSelection(null);
      addToast('Please sign in to place a bet.', 'info');
      navigate('/login');
      return;
    }
    if (!currentRound || isLocked || !popupSelection) {
      addToast('Betting period is closed for this round.', 'error');
      setPopupSelection(null);
      return;
    }
    if (totalAmount < 10 || totalAmount > 50000) {
      addToast('Stake must be between 10 and 50,000 credits.', 'error');
      return;
    }

    setSubmitting(true);
    try {
      const clientBetId = `${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
      const payload = {
        roundId: currentRound.roundId,
        clientBetId,
        items: [
          {
            selectionType: popupSelection.selectionType,
            selectedNumber:
              popupSelection.selectionType === 'NUMBER' ? popupSelection.selectedNumber : null,
            stakeMinor: totalAmount,
          },
        ],
      };

      const res = await apiClient.post('/bets/place', payload);
      useGameStore.getState().setBalanceMinor(res.data.newBalanceMinor);
      clearSelections();
      const placedPick =
        popupSelection.selectionType === 'NUMBER'
          ? `Number ${popupSelection.selectedNumber}`
          : popupSelection.selectionType;
      setPopupSelection(null);
      setBetConfirmedInfo({
        periodNumber: currentRound.periodNumber,
        betNumber: res.data?.bets?.[0] ? formatBetId(res.data.bets[0]) : '',
        pick: placedPick,
        stakeMinor: res.data.totalStakeMinor,
      });
      setTimeout(() => setBetConfirmedInfo(null), 2200);
      if (historyTab === 'MY') {
        loadHistory('MY', 0, selectedMode);
      }
    } catch (err) {
      const apiErr = extractApiError(err);
      if (apiErr.code === 'SESSION_EXPIRED') {
        setPopupSelection(null);
        setSessionExpiredError(apiErr.message);
      } else {
        addToast(apiErr.message, 'error');
      }
    } finally {
      setSubmitting(false);
    }
  };

  const roundStatusLabel = useMemo(() => {
    if (!currentRound) return 'CONNECTING';
    if (currentRound.status === 'SETTLED') return 'RESULT DECLARED';
    if (currentRound.status === 'LOCKED' || (currentRound.bettingRemainingSeconds ?? 0) <= 0) {
      return 'DRAWING';
    }
    return 'BETTING OPEN';
  }, [currentRound]);

  const isSelected = (type, num = null) => {
    const key = getSelectionKey(type, num);
    return selectedBets.some((b) => b.key === key);
  };

  const handleRefresh = async () => {
    try {
      await Promise.all([
        fetchWalletBalance(),
        fetchCurrentRound(selectedMode),
        loadHistory(historyTab, historyPage, selectedMode),
      ]);
      addToast('Synced with server', 'info');
    } catch (err) {
      addToast(extractApiError(err).message, 'error');
    }
  };

  const activeModeMeta = GAME_MODES.find((m) => m.code === selectedMode) || GAME_MODES[0];

  return (
    <div className="min-h-screen py-3 px-3 flex justify-center bg-[#f5f6fa]">
      {showIntro && (
        <div
          className={`fixed inset-0 z-50 pointer-events-none flex flex-col items-center justify-center bg-gradient-to-b from-orange-600 via-orange-500 to-amber-500 transition-opacity duration-350 ${introFading ? 'opacity-0' : 'opacity-100'
            }`}
          aria-hidden="true"
        >
          <img
            src="/instant-lottery-logo.png"
            alt="Instant Lottery"
            className="h-32 w-auto object-contain drop-shadow-2xl animate-logo-pop"
          />
          <div className="mt-4 flex items-center gap-3">
            <span className="lottery-ball ball-zero w-9 h-9 text-sm animate-bounce" style={{ animationDelay: '0ms' }}>
              <span className="lottery-ball-label">0</span>
            </span>
            <span className="lottery-ball ball-red w-9 h-9 text-sm animate-bounce" style={{ animationDelay: '120ms' }}>
              <span className="lottery-ball-label">8</span>
            </span>
            <span className="lottery-ball ball-five w-9 h-9 text-sm animate-bounce" style={{ animationDelay: '240ms' }}>
              <span className="lottery-ball-label">5</span>
            </span>
          </div>
          <div className="mt-5 w-44 h-1.5 rounded-full bg-white/30 overflow-hidden">
            <div className="h-full rounded-full bg-white animate-splash-bar" />
          </div>
        </div>
      )}

      <div className="w-full max-w-[430px] space-y-3.5 pb-8">
        {/* 1 & 2. Unified Header + Stacked 3D Logo Banner */}
        <header className="rounded-2xl bg-gradient-to-b from-orange-600 via-orange-500 to-amber-500 text-white px-4 pt-2 pb-1 shadow-md animate-fade-slide-up">
          <div className="flex items-center justify-between">
            <div className="flex items-center gap-2">
              {(() => {
                let closeUrl = '';
                try {
                  closeUrl = JSON.parse(sessionStorage.getItem('il_launch_session') || '{}').closeUrl || '';
                } catch {
                  closeUrl = '';
                }
                return closeUrl ? (
                  <button
                    type="button"
                    onClick={() => exitGame(closeUrl)}
                    className="flex items-center gap-1 text-xs font-semibold text-white underline underline-offset-2 hover:text-orange-100"
                  >
                    <ArrowLeft className="w-3.5 h-3.5" />
                    <span>Back to lobby</span>
                  </button>
                ) : (
                  <Link
                    to="/history"
                    className="flex items-center gap-1 text-xs font-semibold text-white underline underline-offset-2 hover:text-orange-100"
                  >
                    <ArrowLeft className="w-3.5 h-3.5" />
                    <span>Back to lobby</span>
                  </Link>
                );
              })()}
            </div>

            <div className="flex items-center gap-2">
              {isAuthenticated ? (
                <>
                  <Link
                    to="/wallet"
                    className="flex items-center gap-1.5 text-sm font-extrabold text-white hover:text-orange-100"
                  >
                    <Wallet className="w-4 h-4 text-sky-200" />
                    <span>{Number(balanceMinor).toLocaleString()}</span>
                  </Link>
                  <button
                    type="button"
                    onClick={handleRefresh}
                    className="p-1.5 rounded-full bg-white/15 hover:bg-white/25 text-white"
                    aria-label="Refresh game state"
                  >
                    <RefreshCw className="w-3.5 h-3.5" />
                  </button>
                  <button
                    type="button"
                    onClick={() => {
                      logout();
                      navigate('/login');
                    }}
                    className="p-1.5 rounded-full bg-white/15 hover:bg-rose-600 text-white"
                    aria-label="Sign out"
                  >
                    <LogOut className="w-3.5 h-3.5" />
                  </button>
                </>
              ) : (
                <>
                  <button
                    type="button"
                    onClick={handleRefresh}
                    className="p-1.5 rounded-full bg-white/15 hover:bg-white/25 text-white"
                    aria-label="Refresh game state"
                  >
                    <RefreshCw className="w-3.5 h-3.5" />
                  </button>
                  <Link
                    to="/login"
                    className="px-3 py-1 rounded-full bg-white text-orange-600 text-xs font-bold shadow-sm hover:bg-orange-50"
                  >
                    Sign In
                  </Link>
                </>
              )}
            </div>
          </div>

          <div className="-mt-1 -mb-1 flex items-center justify-center select-none">
            <img
              src="/instant-lottery-logo.png"
              alt="Instant Lottery"
              className="h-32 w-auto object-contain drop-shadow-md"
            />
          </div>
        </header>

        {/* 3. Mode Tabs with Clock Icons */}
        <section
          className="grid grid-cols-4 gap-1.5 bg-white p-1.5 rounded-2xl border border-slate-100 shadow-sm animate-fade-slide-up"
          style={{ animationDelay: '80ms' }}
        >
          {GAME_MODES.map((m) => {
            const active = m.code === selectedMode;
            return (
              <button
                key={m.code}
                type="button"
                onClick={() => {
                  setSelectedMode(m.code);
                  setHistoryPage(0);
                }}
                className={`py-2.5 px-1 rounded-xl flex flex-col items-center justify-center gap-1.5 transition ${active
                  ? 'bg-gradient-to-b from-orange-500 to-amber-500 text-white shadow-sm'
                  : 'text-slate-500 hover:bg-orange-50'
                  }`}
              >
                <span
                  className={`w-8 h-8 rounded-full flex items-center justify-center ${active ? 'bg-white/25 text-white' : 'bg-slate-100 text-slate-400'
                    }`}
                >
                  <Clock className="w-4 h-4" />
                </span>
                <span className="text-[11px] font-bold leading-tight text-center">
                  Lottery
                  <br />
                  {m.shortLabel}
                </span>
              </button>
            );
          })}
        </section>

        {/* 4. Ticket-Style Round Card */}
        <section
          className="relative rounded-2xl bg-gradient-to-br from-sky-400 via-sky-500 to-blue-600 text-white p-4 shadow-md overflow-hidden animate-fade-slide-up"
          style={{ animationDelay: '160ms' }}
        >
          {/* Top & Bottom Ticket Notches */}
          <span
            aria-hidden="true"
            className="absolute -top-2.5 left-1/2 -translate-x-1/2 w-5 h-5 rounded-full bg-[#f5f6fa]"
          />
          <span
            aria-hidden="true"
            className="absolute -bottom-2.5 left-1/2 -translate-x-1/2 w-5 h-5 rounded-full bg-[#f5f6fa]"
          />

          <div className="grid grid-cols-2 items-stretch">
            {/* Left Half: How to Play + Mode + Last 5 Result Balls */}
            <div className="pr-3 border-r border-dashed border-white/40 flex flex-col justify-between gap-2.5">
              <button
                type="button"
                onClick={() => setHowToPlayOpen(true)}
                className="w-full flex items-center justify-center gap-1.5 text-xs font-semibold px-3 py-1.5 rounded-full bg-white/15 border border-white/45 text-white hover:bg-white/25 transition"
              >
                <FileText className="w-3.5 h-3.5" />
                <span>How to Play</span>
              </button>

              <div className="flex items-center justify-between">
                <span className="text-xs font-bold text-white">{activeModeMeta.label}</span>
              </div>

              <div className="flex items-center gap-1.5 min-h-[28px]">
                {gameHistory.slice(0, 5).map((r) => (
                  <NumberBall key={r.roundId} number={r.resultNumber} size="sm" />
                ))}
              </div>
            </div>

            {/* Right Half: Time Remaining + Countdown + Round ID */}
            <div className="pl-3 flex flex-col items-end justify-between gap-2">
              <div className="text-xs font-bold text-white">Time Remaining</div>
              <CountdownTimer seconds={currentRound?.remainingSeconds ?? 0} locked={isLocked} />
              <div className="flex items-center gap-1 max-w-full">
                <span className="text-[10px] font-semibold uppercase tracking-wide text-orange-100">Round ID</span>
                <span className="font-mono font-bold text-xs sm:text-sm text-white tracking-tight truncate">
                  {currentRound?.periodNumber || '—'}
                </span>
                <CopyButton
                  value={currentRound?.periodNumber}
                  label="Round ID"
                  className="text-white/85 hover:text-white hover:bg-white/20"
                />
              </div>
            </div>
          </div>
        </section>

        {/* 5. Betting Section */}
        <section
          className="relative rounded-2xl bg-white border border-slate-100 p-4 space-y-4 shadow-sm overflow-hidden animate-fade-slide-up"
          style={{ animationDelay: '240ms' }}
        >
          {showClosingOverlay && (
            <div
              className="absolute inset-0 z-20 flex items-center justify-center gap-4 bg-slate-900/60 backdrop-blur-[2px]"
              aria-label={`Betting closing in ${closingD1}${closingD2} seconds`}
            >
              <div className="w-28 h-36 rounded-2xl bg-gradient-to-b from-orange-500 to-amber-500 border-2 border-orange-200/70 shadow-2xl flex items-center justify-center text-7xl font-black text-white">
                {closingD1}
              </div>
              <div className="w-28 h-36 rounded-2xl bg-gradient-to-b from-orange-500 to-amber-500 border-2 border-orange-200/70 shadow-2xl flex items-center justify-center text-7xl font-black text-white">
                {closingD2}
              </div>
            </div>
          )}

          {/* Color Choice Buttons */}
          <div className="grid grid-cols-3 gap-3">
            <button
              type="button"
              disabled={isLocked}
              onClick={() => handleSelectChoice('GREEN')}
              className={`py-2.5 rounded-tl-md rounded-tr-md rounded-bl-2xl rounded-br-md font-bold text-sm text-white bg-gradient-to-b from-emerald-500 to-emerald-600 transition disabled:opacity-45 disabled:cursor-not-allowed ${isSelected('GREEN') ? 'ring-2 ring-orange-500 ring-offset-2 scale-[1.02] shadow-md' : 'opacity-95 hover:opacity-100'
                }`}
            >
              Green
            </button>

            <button
              type="button"
              disabled={isLocked}
              onClick={() => handleSelectChoice('VIOLET')}
              className={`py-2.5 rounded-md font-bold text-sm text-white bg-gradient-to-b from-purple-500 to-purple-600 transition disabled:opacity-45 disabled:cursor-not-allowed ${isSelected('VIOLET') ? 'ring-2 ring-orange-500 ring-offset-2 scale-[1.02] shadow-md' : 'opacity-95 hover:opacity-100'
                }`}
            >
              Violet
            </button>

            <button
              type="button"
              disabled={isLocked}
              onClick={() => handleSelectChoice('RED')}
              className={`py-2.5 rounded-tl-md rounded-tr-2xl rounded-bl-md rounded-br-md font-bold text-sm text-white bg-gradient-to-b from-rose-500 to-rose-600 transition disabled:opacity-45 disabled:cursor-not-allowed ${isSelected('RED') ? 'ring-2 ring-orange-500 ring-offset-2 scale-[1.02] shadow-md' : 'opacity-95 hover:opacity-100'
                }`}
            >
              Red
            </button>
          </div>

          {/* Number Balls 0-9 */}
          <div className="rounded-xl bg-slate-50 border border-slate-100 p-3">
            <div className="grid grid-cols-5 gap-2.5 justify-items-center">
              {[0, 1, 2, 3, 4, 5, 6, 7, 8, 9].map((num) => (
                <NumberBall
                  key={num}
                  number={num}
                  disabled={isLocked}
                  selected={isSelected('NUMBER', num)}
                  onClick={() => handleSelectChoice('NUMBER', num)}
                />
              ))}
            </div>
          </div>

          {/* Big / Small Joined Pill Button */}
          <div className="grid grid-cols-2 rounded-full overflow-hidden shadow-sm">
            <button
              type="button"
              disabled={isLocked}
              onClick={() => handleSelectChoice('BIG')}
              className={`py-2.5 rounded-l-full font-bold text-sm text-white bg-gradient-to-r from-amber-500 to-orange-500 transition disabled:opacity-45 disabled:cursor-not-allowed ${isSelected('BIG') ? 'brightness-110' : 'hover:brightness-105'
                }`}
            >
              Big
            </button>

            <button
              type="button"
              disabled={isLocked}
              onClick={() => handleSelectChoice('SMALL')}
              className={`py-2.5 rounded-r-full font-bold text-sm text-white bg-gradient-to-r from-sky-500 to-blue-500 transition disabled:opacity-45 disabled:cursor-not-allowed ${isSelected('SMALL') ? 'brightness-110' : 'hover:brightness-105'
                }`}
            >
              Small
            </button>
          </div>
        </section>

        {/* 7. History Section */}
        <section className="rounded-2xl bg-white border border-slate-100 p-4 shadow-sm">
          <div className="grid grid-cols-2 gap-2 mb-3 bg-slate-100 p-1 rounded-xl">
            <button
              type="button"
              onClick={() => {
                setHistoryTab('GAME');
                setHistoryPage(0);
              }}
              className={`py-1.5 rounded-lg text-xs font-bold transition ${historyTab === 'GAME'
                ? 'bg-gradient-to-r from-orange-600 to-amber-500 text-white shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
                }`}
            >
              Game History
            </button>
            <button
              type="button"
              onClick={() => {
                setHistoryTab('MY');
                setHistoryPage(0);
              }}
              className={`py-1.5 rounded-lg text-xs font-bold transition ${historyTab === 'MY'
                ? 'bg-gradient-to-r from-orange-600 to-amber-500 text-white shadow-sm'
                : 'text-slate-600 hover:text-slate-900'
                }`}
            >
              My History
            </button>
          </div>

          {historyTab === 'GAME' ? (
            <div className="overflow-x-auto">
              <table className="w-full text-xs text-left">
                <thead>
                  <tr className="text-slate-400 border-b border-slate-100">
                    <th className="py-2 font-medium">Round ID</th>
                    <th className="py-2 font-medium text-center">Number</th>
                    <th className="py-2 font-medium text-center">Big Small</th>
                    <th className="py-2 font-medium text-right">Color</th>
                  </tr>
                </thead>
                <tbody className="divide-y divide-slate-100">
                  {gameHistory.length === 0 ? (
                    <tr>
                      <td colSpan={4} className="py-6 text-center text-slate-400">
                        No settled rounds yet.
                      </td>
                    </tr>
                  ) : (
                    gameHistory.map((r) => {
                      const numColor =
                        r.resultNumber === 0 || r.resultNumber === 5
                          ? 'text-purple-600'
                          : [1, 3, 7, 9].includes(r.resultNumber)
                            ? 'text-emerald-600'
                            : 'text-rose-600';

                      return (
                        <tr key={r.roundId}>
                          <td className="py-2 font-mono text-slate-700">
                            <div className="inline-flex items-center gap-1">
                              <span>{r.periodNumber}</span>
                              <CopyButton
                                value={r.periodNumber}
                                label="Round ID"
                                className="text-slate-400 hover:text-slate-700 hover:bg-slate-100"
                                iconClassName="w-3 h-3"
                              />
                            </div>
                          </td>
                          <td className={`py-2 text-center font-black text-base ${numColor}`}>
                            {r.resultNumber}
                          </td>
                          <td className="py-2 text-center text-slate-600">
                            {r.bigSmall === 'BIG' ? 'Big' : 'Small'}
                          </td>
                          <td className="py-2">
                            <div className="flex items-center justify-end gap-1">
                              {(r.colors || []).map((c) => (
                                <span
                                  key={c}
                                  title={c}
                                  className={`w-3 h-3 rounded-full inline-block ${c === 'GREEN'
                                    ? 'bg-emerald-500'
                                    : c === 'RED'
                                      ? 'bg-rose-500'
                                      : 'bg-purple-500'
                                    }`}
                                />
                              ))}
                            </div>
                          </td>
                        </tr>
                      );
                    })
                  )}
                </tbody>
              </table>
            </div>
          ) : !isAuthenticated ? (
            <div className="py-6 text-center space-y-2">
              <div className="text-xs text-slate-500">Sign in to view your bet history.</div>
              <Link
                to="/login"
                className="inline-block px-4 py-1.5 rounded-full bg-gradient-to-r from-orange-600 to-amber-500 text-white text-xs font-bold"
              >
                Sign In
              </Link>
            </div>
          ) : (
            <div className="space-y-2">
              {myHistory.length === 0 ? (
                <div className="py-6 text-center text-xs text-slate-400">No bets yet.</div>
              ) : (
                myHistory.map((b) => (
                  <div
                    key={b.betId}
                    className="rounded-xl bg-slate-50 border border-slate-100 px-3 py-2.5 text-xs space-y-1.5"
                  >
                    <div className="flex items-center justify-between gap-2">
                      <div className="flex items-center gap-2">
                        <span className="font-bold text-slate-800">
                          {b.selectionType}{b.selectedNumber !== null ? ` #${b.selectedNumber}` : ''}
                        </span>
                        <span className="text-[11px] font-semibold text-indigo-600">
                          Stake: {b.stakeMinor.toLocaleString()}
                        </span>
                        {b.roundResultNumber !== null && b.roundResultNumber !== undefined && (
                          <span className="text-[11px] text-slate-500">
                            Result: <strong className="text-slate-700">{b.roundResultNumber}</strong>
                          </span>
                        )}
                      </div>
                      <div
                        className={`font-bold ${b.status === 'WON'
                          ? 'text-emerald-600'
                          : b.status === 'LOST'
                            ? 'text-rose-600'
                            : 'text-orange-600'
                          }`}
                      >
                        {b.status === 'WON'
                          ? `WON +${b.payoutMinor.toLocaleString()}`
                          : b.status === 'LOST'
                            ? `LOST -${b.stakeMinor.toLocaleString()}`
                            : b.status}
                      </div>
                    </div>
                    <div className="flex items-center justify-between text-[11px] text-slate-500 border-t border-slate-200/70 pt-1.5">
                      <span>Round ID</span>
                      <span className="inline-flex items-center gap-1 font-mono font-medium text-slate-700">
                        {b.periodNumber || '—'}
                        <CopyButton
                          value={b.periodNumber}
                          label="Round ID"
                          className="text-slate-500 hover:text-orange-600 hover:bg-orange-50"
                          iconClassName="w-3.5 h-3.5"
                        />
                      </span>
                    </div>
                    <div className="flex items-center justify-between text-[11px] text-slate-500">
                      <span>Bet ID</span>
                      <span className="inline-flex items-center gap-1 font-mono font-medium text-slate-700">
                        {formatBetId(b)}
                        <CopyButton
                          value={formatBetId(b)}
                          label="Bet ID"
                          className="text-slate-500 hover:text-orange-600 hover:bg-orange-50"
                          iconClassName="w-3.5 h-3.5"
                        />
                      </span>
                    </div>
                  </div>
                ))
              )}
            </div>
          )}

          <div className="flex items-center justify-between mt-3 pt-2 border-t border-slate-100 text-xs text-slate-600">
            <button
              type="button"
              disabled={historyPage <= 0}
              onClick={() => setHistoryPage((p) => p - 1)}
              className="px-3 py-1 rounded-lg bg-slate-100 hover:bg-slate-200 disabled:opacity-40"
            >
              Prev
            </button>
            <span>
              Page {historyPage + 1} / {historyTotalPages}
            </span>
            <button
              type="button"
              disabled={historyPage + 1 >= historyTotalPages}
              onClick={() => setHistoryPage((p) => p + 1)}
              className="px-3 py-1 rounded-lg bg-slate-100 hover:bg-slate-200 disabled:opacity-40"
            >
              Next
            </button>
          </div>
        </section>
      </div>

      <HowToPlayModal open={howToPlayOpen} onClose={() => setHowToPlayOpen(false)} />
      <ResultModal resultEvent={lastResultEvent} onClose={() => setLastResultEvent(null)} />
      <BetPopupModal
        open={Boolean(popupSelection) && !isLocked}
        modeLabel={activeModeMeta.label}
        selection={popupSelection}
        submitting={submitting}
        onCancel={() => setPopupSelection(null)}
        onConfirm={handlePopupConfirm}
      />
      {betConfirmedInfo && (
        <div
          className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/45 p-4 backdrop-blur-[1px]"
          onClick={() => setBetConfirmedInfo(null)}
        >
          <div
            className="w-full max-w-[300px] rounded-2xl bg-white border border-emerald-200 p-5 text-center shadow-2xl space-y-2.5"
            onClick={(e) => e.stopPropagation()}
          >
            <div className="w-12 h-12 mx-auto rounded-full bg-emerald-100 flex items-center justify-center">
              <CheckCircle2 className="w-7 h-7 text-emerald-600" />
            </div>
            <h3 className="text-base font-extrabold text-slate-900">Bet Placed!</h3>
            <div className="rounded-xl bg-slate-50 border border-slate-100 p-2.5 text-xs space-y-1.5">
              <div className="flex justify-between items-center text-slate-500">
                <span>Round ID</span>
                <span className="inline-flex items-center gap-1 font-mono font-semibold text-slate-800">
                  {betConfirmedInfo.periodNumber}
                  <CopyButton
                    value={betConfirmedInfo.periodNumber}
                    label="Round ID"
                    className="text-slate-400 hover:text-slate-700 hover:bg-slate-200/70"
                    iconClassName="w-3 h-3"
                  />
                </span>
              </div>
              {betConfirmedInfo.betNumber && (
                <div className="flex justify-between items-center text-slate-500">
                  <span>Bet ID</span>
                  <span className="inline-flex items-center gap-1 font-mono font-semibold text-slate-800">
                    {betConfirmedInfo.betNumber}
                    <CopyButton
                      value={betConfirmedInfo.betNumber}
                      label="Bet ID"
                      className="text-slate-400 hover:text-slate-700 hover:bg-slate-200/70"
                      iconClassName="w-3 h-3"
                    />
                  </span>
                </div>
              )}
              <div className="flex justify-between text-slate-500">
                <span>Selection</span>
                <span className="font-bold text-orange-600">{betConfirmedInfo.pick}</span>
              </div>
              <div className="flex justify-between text-slate-500">
                <span>Total Stake</span>
                <span className="font-bold text-emerald-600">
                  {Number(betConfirmedInfo.stakeMinor).toLocaleString()} credits
                </span>
              </div>
            </div>
            <button
              type="button"
              onClick={() => setBetConfirmedInfo(null)}
              className="w-full py-2 rounded-full bg-gradient-to-r from-orange-600 to-amber-500 text-white text-xs font-bold shadow-sm"
            >
              OK
            </button>
          </div>
        </div>
      )}
      {sessionExpiredError && (
        <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-sm">
          <div className="w-full max-w-xs rounded-2xl bg-white border border-rose-200 p-5 text-center shadow-2xl space-y-3">
            <h3 className="text-base font-extrabold text-rose-600">Session Expired</h3>
            <p className="text-xs text-slate-600">{sessionExpiredError}</p>
            <button
              type="button"
              onClick={() => {
                let closeUrl = '';
                try {
                  closeUrl = JSON.parse(sessionStorage.getItem('il_launch_session') || '{}').closeUrl || '';
                } catch {
                  closeUrl = '';
                }
                if (closeUrl) {
                  exitGame(closeUrl);
                } else {
                  setSessionExpiredError('');
                  navigate('/login');
                }
              }}
              className="w-full py-2.5 rounded-full bg-gradient-to-r from-orange-600 to-amber-500 text-white text-xs font-bold shadow"
            >
              Return to Lobby
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
