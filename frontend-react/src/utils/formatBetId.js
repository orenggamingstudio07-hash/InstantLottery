export function formatBetId(bet) {
  if (!bet) return '';
  if (bet.betNumber) return bet.betNumber;
  if (!bet.betId) return '';

  let datePart = '00000000';
  if (bet.createdAt) {
    const d = new Date(bet.createdAt);
    if (!Number.isNaN(d.getTime())) {
      datePart = d.toISOString().slice(0, 10).replace(/-/g, '');
    }
  } else if (bet.periodNumber && String(bet.periodNumber).length >= 8) {
    datePart = String(bet.periodNumber).slice(0, 8);
  }

  const shortCode = String(bet.betId).replace(/-/g, '').slice(0, 6).toUpperCase();
  return `BET-${datePart}-${shortCode}`;
}
