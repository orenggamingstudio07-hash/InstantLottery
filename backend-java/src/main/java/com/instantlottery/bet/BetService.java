package com.instantlottery.bet;

import com.instantlottery.common.BusinessException;
import com.instantlottery.common.PageResponse;
import com.instantlottery.common.RateLimitService;
import com.instantlottery.game.GameConfigData;
import com.instantlottery.game.GameConfigService;
import com.instantlottery.game.PayoutCalculator;
import com.instantlottery.round.Round;
import com.instantlottery.round.RoundRepository;
import com.instantlottery.round.RoundStatus;
import com.instantlottery.wallet.Wallet;
import com.instantlottery.wallet.WalletService;
import com.instantlottery.websocket.GameEventPublisher;
import com.instantlottery.websocket.UserEventMessage;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class BetService {

    private static final SecureRandom BET_ID_RNG = new SecureRandom();
    private static final String BET_ID_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final DateTimeFormatter BET_DATE_FMT = DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private final BetRepository betRepository;
    private final RoundRepository roundRepository;
    private final GameConfigService gameConfigService;
    private final PayoutCalculator payoutCalculator;
    private final WalletService walletService;
    private final RateLimitService rateLimitService;
    private final GameEventPublisher eventPublisher;
    private final int betMaxRequests;
    private final int betWindowSeconds;

    public BetService(
            BetRepository betRepository,
            RoundRepository roundRepository,
            GameConfigService gameConfigService,
            PayoutCalculator payoutCalculator,
            WalletService walletService,
            RateLimitService rateLimitService,
            GameEventPublisher eventPublisher,
            @Value("${app.rate-limit.bet-max-requests:30}") int betMaxRequests,
            @Value("${app.rate-limit.bet-window-seconds:60}") int betWindowSeconds) {
        this.betRepository = betRepository;
        this.roundRepository = roundRepository;
        this.gameConfigService = gameConfigService;
        this.payoutCalculator = payoutCalculator;
        this.walletService = walletService;
        this.rateLimitService = rateLimitService;
        this.eventPublisher = eventPublisher;
        this.betMaxRequests = betMaxRequests;
        this.betWindowSeconds = betWindowSeconds;
    }

    @Transactional
    public PlaceBetResponse placeBet(UUID userId, PlaceBetRequest request) {
        rateLimitService.checkRateLimit("rl:bet:" + userId, betMaxRequests, betWindowSeconds);

        // Idempotency check
        List<Bet> existing = betRepository.findByUserIdAndClientBetId(userId, request.clientBetId());
        if (!existing.isEmpty()) {
            Round round = roundRepository.findById(existing.get(0).getRoundId()).orElse(null);
            long existingTotal = existing.stream().mapToLong(Bet::getStakeMinor).sum();
            long currentBal = walletService.getWallet(userId).availableBalanceMinor();
            return new PlaceBetResponse(
                    existing.get(0).getRoundId(),
                    request.clientBetId(),
                    existingTotal,
                    currentBal,
                    existing.stream().map(b -> BetResponse.from(b, round)).toList()
            );
        }

        GameConfigData config = gameConfigService.getCurrentConfig();
        if (config.maintenanceMode()) {
            throw new BusinessException(HttpStatus.SERVICE_UNAVAILABLE, "MAINTENANCE_MODE",
                    "The game is currently in maintenance mode. Betting is paused.");
        }

        Round round = roundRepository.findById(request.roundId())
                .orElseThrow(() -> new BusinessException(HttpStatus.NOT_FOUND, "ROUND_NOT_FOUND", "Round not found"));

        Instant now = Instant.now();
        if (round.getStatus() != RoundStatus.OPEN || !now.isBefore(round.getBettingClosesAt())) {
            throw new BusinessException(HttpStatus.BAD_REQUEST, "BETTING_CLOSED",
                    "Betting period is closed for round " + round.getPeriodNumber());
        }

        long totalStake = 0L;
        for (BetItemRequest item : request.items()) {
            if (item.stakeMinor() < config.minBetMinor() || item.stakeMinor() > config.maxBetMinor()) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_STAKE",
                        "Stake must be between " + config.minBetMinor() + " and " + config.maxBetMinor() + " credits");
            }
            if (item.selectionType() == SelectionType.NUMBER) {
                if (item.selectedNumber() == null || item.selectedNumber() < 0 || item.selectedNumber() > 9) {
                    throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_SELECTION",
                            "Number bet requires selectedNumber between 0 and 9");
                }
            } else if (item.selectedNumber() != null) {
                throw new BusinessException(HttpStatus.BAD_REQUEST, "INVALID_SELECTION",
                        "selectedNumber is only allowed when selectionType is NUMBER");
            }
            totalStake = Math.addExact(totalStake, item.stakeMinor());
        }

        List<Bet> pendingBets = new ArrayList<>();
        for (BetItemRequest item : request.items()) {
            Bet bet = new Bet();
            bet.setBetNumber(generateUniqueBetNumber(now));
            bet.setUserId(userId);
            bet.setRoundId(round.getId());
            bet.setSelectionType(item.selectionType());
            bet.setSelectedNumber(item.selectedNumber());
            bet.setStakeMinor(item.stakeMinor());
            BigDecimal displayMultiplier = payoutCalculator.resolveMaxDisplayMultiplier(
                    item.selectionType(), config.multipliers());
            bet.setMultiplier(displayMultiplier);
            bet.setStatus(BetStatus.PENDING);
            bet.setPayoutMinor(0L);
            bet.setClientBetId(request.clientBetId());
            pendingBets.add(bet);
        }

        String betRef = pendingBets.stream()
                .map(Bet::getBetNumber)
                .collect(Collectors.joining(","));

        Wallet updatedWallet = walletService.debitForBet(
                userId,
                totalStake,
                betRef,
                "BET:" + userId + ":" + request.clientBetId()
        );

        long balanceAfter = updatedWallet.getAvailableBalanceMinor();
        long balanceBefore = balanceAfter + totalStake;

        List<Bet> savedBets = new ArrayList<>();
        for (Bet bet : pendingBets) {
            bet.setWalletBalanceBeforeMinor(balanceBefore);
            bet.setWalletBalanceAfterMinor(balanceAfter);
            savedBets.add(betRepository.save(bet));
        }

        eventPublisher.publishAdminEvent("BET_PLACED", Map.of(
                "roundId", round.getId().toString(),
                "gameMode", round.getGameMode().name(),
                "periodNumber", round.getPeriodNumber(),
                "userId", userId.toString(),
                "totalStakeMinor", totalStake,
                "betCount", savedBets.size()
        ));

        eventPublisher.publishUserEvent(userId, new UserEventMessage(
                "BET_ACCEPTED",
                userId,
                updatedWallet.getAvailableBalanceMinor(),
                Map.of(
                        "roundId", round.getId(),
                        "periodNumber", round.getPeriodNumber(),
                        "totalStakeMinor", totalStake,
                        "count", savedBets.size()
                ),
                now
        ));

        eventPublisher.publishUserEvent(userId, new UserEventMessage(
                "BALANCE_UPDATED",
                userId,
                updatedWallet.getAvailableBalanceMinor(),
                Map.of("reason", "BET_DEBIT"),
                now
        ));

        return new PlaceBetResponse(
                round.getId(),
                request.clientBetId(),
                totalStake,
                updatedWallet.getAvailableBalanceMinor(),
                savedBets.stream().map(b -> BetResponse.from(b, round)).toList()
        );
    }

    private String generateUniqueBetNumber(Instant now) {
        String datePart = BET_DATE_FMT.format(now);
        StringBuilder code = new StringBuilder(6);
        for (int i = 0; i < 6; i++) {
            code.append(BET_ID_ALPHABET.charAt(BET_ID_RNG.nextInt(BET_ID_ALPHABET.length())));
        }
        return "BET-" + datePart + "-" + code;
    }

    @Transactional(readOnly = true)
    public PageResponse<BetResponse> getMyHistory(UUID userId, int page, int size) {
        int safeSize = Math.min(Math.max(size, 1), 100);
        var betPage = betRepository.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(Math.max(page, 0), safeSize));
        Set<UUID> roundIds = betPage.getContent().stream().map(Bet::getRoundId).collect(Collectors.toSet());
        Map<UUID, Round> roundsById = roundRepository.findAllById(roundIds).stream()
                .collect(Collectors.toMap(Round::getId, r -> r));

        return PageResponse.from(betPage.map(b -> BetResponse.from(b, roundsById.get(b.getRoundId()))));
    }

    @Transactional(readOnly = true)
    public List<BetResponse> getMyActiveBets(UUID userId) {
        List<Bet> active = betRepository.findByUserIdAndStatusOrderByCreatedAtDesc(userId, BetStatus.PENDING);
        Set<UUID> roundIds = active.stream().map(Bet::getRoundId).collect(Collectors.toSet());
        Map<UUID, Round> roundsById = roundRepository.findAllById(roundIds).stream()
                .collect(Collectors.toMap(Round::getId, r -> r));

        return active.stream().map(b -> BetResponse.from(b, roundsById.get(b.getRoundId()))).toList();
    }
}
