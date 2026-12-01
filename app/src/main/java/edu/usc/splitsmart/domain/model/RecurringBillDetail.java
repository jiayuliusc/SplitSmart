package edu.usc.splitsmart.domain.model;

import java.util.List;

public record RecurringBillDetail(
        long revision, RecurringBill bill, List<RecurringOccurrence> occurrences, String nextCursor) {
    public RecurringBillDetail {
        occurrences = List.copyOf(occurrences);
    }
}
