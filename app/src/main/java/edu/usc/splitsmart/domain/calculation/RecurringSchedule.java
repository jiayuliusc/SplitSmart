package edu.usc.splitsmart.domain.calculation;

import edu.usc.splitsmart.domain.model.RecurrenceFrequency;

import java.time.LocalDate;
import java.util.List;

public final class RecurringSchedule {
    private RecurringSchedule() { }

    public static LocalDate dateAt(LocalDate anchor, RecurrenceFrequency frequency, long index) {
        if (index < 0) throw new IllegalArgumentException("Occurrence index must be nonnegative");
        return switch (frequency) {
            case WEEKLY -> anchor.plusWeeks(index);
            case MONTHLY -> anchor.plusMonths(index);
        };
    }

    public static List<LocalDate> preview(LocalDate anchor, RecurrenceFrequency frequency) {
        return List.of(dateAt(anchor, frequency, 0), dateAt(anchor, frequency, 1), dateAt(anchor, frequency, 2));
    }
}
