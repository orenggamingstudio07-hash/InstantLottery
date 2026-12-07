package com.instantlottery.bet;

import com.instantlottery.game.GameModeCode;
import com.instantlottery.round.Round;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.UUID;

public record BetResponse(
        UUID betId,
        String betNumber,
        UUID roundId,
        GameModeCode gameMode,
        String periodNumber,
        SelectionType selectionType,
        Integer selectedNumber,
        long stakeMinor,
        BigDecimal multiplier,
        BetStatus status,
        long payoutMinor,
        Integer roundResultNumber,
        Instant createdAt,
        Instant settledAt
) {
    private static final DateTimeFormatter BET_DATE_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    public static BetResponse from(Bet bet, Round round) {
        String resolvedBetNumber = bet.getBetNumber();
        if (resolvedBetNumber == null || resolvedBetNumber.isBlank()) {
            String datePart = bet.getCreatedAt() != null
                    ? BET_DATE_FMT.format(bet.getCreatedAt())
                    : (round != null && round.getPeriodNumber() != null && round.getPeriodNumber().length() >= 8
                            ? round.getPeriodNumber().substring(0, 8)
                            : "00000000");
            String shortCode = bet.getId().toString().replace("-", "").substring(0, 6).toUpperCase();
            resolvedBetNumber = "BET-" + datePart + "-" + shortCode;
        }
        return new BetResponse(
                bet.getId(),
                resolvedBetNumber,
                bet.getRoundId(),
                round != null ? round.getGameMode() : null,
                round != null ? round.getPeriodNumber() : null,
                bet.getSelectionType(),
                bet.getSelectedNumber(),
                bet.getStakeMinor(),
                bet.getMultiplier(),
                bet.getStatus(),
                bet.getPayoutMinor(),
                round != null ? round.getResultNumber() : null,
                bet.getCreatedAt(),
                bet.getSettledAt()
        );
    }
}
