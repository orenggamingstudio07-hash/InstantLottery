package com.instantlottery.round;

import com.instantlottery.bet.Bet;
import com.instantlottery.bet.BetRepository;
import com.instantlottery.bet.BetStatus;
import com.instantlottery.common.BusinessException;
import com.instantlottery.common.OperationsClient;
import com.instantlottery.common.PageResponse;
import com.instantlottery.game.*;
import com.instantlottery.wallet.Wallet;
import com.instantlottery.wallet.WalletService;
import com.instantlottery.websocket.GameEventPublisher;
import com.instantlottery.websocket.RoundEventMessage;
import com.instantlottery.websocket.UserEventMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;

@Service
public class RoundService {

    private static final Logger log = LoggerFactory.getLogger(RoundService.class);
    private static final DateTimeFormatter DATE_PREFIX_FMT = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final RoundRepository roundRepository;
    private final GameModeRepository gameModeRepository;
    private final BetRepository betRepository;
    private final GameConfigService gameConfigService;
    private final PayoutCalculator payoutCalculator;
    private final ProvablyFairService provablyFairService;
    private final RoundSeedStore roundSeedStore;
    private final WalletService walletService;
    private final GameEventPublisher eventPublisher;
    private final OperationsClient operationsClient;

    public RoundService(
            RoundRepository roundRepository,
            GameModeRepository gameModeRepository,
            BetRepository betRepository,
            GameConfigService gameConfigService,
            PayoutCalculator payoutCalculator,
            ProvablyFairService provablyFairService,
            RoundSeedStore roundSeedStore,
            WalletService walletService,
            GameEventPublisher eventPublisher,
            OperationsClient operationsClient) {
        this.roundRepository = roundRepository;
        this.gameModeRepository = gameModeRepository;
        this.betRepository = betRepository;
        this.gameConfigService = gameConfigService;
        this.payoutCalculator = payoutCalculator;
        this.provablyFairService = provablyFairService;
        this.roundSeedStore = roundSeedStore;
        this.walletService = walletService;
        this.eventPublisher = eventPublisher;
        this.operationsClient = operationsClient;
    }

    @Transactional
    public Round ensureActiveRoundForMode(GameMode mode) {
        Optional<Round> existing = roundRepository.findFirstByGameModeAndStatusInOrderByOpensAtDesc(
                mode.getCode(), List.of(RoundStatus.OPEN, RoundStatus.LOCKED));
        if (existing.isPresent()) {
            return existing.get();
        }
        return createNextRound(mode);
    }

    @Transactional
    public Round createNextRound(GameMode mode) {
        Instant now = Instant.now();
        String periodNumber = generateNextPeriodNumber(mode.getCode(), now);
        String serverSeed = provablyFairService.generateServerSeed();
        String seedHash = provablyFairService.computeSeedHash(serverSeed, periodNumber, mode.getCode());

        Round round = new Round();
        round.setGameMode(mode.getCode());
        round.setPeriodNumber(periodNumber);
        round.setOpensAt(now);
        round.setBettingClosesAt(now.plusSeconds(mode.getRoundDurationSeconds() - mode.getBettingCloseOffsetSeconds()));
        round.setSettlesAt(now.plusSeconds(mode.getRoundDurationSeconds()));
        round.setStatus(RoundStatus.OPEN);
        round.setServerSeedHash(seedHash);

        Round saved = roundRepository.save(round);
        roundSeedStore.saveSeed(saved.getId(), serverSeed);

        publishRoundEvent("ROUND_OPEN", saved);
        log.info("Opened round {} for mode {} (period {})", saved.getId(), mode.getCode(), periodNumber);
        return saved;
    }

    private String generateNextPeriodNumber(GameModeCode modeCode, Instant now) {
        String dayPrefix = DATE_PREFIX_FMT.format(now);
        Optional<Round> last = roundRepository.findFirstByGameModeAndPeriodNumberStartingWithOrderByPeriodNumberDesc(
                modeCode, dayPrefix);
        long seq = 1L;
        if (last.isPresent()) {
            String prev = last.get().getPeriodNumber();
            if (prev.length() > dayPrefix.length()) {
                try {
                    seq = Long.parseLong(prev.substring(dayPrefix.length())) + 1L;
                } catch (NumberFormatException ignored) {
                }
            }
        }
        return dayPrefix + String.format("%04d", seq);
    }

    @Transactional
    public void lockRound(Round round) {
        if (round.getStatus() != RoundStatus.OPEN) {
            return;
        }
        round.setStatus(RoundStatus.LOCKED);
        Round saved = roundRepository.save(round);
        publishRoundEvent("ROUND_LOCKED", saved);
        log.info("Locked round {} ({})", saved.getId(), saved.getPeriodNumber());
    }

    @Transactional
    public void settleRound(Round round) {
        if (round.getStatus() == RoundStatus.SETTLED || round.getStatus() == RoundStatus.CANCELLED) {
            return;
        }

        Optional<String> seedOpt = roundSeedStore.getSeed(round.getId());
        if (seedOpt.isEmpty()) {
            log.warn("Missing server seed for round {}. Cancelling and refunding pending bets.", round.getId());
            cancelAndRefundRound(round);
            return;
        }

        String serverSeed = seedOpt.get();
        int resultNumber = provablyFairService.deriveResultNumber(
                serverSeed, round.getPeriodNumber(), round.getGameMode());

        Instant now = Instant.now();
        round.setResultNumber(resultNumber);
        round.setRevealedServerSeed(serverSeed);
        round.setStatus(RoundStatus.SETTLED);
        round.setSettledAt(now);
        Round savedRound = roundRepository.save(round);
        roundSeedStore.removeSeed(round.getId());

        publishRoundEvent("ROUND_RESULT", savedRound);

        GameConfigData config = gameConfigService.getCurrentConfig();
        List<Bet> pendingBets = betRepository.findByRoundIdAndStatus(savedRound.getId(), BetStatus.PENDING);

        Map<UUID, Long> userRoundWinTotals = new HashMap<>();
        Map<UUID, List<Bet>> betsByUser = new HashMap<>();
        for (Bet bet : pendingBets) {
            betsByUser.computeIfAbsent(bet.getUserId(), k -> new ArrayList<>()).add(bet);
        }

        for (Map.Entry<UUID, List<Bet>> entry : betsByUser.entrySet()) {
            UUID userId = entry.getKey();
            long userTotalWin = 0L;
            List<Bet> userBets = entry.getValue();

            for (Bet bet : userBets) {
                BigDecimal winMult = payoutCalculator.resolveWinningMultiplier(
                        bet.getSelectionType(), bet.getSelectedNumber(), resultNumber, config.multipliers());
                long rawPayout = payoutCalculator.calculatePayoutMinor(bet.getStakeMinor(), winMult);

                if (rawPayout > 0) {
                    long remainingCap = Math.max(0L, config.maxWinPerRoundMinor() - userTotalWin);
                    long cappedPayout = Math.min(rawPayout, remainingCap);
                    userTotalWin += cappedPayout;

                    bet.setStatus(BetStatus.WON);
                    bet.setMultiplier(winMult);
                    bet.setPayoutMinor(cappedPayout);
                    bet.setSettledAt(now);
                    betRepository.save(bet);

                    if (cappedPayout > 0) {
                        String betRef = bet.getBetNumber() != null ? bet.getBetNumber() : bet.getId().toString();
                        walletService.creditWin(userId, cappedPayout, betRef);
                    }
                } else {
                    bet.setStatus(BetStatus.LOST);
                    bet.setPayoutMinor(0L);
                    bet.setSettledAt(now);
                    betRepository.save(bet);
                }
            }

            Wallet updatedWallet = walletService.getWallet(userId) != null
                    ? null : null;
            long balanceAfter = walletService.getWallet(userId).availableBalanceMinor();

            eventPublisher.publishUserEvent(userId, new UserEventMessage(
                    "BALANCE_UPDATED",
                    userId,
                    balanceAfter,
                    Map.of("roundId", savedRound.getId(), "periodNumber", savedRound.getPeriodNumber()),
                    now
            ));

            eventPublisher.publishUserEvent(userId, new UserEventMessage(
                    "BET_RESULT",
                    userId,
                    balanceAfter,
                    Map.of(
                            "roundId", savedRound.getId(),
                            "periodNumber", savedRound.getPeriodNumber(),
                            "resultNumber", resultNumber,
                            "totalWinMinor", userTotalWin,
                            "won", userTotalWin > 0
                    ),
                    now
            ));
        }

        publishRoundEvent("ROUND_SETTLED", savedRound);
        long roundTotalPayout = pendingBets.stream().mapToLong(Bet::getPayoutMinor).sum();
        operationsClient.notifyRoundSettled(
                savedRound.getGameMode().name(),
                savedRound.getPeriodNumber(),
                resultNumber,
                pendingBets.size(),
                roundTotalPayout
        );
        log.info("Settled round {} ({}) -> result {}", savedRound.getId(), savedRound.getPeriodNumber(), resultNumber);
    }

    @Transactional
    public void cancelAndRefundRound(Round round) {
        Instant now = Instant.now();
        round.setStatus(RoundStatus.CANCELLED);
        round.setSettledAt(now);
        roundRepository.save(round);

        List<Bet> pending = betRepository.findByRoundIdAndStatus(round.getId(), BetStatus.PENDING);
        for (Bet bet : pending) {
            bet.setStatus(BetStatus.REFUNDED);
            bet.setPayoutMinor(bet.getStakeMinor());
            bet.setSettledAt(now);
            betRepository.save(bet);
            walletService.refundBet(bet.getUserId(), bet.getStakeMinor(), bet.getId().toString());
        }
        publishRoundEvent("ROUND_SETTLED", round);
    }

    public void publishTick(Round round) {
        publishRoundEvent("ROUND_TICK", round);
    }

    private void publishRoundEvent(String eventType, Round round) {
        Instant now = Instant.now();
        long remaining = Math.max(0L, Duration.between(now, round.getSettlesAt()).getSeconds());
        long bettingRemaining = Math.max(0L, Duration.between(now, round.getBettingClosesAt()).getSeconds());
        List<String> colors = round.getResultNumber() != null ? payoutCalculator.resolveColors(round.getResultNumber()) : List.of();
        String bigSmall = round.getResultNumber() != null ? payoutCalculator.resolveBigSmall(round.getResultNumber()) : null;

        eventPublisher.publishRoundEvent(round.getGameMode(), new RoundEventMessage(
                eventType,
                round.getId(),
                round.getGameMode(),
                round.getPeriodNumber(),
                round.getStatus(),
                remaining,
                bettingRemaining,
                round.getResultNumber(),
                colors,
                bigSmall,
                round.getServerSeedHash(),
                round.getRevealedServerSeed(),
                now
        ));
    }

    @Transactional(readOnly = true)
    public RoundResponse getCurrentRound(GameModeCode mode) {
        Round round = roundRepository.findFirstByGameModeAndStatusInOrderByOpensAtDesc(
                        mode, List.of(RoundStatus.OPEN, RoundStatus.LOCKED))
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ROUND_NOT_FOUND",
                        "No active round for mode " + mode));
        return toRoundResponse(round);
    }

    @Transactional(readOnly = true)
    public PageResponse<RoundHistoryItem> getRoundHistory(GameModeCode mode, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        var roundsPage = roundRepository.findByGameModeAndStatusOrderByOpensAtDesc(
                mode, RoundStatus.SETTLED, PageRequest.of(Math.max(page, 0), safeSize));
        var mapped = roundsPage.map(r -> new RoundHistoryItem(
                r.getId(),
                r.getGameMode(),
                r.getPeriodNumber(),
                r.getResultNumber(),
                r.getResultNumber() != null ? payoutCalculator.resolveColors(r.getResultNumber()) : List.of(),
                r.getResultNumber() != null ? payoutCalculator.resolveBigSmall(r.getResultNumber()) : null,
                r.getServerSeedHash(),
                r.getRevealedServerSeed(),
                r.getSettledAt()
        ));
        return PageResponse.from(mapped);
    }

    public RoundResponse toRoundResponse(Round round) {
        List<String> colors = round.getResultNumber() != null ? payoutCalculator.resolveColors(round.getResultNumber()) : List.of();
        String bigSmall = round.getResultNumber() != null ? payoutCalculator.resolveBigSmall(round.getResultNumber()) : null;
        return RoundResponse.from(round, colors, bigSmall);
    }
}
