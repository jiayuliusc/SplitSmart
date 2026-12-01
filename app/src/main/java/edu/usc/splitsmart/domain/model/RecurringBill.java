package edu.usc.splitsmart.domain.model;

import java.time.Instant;
import java.time.LocalDate;

/** The next due date is nullable when the schedule has no eligible occurrence. */
public record RecurringBill(
        String billId,
        String groupId,
        String creatorId,
        ExpenseDraft defaultDraft,
        RecurrenceFrequency frequency,
        LocalDate anchorDate,
        String timeZone,
        RecurringBillState state,
        long templateVersion,
        LocalDate nextDueDate,
        LocalDate today,
        int dueCount,
        Instant createdAt,
        Instant updatedAt) { }
