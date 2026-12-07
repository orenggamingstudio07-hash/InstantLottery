package com.instantlottery.bet;

import org.springframework.data.annotation.Id;
import org.springframework.data.mongodb.core.index.CompoundIndex;
import org.springframework.data.mongodb.core.index.CompoundIndexes;
import org.springframework.data.mongodb.core.index.Indexed;
import org.springframework.data.mongodb.core.mapping.Document;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Document(collection = "bets")
@CompoundIndexes({
        @CompoundIndex(name = "idx_bets_user_created", def = "{'userId': 1, 'createdAt': -1}"),
        @CompoundIndex(name = "idx_bets_round_status", def = "{'roundId': 1, 'status': 1}"),
        @CompoundIndex(name = "idx_bets_user_client_bet", def = "{'userId': 1, 'clientBetId': 1}")
})
public class Bet {

    @Id
    private UUID id = UUID.randomUUID();

    @Indexed(unique = true, sparse = true)
    private String betNumber;

    private UUID userId;

    private UUID roundId;

    private SelectionType selectionType;

    private Integer selectedNumber;

    private long stakeMinor;

    private BigDecimal multiplier;

    private BetStatus status = BetStatus.PENDING;

    private long payoutMinor = 0L;

    private String clientBetId;

    private Instant createdAt = Instant.now();

    private Instant settledAt;

    private Long walletBalanceBeforeMinor;

    private Long walletBalanceAfterMinor;

    private String ipAddress;

    private String deviceFingerprint;

    private boolean riskFlagged = false;

    private String riskReason;

    private String supportNote;

    public UUID getId() { return id; }
    public void setId(UUID id) { this.id = id; }
    public String getBetNumber() { return betNumber; }
    public void setBetNumber(String betNumber) { this.betNumber = betNumber; }
    public UUID getUserId() { return userId; }
    public void setUserId(UUID userId) { this.userId = userId; }
    public UUID getRoundId() { return roundId; }
    public void setRoundId(UUID roundId) { this.roundId = roundId; }
    public SelectionType getSelectionType() { return selectionType; }
    public void setSelectionType(SelectionType selectionType) { this.selectionType = selectionType; }
    public Integer getSelectedNumber() { return selectedNumber; }
    public void setSelectedNumber(Integer selectedNumber) { this.selectedNumber = selectedNumber; }
    public long getStakeMinor() { return stakeMinor; }
    public void setStakeMinor(long stakeMinor) { this.stakeMinor = stakeMinor; }
    public BigDecimal getMultiplier() { return multiplier; }
    public void setMultiplier(BigDecimal multiplier) { this.multiplier = multiplier; }
    public BetStatus getStatus() { return status; }
    public void setStatus(BetStatus status) { this.status = status; }
    public long getPayoutMinor() { return payoutMinor; }
    public void setPayoutMinor(long payoutMinor) { this.payoutMinor = payoutMinor; }
    public String getClientBetId() { return clientBetId; }
    public void setClientBetId(String clientBetId) { this.clientBetId = clientBetId; }
    public Instant getCreatedAt() { return createdAt; }
    public void setCreatedAt(Instant createdAt) { this.createdAt = createdAt; }
    public Instant getSettledAt() { return settledAt; }
    public void setSettledAt(Instant settledAt) { this.settledAt = settledAt; }
    public Long getWalletBalanceBeforeMinor() { return walletBalanceBeforeMinor; }
    public void setWalletBalanceBeforeMinor(Long walletBalanceBeforeMinor) { this.walletBalanceBeforeMinor = walletBalanceBeforeMinor; }
    public Long getWalletBalanceAfterMinor() { return walletBalanceAfterMinor; }
    public void setWalletBalanceAfterMinor(Long walletBalanceAfterMinor) { this.walletBalanceAfterMinor = walletBalanceAfterMinor; }
    public String getIpAddress() { return ipAddress; }
    public void setIpAddress(String ipAddress) { this.ipAddress = ipAddress; }
    public String getDeviceFingerprint() { return deviceFingerprint; }
    public void setDeviceFingerprint(String deviceFingerprint) { this.deviceFingerprint = deviceFingerprint; }
    public boolean isRiskFlagged() { return riskFlagged; }
    public void setRiskFlagged(boolean riskFlagged) { this.riskFlagged = riskFlagged; }
    public String getRiskReason() { return riskReason; }
    public void setRiskReason(String riskReason) { this.riskReason = riskReason; }
    public String getSupportNote() { return supportNote; }
    public void setSupportNote(String supportNote) { this.supportNote = supportNote; }
}
