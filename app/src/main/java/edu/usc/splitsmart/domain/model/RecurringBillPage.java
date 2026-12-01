package edu.usc.splitsmart.domain.model;

import java.util.List;

public record RecurringBillPage(long revision, List<RecurringBill> bills, String nextCursor) {
    public RecurringBillPage {
        bills = List.copyOf(bills);
    }
}
