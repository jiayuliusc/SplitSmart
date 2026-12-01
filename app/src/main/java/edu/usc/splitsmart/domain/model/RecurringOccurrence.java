package edu.usc.splitsmart.domain.model;

import java.time.LocalDate;

/** Only posted occurrences have an expense ID, even if that expense has since been deleted. */
public record RecurringOccurrence(
        LocalDate scheduledDate,
        ExpenseDraft defaultDraft,
        OccurrenceState state,
        String expenseId,
        boolean expenseDeleted,
        long templateVersion) { }
