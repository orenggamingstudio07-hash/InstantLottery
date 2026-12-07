package com.instantlottery.admin;

import com.instantlottery.bet.Bet;
import com.instantlottery.bet.BetRepository;
import com.instantlottery.bet.BetResponse;
import com.instantlottery.bet.BetStatus;
import com.instantlottery.bet.SelectionType;
import com.instantlottery.common.BusinessException;
import com.instantlottery.common.PageResponse;
import com.instantlottery.game.*;
import com.instantlottery.round.Round;
import com.instantlottery.round.RoundRepository;
import com.instantlottery.round.RoundStatus;
import com.instantlottery.user.User;
import com.instantlottery.user.UserRepository;
import com.instantlottery.user.UserRole;
import com.instantlottery.user.UserStatus;
import com.instantlottery.wallet.*;
import com.instantlottery.websocket.GameEventPublisher;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class AdminOperationsService {

    private static final long LARGE_ADJUSTMENT_THRESHOLD_MINOR = 100_000L;

    private final UserRepository userRepository;
    private final BetRepository betRepository;
    private final RoundRepository roundRepository;
    private final GameModeRepository gameModeRepository;
    private final GameConfigService gameConfigService;
    private final WalletRepository walletRepository;
    private final WalletTransactionRepository walletTransactionRepository;
    private final WalletAdjustmentRepository walletAdjustmentRepository;
    private final WalletService walletService;
    private final RiskFlagRepository riskFlagRepository;
    private final UserNoteRepository userNoteRepository;
    private final SystemSettingsRepository systemSettingsRepository;
    private final AuditLogRepository auditLogRepository;
    private final AuditLogService auditLogService;
    private final ProvablyFairService provablyFairService;
    private final PasswordEncoder passwordEncoder;
    private final GameEventPublisher eventPublisher;

    public AdminOperationsService(
            UserRepository userRepository,
            BetRepository betRepository,
            RoundRepository roundRepository,
            GameModeRepository gameModeRepository,
            GameConfigService gameConfigService,
            WalletRepository walletRepository,
            WalletTransactionRepository walletTransactionRepository,
            WalletAdjustmentRepository walletAdjustmentRepository,
            WalletService walletService,
            RiskFlagRepository riskFlagRepository,
            UserNoteRepository userNoteRepository,
            SystemSettingsRepository systemSettingsRepository,
            AuditLogRepository auditLogRepository,
            AuditLogService auditLogService,
            ProvablyFairService provablyFairService,
            PasswordEncoder passwordEncoder,
            GameEventPublisher eventPublisher) {
        this.userRepository = userRepository;
        this.betRepository = betRepository;
        this.roundRepository = roundRepository;
        this.gameModeRepository = gameModeRepository;
        this.gameConfigService = gameConfigService;
        this.walletRepository = walletRepository;
        this.walletTransactionRepository = walletTransactionRepository;
        this.walletAdjustmentRepository = walletAdjustmentRepository;
        this.walletService = walletService;
        this.riskFlagRepository = riskFlagRepository;
        this.userNoteRepository = userNoteRepository;
        this.systemSettingsRepository = systemSettingsRepository;
        this.auditLogRepository = auditLogRepository;
        this.auditLogService = auditLogService;
        this.provablyFairService = provablyFairService;
        this.passwordEncoder = passwordEncoder;
        this.eventPublisher = eventPublisher;
    }

    // ==================== ROUNDS ====================

    @Transactional(readOnly = true)
    public PageResponse<Map<String, Object>> getRounds(
            GameModeCode mode, RoundStatus status, Integer resultNumber,
            Instant from, Instant to, String periodSearch, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        String q = periodSearch == null ? "" : periodSearch.trim().toLowerCase();

        List<Round> filtered = roundRepository.findAll().stream()
                .filter(r -> mode == null || r.getGameMode() == mode)
                .filter(r -> status == null || r.getStatus() == status)
                .filter(r -> resultNumber == null || Objects.equals(r.getResultNumber(), resultNumber))
                .filter(r -> from == null || (r.getOpensAt() != null && !r.getOpensAt().isBefore(from)))
                .filter(r -> to == null || (r.getOpensAt() != null && !r.getOpensAt().isAfter(to)))
                .filter(r -> q.isEmpty() || (r.getPeriodNumber() != null && r.getPeriodNumber().toLowerCase().contains(q)))
                .sorted(Comparator.comparing(Round::getOpensAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();

        List<Round> slice = paginateList(filtered, page, safeSize);
        Set<UUID> roundIds = slice.stream().map(Round::getId).collect(Collectors.toSet());
        Map<UUID, List<Bet>> betsByRound = betRepository.findAll().stream()
                .filter(b -> roundIds.contains(b.getRoundId()))
                .collect(Collectors.groupingBy(Bet::getRoundId));

        List<Map<String, Object>> items = slice.stream().map(r -> {
            List<Bet> rBets = betsByRound.getOrDefault(r.getId(), List.of());
            long totalStake = rBets.stream().mapToLong(Bet::getStakeMinor).sum();
            long totalPayout = rBets.stream().filter(b -> b.getStatus() == BetStatus.WON).mapToLong(Bet::getPayoutMinor).sum();
            boolean verified = r.getStatus() == RoundStatus.SETTLED && provablyFairService.verifyRound(
                    r.getRevealedServerSeed(), r.getServerSeedHash(), r.getPeriodNumber(), r.getGameMode(), r.getResultNumber());

            Map<String, Object> m = new LinkedHashMap<>();
            m.put("roundId", r.getId());
            m.put("periodNumber", r.getPeriodNumber());
            m.put("gameMode", r.getGameMode());
            m.put("opensAt", r.getOpensAt());
            m.put("bettingClosesAt", r.getBettingClosesAt());
            m.put("settlesAt", r.getSettlesAt());
            m.put("settledAt", r.getSettledAt());
            m.put("resultNumber", r.getResultNumber());
            m.put("resultColors", r.getResultNumber() != null ? AdminAnalyticsService.ResultColorHelper.colorsFor(r.getResultNumber()) : List.of());
            m.put("bigSmall", r.getResultNumber() != null ? (r.getResultNumber() >= 5 ? "BIG" : "SMALL") : null);
            m.put("totalBets", rBets.size());
            m.put("totalStakeMinor", totalStake);
            m.put("totalPayoutMinor", totalPayout);
            m.put("netRevenueMinor", totalStake - totalPayout);
            m.put("status", r.getStatus());
            m.put("verified", verified);
            m.put("markedForReview", r.isMarkedForReview());
            m.put("serverSeedHash", r.getServerSeedHash());
            m.put("revealedServerSeed", r.getRevealedServerSeed());
            return m;
        }).toList();

        return PageResponse.from(new PageImpl<>(items, PageRequest.of(Math.max(page, 0), safeSize), filtered.size()));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRoundDetail(UUID roundId) {
        Round r = roundRepository.findById(roundId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ROUND_NOT_FOUND", "Round not found"));
        List<Bet> bets = betRepository.findByRoundId(roundId);
        long totalStake = bets.stream().mapToLong(Bet::getStakeMinor).sum();
        long totalPayout = bets.stream().filter(b -> b.getStatus() == BetStatus.WON).mapToLong(Bet::getPayoutMinor).sum();
        long totalPlayers = bets.stream().map(Bet::getUserId).distinct().count();
        boolean verified = r.getStatus() == RoundStatus.SETTLED && provablyFairService.verifyRound(
                r.getRevealedServerSeed(), r.getServerSeedHash(), r.getPeriodNumber(), r.getGameMode(), r.getResultNumber());

        Map<String, Long> dist = new LinkedHashMap<>();
        for (SelectionType st : SelectionType.values()) dist.put(st.name(), 0L);
        for (Bet b : bets) dist.merge(b.getSelectionType().name(), b.getStakeMinor(), Long::sum);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("roundId", r.getId());
        m.put("periodNumber", r.getPeriodNumber());
        m.put("gameMode", r.getGameMode());
        m.put("status", r.getStatus());
        m.put("opensAt", r.getOpensAt());
        m.put("bettingClosesAt", r.getBettingClosesAt());
        m.put("settlesAt", r.getSettlesAt());
        m.put("settledAt", r.getSettledAt());
        m.put("serverSeedHash", r.getServerSeedHash());
        m.put("revealedServerSeed", r.getRevealedServerSeed());
        m.put("resultNumber", r.getResultNumber());
        m.put("resultColors", r.getResultNumber() != null ? AdminAnalyticsService.ResultColorHelper.colorsFor(r.getResultNumber()) : List.of());
        m.put("bigSmall", r.getResultNumber() != null ? (r.getResultNumber() >= 5 ? "BIG" : "SMALL") : null);
        m.put("verified", verified);
        m.put("totalPlayers", totalPlayers);
        m.put("totalBets", bets.size());
        m.put("totalStakeMinor", totalStake);
        m.put("totalPayoutMinor", totalPayout);
        m.put("netRevenueMinor", totalStake - totalPayout);
        m.put("selectionDistribution", dist);
        m.put("markedForReview", r.isMarkedForReview());
        m.put("reviewNote", r.getReviewNote());
        m.put("auditLogs", auditLogRepository.findAll().stream()
                .filter(a -> roundId.toString().equals(a.getEntityId()))
                .sorted(Comparator.comparing(AuditLog::getCreatedAt).reversed())
                .toList());
        return m;
    }

    @Transactional(readOnly = true)
    public PageResponse<Map<String, Object>> getRoundBets(UUID roundId, int page, int size) {
        return getBets(null, null, null, null, null, null, null, null, null, null, roundId, page, size);
    }

    @Transactional(readOnly = true)
    public String exportRoundCsv(UUID roundId, UUID adminId, String ip) {
        Round r = roundRepository.findById(roundId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ROUND_NOT_FOUND", "Round not found"));
        List<Bet> bets = betRepository.findByRoundId(roundId);
        Map<UUID, String> usernames = userRepository.findAllById(bets.stream().map(Bet::getUserId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(User::getId, User::getUsername));

        StringBuilder sb = new StringBuilder();
        sb.append("Bet ID,User ID,Username,Period Number,Game Mode,Bet Type,Selected Number,Stake Minor,Multiplier,Payout Minor,Status,Created At\n");
        for (Bet b : bets) {
            sb.append(AdminAnalyticsService.csv(b.getId())).append(',')
              .append(AdminAnalyticsService.csv(b.getUserId())).append(',')
              .append(AdminAnalyticsService.csv(usernames.getOrDefault(b.getUserId(), ""))).append(',')
              .append(AdminAnalyticsService.csv(r.getPeriodNumber())).append(',')
              .append(AdminAnalyticsService.csv(r.getGameMode())).append(',')
              .append(AdminAnalyticsService.csv(b.getSelectionType())).append(',')
              .append(AdminAnalyticsService.csv(b.getSelectedNumber())).append(',')
              .append(b.getStakeMinor()).append(',')
              .append(b.getMultiplier()).append(',')
              .append(b.getPayoutMinor()).append(',')
              .append(AdminAnalyticsService.csv(b.getStatus())).append(',')
              .append(AdminAnalyticsService.csv(b.getCreatedAt())).append('\n');
        }
        auditLogService.record(adminId, "ROUNDS", "EXPORT_ROUND_CSV", "ROUND", roundId.toString(), null, "rows=" + bets.size(), "CSV export", ip);
        return sb.toString();
    }

    @Transactional
    public Map<String, Object> markRoundForReview(UUID roundId, String reason, UUID adminId, String ip) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REASON_REQUIRED", "Review reason is required");
        }
        Round r = roundRepository.findById(roundId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ROUND_NOT_FOUND", "Round not found"));
        String prev = "markedForReview=" + r.isMarkedForReview();
        r.setMarkedForReview(true);
        r.setReviewNote(reason.trim());
        r.setReviewedBy(adminId);
        roundRepository.save(r);
        auditLogService.record(adminId, "ROUNDS", "MARK_ROUND_REVIEW", "ROUND", roundId.toString(), prev, "markedForReview=true", reason.trim(), ip);
        return getRoundDetail(roundId);
    }

    // ==================== BETS ====================

    @Transactional(readOnly = true)
    public PageResponse<Map<String, Object>> getBets(
            String userSearch, UUID betId, String periodNumber, GameModeCode mode,
            SelectionType betType, BetStatus status, Instant from, Instant to,
            Long minAmount, Long maxAmount, UUID roundId, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        Map<UUID, Round> roundMap = roundRepository.findAll().stream().collect(Collectors.toMap(Round::getId, r -> r));
        Map<UUID, User> userMap = userRepository.findAll().stream().collect(Collectors.toMap(User::getId, u -> u));

        String uq = userSearch == null ? "" : userSearch.trim().toLowerCase();
        String pq = periodNumber == null ? "" : periodNumber.trim().toLowerCase();

        List<Bet> filtered = betRepository.findAll().stream()
                .filter(b -> betId == null || b.getId().equals(betId))
                .filter(b -> roundId == null || b.getRoundId().equals(roundId))
                .filter(b -> status == null || b.getStatus() == status)
                .filter(b -> betType == null || b.getSelectionType() == betType)
                .filter(b -> minAmount == null || b.getStakeMinor() >= minAmount)
                .filter(b -> maxAmount == null || b.getStakeMinor() <= maxAmount)
                .filter(b -> from == null || !b.getCreatedAt().isBefore(from))
                .filter(b -> to == null || !b.getCreatedAt().isAfter(to))
                .filter(b -> {
                    Round r = roundMap.get(b.getRoundId());
                    if (mode != null && (r == null || r.getGameMode() != mode)) return false;
                    if (!pq.isEmpty() && (r == null || r.getPeriodNumber() == null || !r.getPeriodNumber().toLowerCase().contains(pq))) return false;
                    return true;
                })
                .filter(b -> {
                    if (uq.isEmpty()) return true;
                    Round r = roundMap.get(b.getRoundId());
                    User u = userMap.get(b.getUserId());
                    String betNum = resolveBetNumber(b, r).toLowerCase();
                    return betNum.contains(uq)
                            || b.getId().toString().toLowerCase().contains(uq)
                            || (r != null && r.getPeriodNumber() != null && r.getPeriodNumber().toLowerCase().contains(uq))
                            || b.getRoundId().toString().toLowerCase().contains(uq)
                            || (b.getClientBetId() != null && b.getClientBetId().toLowerCase().contains(uq))
                            || (u != null && (u.getUsername().toLowerCase().contains(uq)
                            || (u.getEmail() != null && u.getEmail().toLowerCase().contains(uq))))
                            || b.getUserId().toString().toLowerCase().contains(uq);
                })
                .sorted(Comparator.comparing(Bet::getCreatedAt).reversed())
                .toList();

        List<Bet> slice = paginateList(filtered, page, safeSize);
        List<Map<String, Object>> items = slice.stream().map(b -> {
            Round r = roundMap.get(b.getRoundId());
            User u = userMap.get(b.getUserId());
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("betId", b.getId());
            m.put("betNumber", resolveBetNumber(b, r));
            m.put("userId", b.getUserId());
            m.put("username", u != null ? u.getUsername() : b.getUserId().toString());
            m.put("roundId", b.getRoundId());
            m.put("periodNumber", r != null ? r.getPeriodNumber() : null);
            m.put("gameMode", r != null ? r.getGameMode() : null);
            m.put("selectionType", b.getSelectionType());
            m.put("selectedNumber", b.getSelectedNumber());
            m.put("stakeMinor", b.getStakeMinor());
            m.put("multiplier", b.getMultiplier());
            m.put("resultNumber", r != null ? r.getResultNumber() : null);
            m.put("roundStatus", r != null ? r.getStatus() : null);
            m.put("payoutMinor", b.getPayoutMinor());
            long netProfit = b.getStatus() == BetStatus.WON
                    ? (b.getPayoutMinor() - b.getStakeMinor())
                    : (b.getStatus() == BetStatus.LOST ? -b.getStakeMinor() : 0L);
            m.put("netProfitMinor", netProfit);
            m.put("status", b.getStatus());
            m.put("riskFlagged", b.isRiskFlagged());
            m.put("riskReason", b.getRiskReason());
            m.put("supportNote", b.getSupportNote());
            m.put("createdAt", b.getCreatedAt());
            m.put("settledAt", b.getSettledAt());
            return m;
        }).toList();

        return PageResponse.from(new PageImpl<>(items, PageRequest.of(Math.max(page, 0), safeSize), filtered.size()));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getBetDetail(UUID betId) {
        Bet b = betRepository.findById(betId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "BET_NOT_FOUND", "Bet not found"));
        User u = userRepository.findById(b.getUserId()).orElse(null);
        Round r = roundRepository.findById(b.getRoundId()).orElse(null);
        Wallet wallet = walletRepository.findByUserId(b.getUserId()).orElse(null);

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("betId", b.getId());
        m.put("betNumber", resolveBetNumber(b, r));
        m.put("userId", b.getUserId());
        m.put("username", u != null ? u.getUsername() : b.getUserId().toString());
        m.put("userEmail", u != null ? u.getEmail() : null);
        m.put("userStatus", u != null ? u.getStatus() : null);
        m.put("currentWalletBalanceMinor", wallet != null ? wallet.getAvailableBalanceMinor() : 0L);
        m.put("walletBalanceBeforeMinor", b.getWalletBalanceBeforeMinor());
        m.put("walletBalanceAfterMinor", b.getWalletBalanceAfterMinor());
        m.put("roundId", b.getRoundId());
        m.put("periodNumber", r != null ? r.getPeriodNumber() : null);
        m.put("gameMode", r != null ? r.getGameMode() : null);
        m.put("roundStatus", r != null ? r.getStatus() : null);
        m.put("resultNumber", r != null ? r.getResultNumber() : null);
        m.put("selectionType", b.getSelectionType());
        m.put("selectedNumber", b.getSelectedNumber());
        m.put("stakeMinor", b.getStakeMinor());
        m.put("multiplier", b.getMultiplier());
        m.put("payoutMinor", b.getPayoutMinor());
        long netProfit = b.getStatus() == BetStatus.WON
                ? (b.getPayoutMinor() - b.getStakeMinor())
                : (b.getStatus() == BetStatus.LOST ? -b.getStakeMinor() : 0L);
        m.put("netProfitMinor", netProfit);
        m.put("status", b.getStatus());
        m.put("clientBetId", b.getClientBetId());
        m.put("ipAddress", b.getIpAddress() != null ? b.getIpAddress() : (u != null ? u.getLastLoginIp() : null));
        m.put("deviceFingerprint", b.getDeviceFingerprint() != null ? b.getDeviceFingerprint() : (u != null ? u.getDeviceFingerprint() : null));
        m.put("riskFlagged", b.isRiskFlagged());
        m.put("riskReason", b.getRiskReason());
        m.put("supportNote", b.getSupportNote());
        m.put("createdAt", b.getCreatedAt());
        m.put("settledAt", b.getSettledAt());
        return m;
    }

    @Transactional
    public Map<String, Object> flagBet(UUID betId, String reason, String note, UUID adminId, String ip) {
        Bet b = betRepository.findById(betId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "BET_NOT_FOUND", "Bet not found"));
        if (reason != null && !reason.isBlank()) {
            b.setRiskFlagged(true);
            b.setRiskReason(reason.trim());
            RiskFlag rf = new RiskFlag();
            rf.setUserId(b.getUserId());
            userRepository.findById(b.getUserId()).ifPresent(u -> rf.setUsername(u.getUsername()));
            rf.setBetId(betId);
            rf.setIndicatorType("FLAGGED_BET");
            rf.setSeverity(RiskFlag.Severity.HIGH);
            rf.setDescription(reason.trim());
            rf.setIpAddress(b.getIpAddress());
            riskFlagRepository.save(rf);
            eventPublisher.publishAdminEvent("RISK_FLAG_CREATED", Map.of("flagId", rf.getId(), "betId", betId));
        }
        if (note != null && !note.isBlank()) {
            b.setSupportNote(note.trim());
        }
        betRepository.save(b);
        auditLogService.record(adminId, "BETS", "FLAG_OR_NOTE_BET", "BET", betId.toString(), null,
                "riskFlagged=" + b.isRiskFlagged() + ",note=" + b.getSupportNote(), reason != null ? reason : note, ip);
        return getBetDetail(betId);
    }

    // ==================== USERS ====================

    @Transactional(readOnly = true)
    public PageResponse<Map<String, Object>> getUsers(String search, UserStatus status, String riskLevel, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        String q = search == null ? "" : search.trim().toLowerCase();

        List<User> filtered = userRepository.findAll().stream()
                .filter(u -> u.getRole() == UserRole.USER)
                .filter(u -> status == null || u.getStatus() == status)
                .filter(u -> riskLevel == null || riskLevel.isBlank() || riskLevel.equalsIgnoreCase(u.getRiskLevel()))
                .filter(u -> q.isEmpty()
                        || u.getUsername().toLowerCase().contains(q)
                        || (u.getEmail() != null && u.getEmail().toLowerCase().contains(q))
                        || (u.getMobileNumber() != null && u.getMobileNumber().toLowerCase().contains(q))
                        || u.getId().toString().toLowerCase().contains(q))
                .sorted(Comparator.comparing(User::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();

        List<User> slice = paginateList(filtered, page, safeSize);
        Set<UUID> userIds = slice.stream().map(User::getId).collect(Collectors.toSet());
        Map<UUID, Long> balances = walletRepository.findAll().stream()
                .filter(w -> userIds.contains(w.getUserId()))
                .collect(Collectors.toMap(Wallet::getUserId, Wallet::getAvailableBalanceMinor));
        Map<UUID, List<Bet>> betsByUser = betRepository.findAll().stream()
                .filter(b -> userIds.contains(b.getUserId()))
                .collect(Collectors.groupingBy(Bet::getUserId));

        List<Map<String, Object>> items = slice.stream().map(u -> {
            List<Bet> uBets = betsByUser.getOrDefault(u.getId(), List.of());
            long totalStake = uBets.stream().mapToLong(Bet::getStakeMinor).sum();
            long totalPayout = uBets.stream().filter(b -> b.getStatus() == BetStatus.WON).mapToLong(Bet::getPayoutMinor).sum();
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("userId", u.getId());
            m.put("username", u.getUsername());
            m.put("email", u.getEmail());
            m.put("mobileNumber", u.getMobileNumber());
            m.put("createdAt", u.getCreatedAt());
            m.put("walletBalanceMinor", balances.getOrDefault(u.getId(), 0L));
            m.put("totalBetAmountMinor", totalStake);
            m.put("totalPayoutMinor", totalPayout);
            m.put("netProfitLossMinor", totalPayout - totalStake);
            m.put("lastLoginAt", u.getLastLoginAt());
            m.put("status", u.getStatus());
            m.put("riskLevel", u.getRiskLevel());
            m.put("riskScore", u.getRiskScore());
            return m;
        }).toList();

        return PageResponse.from(new PageImpl<>(items, PageRequest.of(Math.max(page, 0), safeSize), filtered.size()));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getUserDetail(UUID userId) {
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
        Wallet wallet = walletRepository.findByUserId(userId).orElse(null);
        List<Bet> bets = betRepository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, 100)).getContent();
        List<WalletTransaction> txs = walletTransactionRepository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, 100)).getContent();
        List<RiskFlag> flags = riskFlagRepository.findByUserIdOrderByCreatedAtDesc(userId);
        List<UserNote> notes = userNoteRepository.findByUserIdOrderByCreatedAtDesc(userId);

        long totalStake = bets.stream().mapToLong(Bet::getStakeMinor).sum();
        long totalWin = bets.stream().filter(b -> b.getStatus() == BetStatus.WON).mapToLong(Bet::getPayoutMinor).sum();
        long wins = bets.stream().filter(b -> b.getStatus() == BetStatus.WON).count();
        long losses = bets.stream().filter(b -> b.getStatus() == BetStatus.LOST).count();

        Map<String, Object> m = new LinkedHashMap<>();
        m.put("userId", u.getId());
        m.put("username", u.getUsername());
        m.put("email", u.getEmail());
        m.put("mobileNumber", u.getMobileNumber());
        m.put("status", u.getStatus());
        m.put("riskLevel", u.getRiskLevel());
        m.put("riskScore", u.getRiskScore());
        m.put("dailyBetLimitMinor", u.getDailyBetLimitMinor());
        m.put("selfExcludedUntil", u.getSelfExcludedUntil());
        m.put("createdAt", u.getCreatedAt());
        m.put("lastLoginAt", u.getLastLoginAt());
        m.put("lastLoginIp", u.getLastLoginIp());
        m.put("deviceFingerprint", u.getDeviceFingerprint());
        m.put("walletBalanceMinor", wallet != null ? wallet.getAvailableBalanceMinor() : 0L);
        m.put("totalBets", bets.size());
        m.put("totalWins", wins);
        m.put("totalLosses", losses);
        m.put("totalBetAmountMinor", totalStake);
        m.put("totalPayoutMinor", totalWin);
        m.put("netProfitLossMinor", totalWin - totalStake);
        m.put("betHistory", bets);
        m.put("walletHistory", txs);
        m.put("riskFlags", flags);
        m.put("notes", notes);
        return m;
    }

    @Transactional
    public Map<String, Object> updateUserStatus(UUID userId, UserStatus newStatus, String reason, UUID adminId, String ip) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REASON_REQUIRED", "Reason is required");
        }
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
        String prev = u.getStatus().name();
        u.setStatus(newStatus);
        u.setUpdatedAt(Instant.now());
        userRepository.save(u);
        auditLogService.record(adminId, "USERS", "UPDATE_USER_STATUS", "USER", userId.toString(), prev, newStatus.name(), reason.trim(), ip);
        eventPublisher.publishAdminEvent("USER_STATUS_CHANGED", Map.of("userId", userId, "status", newStatus.name()));
        return getUserDetail(userId);
    }

    @Transactional
    public Map<String, Object> updateUserLimits(UUID userId, Long dailyBetLimitMinor, Instant selfExcludedUntil, String reason, UUID adminId, String ip) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REASON_REQUIRED", "Reason is required");
        }
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
        String prev = "dailyLimit=" + u.getDailyBetLimitMinor() + ",selfExcludedUntil=" + u.getSelfExcludedUntil();
        u.setDailyBetLimitMinor(dailyBetLimitMinor);
        u.setSelfExcludedUntil(selfExcludedUntil);
        if (selfExcludedUntil != null && selfExcludedUntil.isAfter(Instant.now())) {
            u.setStatus(UserStatus.SELF_EXCLUDED);
        }
        u.setUpdatedAt(Instant.now());
        userRepository.save(u);
        String next = "dailyLimit=" + dailyBetLimitMinor + ",selfExcludedUntil=" + selfExcludedUntil;
        auditLogService.record(adminId, "USERS", "UPDATE_USER_LIMITS", "USER", userId.toString(), prev, next, reason.trim(), ip);
        return getUserDetail(userId);
    }

    @Transactional
    public UserNote addUserNote(UUID userId, String noteType, String content, UUID adminId, String ip) {
        if (content == null || content.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "NOTE_REQUIRED", "Note content is required");
        }
        userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
        UserNote note = new UserNote();
        note.setUserId(userId);
        note.setAdminId(adminId);
        userRepository.findById(adminId).ifPresent(a -> note.setAdminName(a.getUsername()));
        note.setNoteType(noteType != null && !noteType.isBlank() ? noteType.trim().toUpperCase() : "SUPPORT");
        note.setContent(content.trim());
        UserNote saved = userNoteRepository.save(note);
        auditLogService.record(adminId, "USERS", "ADD_USER_NOTE", "USER", userId.toString(), null, saved.getNoteType() + ": " + saved.getContent(), "Support note", ip);
        return saved;
    }

    // ==================== WALLET & ADJUSTMENTS ====================

    @Transactional(readOnly = true)
    public Map<String, Object> getTransactions(TransactionType type, UUID userId, Instant from, Instant to, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        Instant startOfToday = LocalDate.now(ZoneOffset.UTC).atStartOfDay().toInstant(ZoneOffset.UTC);

        List<WalletTransaction> allTx = walletTransactionRepository.findAll();
        long totalWalletBalance = walletRepository.findAll().stream().mapToLong(Wallet::getAvailableBalanceMinor).sum();
        long creditsToday = allTx.stream().filter(t -> !t.getCreatedAt().isBefore(startOfToday) && t.getAmountMinor() > 0).mapToLong(WalletTransaction::getAmountMinor).sum();
        long betDebitsToday = allTx.stream().filter(t -> !t.getCreatedAt().isBefore(startOfToday) && t.getType() == TransactionType.BET_DEBIT).mapToLong(t -> Math.abs(t.getAmountMinor())).sum();
        long payoutCreditsToday = allTx.stream().filter(t -> !t.getCreatedAt().isBefore(startOfToday) && t.getType() == TransactionType.WIN_CREDIT).mapToLong(WalletTransaction::getAmountMinor).sum();
        long refundsToday = allTx.stream().filter(t -> !t.getCreatedAt().isBefore(startOfToday) && t.getType() == TransactionType.BET_REFUND).mapToLong(WalletTransaction::getAmountMinor).sum();
        long pendingAdjustments = walletAdjustmentRepository.countByStatus(WalletAdjustment.AdjustmentStatus.PENDING_APPROVAL);

        List<WalletTransaction> filtered = allTx.stream()
                .filter(t -> type == null || t.getType() == type)
                .filter(t -> userId == null || userId.equals(t.getUserId()))
                .filter(t -> from == null || !t.getCreatedAt().isBefore(from))
                .filter(t -> to == null || !t.getCreatedAt().isAfter(to))
                .sorted(Comparator.comparing(WalletTransaction::getCreatedAt).reversed())
                .toList();

        List<WalletTransaction> slice = paginateList(filtered, page, safeSize);
        Map<UUID, String> usernames = userRepository.findAllById(slice.stream().map(WalletTransaction::getUserId).collect(Collectors.toSet()))
                .stream().collect(Collectors.toMap(User::getId, User::getUsername));

        List<Map<String, Object>> items = slice.stream().map(tx -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", tx.getId());
            m.put("userId", tx.getUserId());
            m.put("username", usernames.getOrDefault(tx.getUserId(), tx.getUserId().toString()));
            m.put("type", tx.getType());
            m.put("amountMinor", tx.getAmountMinor());
            m.put("balanceBeforeMinor", tx.getBalanceBeforeMinor());
            m.put("balanceAfterMinor", tx.getBalanceAfterMinor());
            m.put("referenceId", tx.getReferenceId());
            m.put("periodNumber", tx.getPeriodNumber());
            m.put("initiatedBy", tx.getInitiatedBy());
            m.put("reason", tx.getReason());
            m.put("status", tx.getStatus());
            m.put("createdAt", tx.getCreatedAt());
            return m;
        }).toList();

        Map<String, Object> summary = Map.of(
                "totalWalletBalanceMinor", totalWalletBalance,
                "totalCreditsTodayMinor", creditsToday,
                "totalBetDebitsTodayMinor", betDebitsToday,
                "totalPayoutCreditsTodayMinor", payoutCreditsToday,
                "totalRefundsTodayMinor", refundsToday,
                "pendingWalletAdjustments", pendingAdjustments
        );
        return Map.of(
                "summary", summary,
                "page", PageResponse.from(new PageImpl<>(items, PageRequest.of(Math.max(page, 0), safeSize), filtered.size()))
        );
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getUserWalletSummary(UUID userId) {
        Wallet w = walletRepository.findByUserId(userId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "WALLET_NOT_FOUND", "Wallet not found"));
        List<WalletTransaction> txs = walletTransactionRepository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(0, 50)).getContent();
        return Map.of("wallet", w, "recentTransactions", txs);
    }

    @Transactional(readOnly = true)
    public PageResponse<WalletAdjustment> getWalletAdjustments(WalletAdjustment.AdjustmentStatus status, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        PageRequest pr = PageRequest.of(Math.max(page, 0), safeSize);
        if (status != null) {
            return PageResponse.from(walletAdjustmentRepository.findByStatusOrderByCreatedAtDesc(status, pr));
        }
        return PageResponse.from(walletAdjustmentRepository.findAllByOrderByCreatedAtDesc(pr));
    }

    @Transactional
    public WalletAdjustment createWalletAdjustment(
            UUID userId, WalletAdjustment.AdjustmentType type, long amountMinor,
            String reason, String internalNote, String attachmentUrl, UUID adminId, String ip) {
        if (amountMinor <= 0) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_AMOUNT", "Adjustment amount must be positive");
        }
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "REASON_REQUIRED", "Reason is required");
        }
        User target = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
        User admin = userRepository.findById(adminId).orElse(null);

        WalletAdjustment adj = new WalletAdjustment();
        adj.setUserId(userId);
        adj.setUsername(target.getUsername());
        adj.setType(type);
        adj.setAmountMinor(amountMinor);
        adj.setReason(reason.trim());
        adj.setInternalNote(internalNote);
        adj.setAttachmentUrl(attachmentUrl);
        adj.setRequestedBy(adminId);
        adj.setRequestedByName(admin != null ? admin.getUsername() : adminId.toString());

        boolean requiresApproval = amountMinor >= LARGE_ADJUSTMENT_THRESHOLD_MINOR;
        if (!requiresApproval) {
            WalletTransaction tx = walletService.adminAdjust(
                    userId,
                    type == WalletAdjustment.AdjustmentType.CREDIT,
                    amountMinor,
                    "ADJ:" + adj.getId(),
                    "ADJ:" + adj.getId(),
                    adj.getRequestedByName(),
                    adj.getReason()
            );
            adj.setStatus(WalletAdjustment.AdjustmentStatus.APPROVED);
            adj.setApprovedBy(adminId);
            adj.setApprovedByName(adj.getRequestedByName());
            adj.setTransactionId(tx.getId());
            adj.setResolvedAt(Instant.now());
            eventPublisher.publishAdminEvent("WALLET_UPDATED", Map.of("userId", userId, "balanceAfterMinor", tx.getBalanceAfterMinor()));
        } else {
            adj.setStatus(WalletAdjustment.AdjustmentStatus.PENDING_APPROVAL);
        }

        WalletAdjustment saved = walletAdjustmentRepository.save(adj);
        auditLogService.record(adminId, "WALLET", "CREATE_WALLET_ADJUSTMENT", "WALLET_ADJUSTMENT", saved.getId().toString(),
                null, type + " " + amountMinor + " (" + saved.getStatus() + ")", reason.trim(), ip);
        return saved;
    }

    @Transactional
    public WalletAdjustment approveWalletAdjustment(UUID adjustmentId, boolean approve, String reason, UUID adminId, String ip) {
        WalletAdjustment adj = walletAdjustmentRepository.findById(adjustmentId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ADJUSTMENT_NOT_FOUND", "Wallet adjustment not found"));
        if (adj.getStatus() != WalletAdjustment.AdjustmentStatus.PENDING_APPROVAL) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "ALREADY_RESOLVED", "Adjustment is already " + adj.getStatus());
        }
        User approver = userRepository.findById(adminId).orElse(null);
        String approverName = approver != null ? approver.getUsername() : adminId.toString();
        String prev = adj.getStatus().name();

        if (approve) {
            WalletTransaction tx = walletService.adminAdjust(
                    adj.getUserId(),
                    adj.getType() == WalletAdjustment.AdjustmentType.CREDIT,
                    adj.getAmountMinor(),
                    "ADJ:" + adj.getId(),
                    "ADJ:" + adj.getId(),
                    approverName,
                    adj.getReason()
            );
            adj.setStatus(WalletAdjustment.AdjustmentStatus.APPROVED);
            adj.setTransactionId(tx.getId());
            eventPublisher.publishAdminEvent("WALLET_UPDATED", Map.of("userId", adj.getUserId(), "balanceAfterMinor", tx.getBalanceAfterMinor()));
        } else {
            adj.setStatus(WalletAdjustment.AdjustmentStatus.REJECTED);
        }
        adj.setApprovedBy(adminId);
        adj.setApprovedByName(approverName);
        adj.setResolvedAt(Instant.now());
        WalletAdjustment saved = walletAdjustmentRepository.save(adj);

        auditLogService.record(adminId, "WALLET", approve ? "APPROVE_WALLET_ADJUSTMENT" : "REJECT_WALLET_ADJUSTMENT",
                "WALLET_ADJUSTMENT", adjustmentId.toString(), prev, saved.getStatus().name(), reason, ip);
        return saved;
    }

    // ==================== GAME CONFIG & MAINTENANCE ====================

    @Transactional(readOnly = true)
    public Map<String, Object> getFullGameConfig() {
        GameConfigData current = gameConfigService.getCurrentConfig();
        List<GameModeResponse> modes = gameModeRepository.findAllByOrderByRoundDurationSecondsAsc()
                .stream().map(GameModeResponse::from).toList();
        List<GameConfigVersion> versions = gameConfigService.listVersions();
        return Map.of(
                "gameConfig", current,
                "gameModes", modes,
                "versions", versions
        );
    }

    @Transactional
    public Map<String, Object> createConfigVersion(GameConfigData incoming, Instant effectiveFrom, String reason, UUID adminId, String ip) {
        if (incoming.minBetMinor() <= 0 || incoming.maxBetMinor() < incoming.minBetMinor()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_CONFIG", "maxBetMinor must be >= minBetMinor and minBetMinor > 0");
        }
        if (incoming.maxWinPerRoundMinor() < incoming.maxBetMinor()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_CONFIG", "maxWinPerRoundMinor must be >= maxBetMinor");
        }
        GameConfigData previous = gameConfigService.getCurrentConfig();
        GameConfigVersion saved = gameConfigService.saveNewConfig(incoming, adminId, effectiveFrom, reason);
        auditLogService.record(adminId, "GAME_CONFIG", "CREATE_CONFIG_VERSION", "GAME_CONFIG_VERSION",
                saved.getId().toString(), gameConfigService.serialize(previous), saved.getConfigJson(), reason, ip);
        return getFullGameConfig();
    }

    @Transactional
    public GameModeResponse updateGameMode(GameModeCode code, UpdateGameModeRequest req, UUID adminId, String ip) {
        GameMode mode = gameModeRepository.findByCode(code)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "MODE_NOT_FOUND", "Game mode not found: " + code));
        if (req.roundDurationSeconds() <= req.bettingCloseOffsetSeconds()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_GAME_MODE", "Round duration must exceed betting close offset");
        }
        String prev = mode.isActive() + "/" + mode.getRoundDurationSeconds() + "/" + mode.getBettingCloseOffsetSeconds();
        mode.setActive(req.active());
        mode.setRoundDurationSeconds(req.roundDurationSeconds());
        mode.setBettingCloseOffsetSeconds(req.bettingCloseOffsetSeconds());
        if (req.minBetMinor() != null) mode.setMinBetMinor(req.minBetMinor());
        if (req.maxBetPerSelectionMinor() != null) mode.setMaxBetPerSelectionMinor(req.maxBetPerSelectionMinor());
        if (req.maxTotalBetPerUserPerRoundMinor() != null) mode.setMaxTotalBetPerUserPerRoundMinor(req.maxTotalBetPerUserPerRoundMinor());
        if (req.maxPayoutPerUserPerRoundMinor() != null) mode.setMaxPayoutPerUserPerRoundMinor(req.maxPayoutPerUserPerRoundMinor());
        if (req.maxPayoutPerRoundMinor() != null) mode.setMaxPayoutPerRoundMinor(req.maxPayoutPerRoundMinor());
        mode.setMaintenanceMessage(req.maintenanceMessage());
        GameMode saved = gameModeRepository.save(mode);
        auditLogService.record(adminId, "GAME_CONFIG", "UPDATE_GAME_MODE", "GAME_MODE", code.name(), prev,
                saved.isActive() + "/" + saved.getRoundDurationSeconds() + "/" + saved.getBettingCloseOffsetSeconds(), req.reason(), ip);
        return GameModeResponse.from(saved);
    }

    @Transactional
    public Map<String, Object> updateMaintenanceMode(boolean enabled, String message, Instant startAt, Instant endAt, String reason, UUID adminId, String ip) {
        GameConfigData current = gameConfigService.getCurrentConfig();
        GameConfigData updated = new GameConfigData(
                current.minBetMinor(),
                current.maxBetMinor(),
                current.maxWinPerRoundMinor(),
                enabled,
                current.multipliers()
        );
        gameConfigService.saveNewConfig(updated, adminId, Instant.now(), reason);
        SystemSettings settings = getOrCreateSettings();
        settings.setMaintenanceMode(enabled);
        if (message != null) settings.setMaintenanceMessage(message);
        settings.setMaintenanceStartAt(startAt);
        settings.setMaintenanceEndAt(endAt);
        settings.setUpdatedAt(Instant.now());
        systemSettingsRepository.save(settings);

        auditLogService.record(adminId, "SYSTEM", "TOGGLE_MAINTENANCE_MODE", "SYSTEM_SETTINGS", SystemSettings.DEFAULT_ID,
                String.valueOf(current.maintenanceMode()), String.valueOf(enabled), reason, ip);
        eventPublisher.publishAdminEvent("MAINTENANCE_MODE_CHANGED", Map.of("maintenanceMode", enabled, "message", settings.getMaintenanceMessage()));
        return Map.of("maintenanceMode", enabled, "maintenanceMessage", settings.getMaintenanceMessage());
    }

    // ==================== RISK & LIMITS ====================

    @Transactional(readOnly = true)
    public PageResponse<RiskFlag> getRiskFlags(RiskFlag.Status status, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        PageRequest pr = PageRequest.of(Math.max(page, 0), safeSize);
        if (status != null) {
            return PageResponse.from(riskFlagRepository.findByStatusOrderByCreatedAtDesc(status, pr));
        }
        return PageResponse.from(riskFlagRepository.findAllByOrderByCreatedAtDesc(pr));
    }

    @Transactional
    public RiskFlag createRiskFlag(UUID userId, UUID betId, String indicatorType, RiskFlag.Severity severity, String description, UUID adminId, String ip) {
        User u = userRepository.findById(userId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "USER_NOT_FOUND", "User not found"));
        RiskFlag flag = new RiskFlag();
        flag.setUserId(userId);
        flag.setUsername(u.getUsername());
        flag.setBetId(betId);
        flag.setIndicatorType(indicatorType);
        flag.setSeverity(severity != null ? severity : RiskFlag.Severity.MEDIUM);
        flag.setDescription(description);
        flag.setIpAddress(u.getLastLoginIp());
        flag.setDeviceFingerprint(u.getDeviceFingerprint());
        flag.setCreatedBy(adminId);
        RiskFlag saved = riskFlagRepository.save(flag);

        u.setRiskLevel(flag.getSeverity().name());
        u.setRiskScore(Math.min(100, u.getRiskScore() + 25));
        userRepository.save(u);

        auditLogService.record(adminId, "RISK", "CREATE_RISK_FLAG", "RISK_FLAG", saved.getId().toString(), null, indicatorType, description, ip);
        eventPublisher.publishAdminEvent("RISK_FLAG_CREATED", Map.of("flagId", saved.getId(), "userId", userId, "severity", saved.getSeverity()));
        return saved;
    }

    @Transactional
    public RiskFlag updateRiskFlag(UUID flagId, RiskFlag.Status status, String internalNote, UUID adminId, String ip) {
        RiskFlag flag = riskFlagRepository.findById(flagId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "FLAG_NOT_FOUND", "Risk flag not found"));
        String prev = flag.getStatus().name();
        if (status != null) {
            flag.setStatus(status);
            if (status == RiskFlag.Status.RESOLVED || status == RiskFlag.Status.DISMISSED) {
                flag.setResolvedBy(adminId);
                flag.setResolvedAt(Instant.now());
            }
        }
        if (internalNote != null) flag.setInternalNote(internalNote);
        RiskFlag saved = riskFlagRepository.save(flag);
        auditLogService.record(adminId, "RISK", "UPDATE_RISK_FLAG", "RISK_FLAG", flagId.toString(), prev, saved.getStatus().name(), internalNote, ip);
        return saved;
    }

    // ==================== ADMIN STAFF ====================

    @Transactional(readOnly = true)
    public PageResponse<Map<String, Object>> getStaff(int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        List<User> staff = userRepository.findAll().stream()
                .filter(u -> u.getRole().isAdminRole())
                .sorted(Comparator.comparing(User::getCreatedAt, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
        List<Map<String, Object>> items = paginateList(staff, page, safeSize).stream().map(u -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("adminId", u.getId());
            m.put("username", u.getUsername());
            m.put("email", u.getEmail());
            m.put("mobileNumber", u.getMobileNumber());
            m.put("role", u.getRole());
            m.put("status", u.getStatus());
            m.put("twoFactorEnabled", u.isTwoFactorEnabled());
            m.put("lastLoginAt", u.getLastLoginAt());
            m.put("createdAt", u.getCreatedAt());
            m.put("createdByAdminId", u.getCreatedByAdminId());
            return m;
        }).toList();
        return PageResponse.from(new PageImpl<>(items, PageRequest.of(Math.max(page, 0), safeSize), staff.size()));
    }

    @Transactional
    public Map<String, Object> createStaff(CreateStaffRequest req, UUID actorId, String ip) {
        if (!req.role().isAdminRole()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Staff role must be an admin role");
        }
        if (userRepository.existsByUsernameIgnoreCase(req.username())) {
            throw new BusinessException(HttpStatus.CONFLICT, "USERNAME_EXISTS", "Username already exists");
        }
        if (userRepository.existsByEmailIgnoreCase(req.email())) {
            throw new BusinessException(HttpStatus.CONFLICT, "EMAIL_EXISTS", "Email already exists");
        }
        User u = new User();
        u.setUsername(req.username().trim());
        u.setEmail(req.email().trim().toLowerCase());
        u.setPasswordHash(passwordEncoder.encode(req.password()));
        u.setRole(req.role());
        u.setStatus(req.status() != null ? req.status() : UserStatus.ACTIVE);
        u.setMobileNumber(req.mobileNumber());
        u.setCreatedByAdminId(actorId);
        User saved = userRepository.save(u);
        auditLogService.record(actorId, "STAFF", "CREATE_ADMIN_STAFF", "USER", saved.getId().toString(), null, saved.getRole().name(), "Created admin staff", ip);
        return Map.of("adminId", saved.getId(), "username", saved.getUsername(), "email", saved.getEmail(), "role", saved.getRole(), "status", saved.getStatus());
    }

    @Transactional
    public Map<String, Object> updateStaffRole(UUID targetAdminId, UserRole newRole, String reason, UUID actorId, String ip) {
        if (!newRole.isAdminRole()) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_ROLE", "Role must be an admin role");
        }
        User u = userRepository.findById(targetAdminId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ADMIN_NOT_FOUND", "Admin user not found"));
        String prev = u.getRole().name();
        u.setRole(newRole);
        u.setUpdatedAt(Instant.now());
        userRepository.save(u);
        auditLogService.record(actorId, "STAFF", "UPDATE_ADMIN_ROLE", "USER", targetAdminId.toString(), prev, newRole.name(), reason, ip);
        return Map.of("adminId", u.getId(), "role", u.getRole());
    }

    @Transactional
    public Map<String, Object> updateStaffStatus(UUID targetAdminId, UserStatus status, String reason, UUID actorId, String ip) {
        User u = userRepository.findById(targetAdminId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ADMIN_NOT_FOUND", "Admin user not found"));
        String prev = u.getStatus().name();
        u.setStatus(status);
        u.setUpdatedAt(Instant.now());
        userRepository.save(u);
        auditLogService.record(actorId, "STAFF", "UPDATE_ADMIN_STATUS", "USER", targetAdminId.toString(), prev, status.name(), reason, ip);
        return Map.of("adminId", u.getId(), "status", u.getStatus());
    }

    // ==================== AUDIT LOGS, SETTINGS & PROFILE ====================

    @Transactional(readOnly = true)
    public PageResponse<AuditLog> getAuditLogs(String module, String action, String search, Instant from, Instant to, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        String q = search == null ? "" : search.trim().toLowerCase();
        List<AuditLog> filtered = auditLogRepository.findAll().stream()
                .filter(a -> module == null || module.isBlank() || module.equalsIgnoreCase(a.getModule()))
                .filter(a -> action == null || action.isBlank() || action.equalsIgnoreCase(a.getAction()))
                .filter(a -> from == null || !a.getCreatedAt().isBefore(from))
                .filter(a -> to == null || !a.getCreatedAt().isAfter(to))
                .filter(a -> q.isEmpty()
                        || (a.getAdminName() != null && a.getAdminName().toLowerCase().contains(q))
                        || (a.getEntityId() != null && a.getEntityId().toLowerCase().contains(q))
                        || (a.getReason() != null && a.getReason().toLowerCase().contains(q)))
                .sorted(Comparator.comparing(AuditLog::getCreatedAt).reversed())
                .toList();
        return PageResponse.from(new PageImpl<>(paginateList(filtered, page, safeSize), PageRequest.of(Math.max(page, 0), safeSize), filtered.size()));
    }

    public SystemSettings getOrCreateSettings() {
        return systemSettingsRepository.findById(SystemSettings.DEFAULT_ID)
                .orElseGet(() -> systemSettingsRepository.save(new SystemSettings()));
    }

    @Transactional
    public SystemSettings updateSettings(SystemSettings incoming, UUID adminId, String ip) {
        SystemSettings current = getOrCreateSettings();
        current.setPlatformName(incoming.getPlatformName());
        current.setLogoUrl(incoming.getLogoUrl());
        current.setSupportEmail(incoming.getSupportEmail());
        current.setSupportPhone(incoming.getSupportPhone());
        current.setDefaultCurrency(incoming.getDefaultCurrency());
        current.setTimezone(incoming.getTimezone());
        current.setDefaultLanguage(incoming.getDefaultLanguage());
        current.setSessionTimeoutMinutes(incoming.getSessionTimeoutMinutes());
        current.setMaxLoginAttempts(incoming.getMaxLoginAttempts());
        current.setApiRateLimitPerMinute(incoming.getApiRateLimitPerMinute());
        current.setUpdatedAt(Instant.now());
        SystemSettings saved = systemSettingsRepository.save(current);
        auditLogService.record(adminId, "SETTINGS", "UPDATE_SYSTEM_SETTINGS", "SYSTEM_SETTINGS", SystemSettings.DEFAULT_ID, null, saved.getPlatformName(), "Updated platform settings", ip);
        return saved;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getProfile(UUID adminId) {
        User u = userRepository.findById(adminId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ADMIN_NOT_FOUND", "Admin not found"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("adminId", u.getId());
        m.put("username", u.getUsername());
        m.put("email", u.getEmail());
        m.put("mobileNumber", u.getMobileNumber());
        m.put("role", u.getRole());
        m.put("status", u.getStatus());
        m.put("twoFactorEnabled", u.isTwoFactorEnabled());
        m.put("lastLoginAt", u.getLastLoginAt());
        m.put("createdAt", u.getCreatedAt());
        return m;
    }

    @Transactional
    public void changePassword(UUID adminId, String currentPassword, String newPassword, String ip) {
        User u = userRepository.findById(adminId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ADMIN_NOT_FOUND", "Admin not found"));
        if (!passwordEncoder.matches(currentPassword, u.getPasswordHash())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_PASSWORD", "Current password is incorrect");
        }
        u.setPasswordHash(passwordEncoder.encode(newPassword));
        u.setUpdatedAt(Instant.now());
        userRepository.save(u);
        auditLogService.record(adminId, "PROFILE", "CHANGE_PASSWORD", "USER", adminId.toString(), null, "UPDATED", "Self-service password change", ip);
    }

    @Transactional
    public Map<String, Object> toggle2FA(UUID adminId, boolean enabled, String ip) {
        User u = userRepository.findById(adminId)
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ADMIN_NOT_FOUND", "Admin not found"));
        u.setTwoFactorEnabled(enabled);
        if (enabled && (u.getTwoFactorSecret() == null || u.getTwoFactorSecret().isBlank())) {
            u.setTwoFactorSecret(UUID.randomUUID().toString().replace("-", "").substring(0, 16).toUpperCase());
        }
        userRepository.save(u);
        auditLogService.record(adminId, "PROFILE", "TOGGLE_2FA", "USER", adminId.toString(), null, String.valueOf(enabled), "2FA updated", ip);
        return Map.of("twoFactorEnabled", u.isTwoFactorEnabled(), "twoFactorSecret", enabled ? u.getTwoFactorSecret() : "");
    }

    public record UpdateGameModeRequest(
            boolean active,
            int roundDurationSeconds,
            int bettingCloseOffsetSeconds,
            Long minBetMinor,
            Long maxBetPerSelectionMinor,
            Long maxTotalBetPerUserPerRoundMinor,
            Long maxPayoutPerUserPerRoundMinor,
            Long maxPayoutPerRoundMinor,
            String maintenanceMessage,
            String reason
    ) {
    }

    public record CreateStaffRequest(
            String username,
            String email,
            String password,
            UserRole role,
            UserStatus status,
            String mobileNumber
    ) {
    }

    private String resolveBetNumber(Bet bet, Round round) {
        return BetResponse.from(bet, round).betNumber();
    }

    private <T> List<T> paginateList(List<T> list, int page, int size) {
        int safePage = Math.max(page, 0);
        int start = safePage * size;
        if (start >= list.size()) {
            return List.of();
        }
        int end = Math.min(start + size, list.size());
        return list.subList(start, end);
    }
}
