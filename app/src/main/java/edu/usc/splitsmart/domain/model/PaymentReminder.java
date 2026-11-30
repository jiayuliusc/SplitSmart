package edu.usc.splitsmart.domain.model;

import java.time.Instant;
import java.util.Objects;

/** Immutable snapshot of the amount owed when a reminder was sent. */
public record PaymentReminder(String reminderId, String senderId, String recipientId, String groupId,
        String senderName, String groupName, long amountCents, String currency, boolean isRead,
        Instant createdAt, Instant updatedAt) {
    public PaymentReminder {
        Objects.requireNonNull(reminderId); Objects.requireNonNull(senderId); Objects.requireNonNull(recipientId);
        Objects.requireNonNull(groupId); Objects.requireNonNull(senderName); Objects.requireNonNull(groupName);
        Objects.requireNonNull(currency); Objects.requireNonNull(createdAt); Objects.requireNonNull(updatedAt);
    }
    @Override public String toString() { return "PaymentReminder[private message]"; }
}
