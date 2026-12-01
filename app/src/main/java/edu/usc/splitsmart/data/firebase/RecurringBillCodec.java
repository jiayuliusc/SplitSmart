package edu.usc.splitsmart.data.firebase;

import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.domain.validation.ExpenseValidation;

import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

final class RecurringBillCodec {
    private RecurringBillCodec() { }

    static RecurringBillPage page(Object value) {
        Map<?, ?> data = IdentityCodec.map(value);
        IdentityCodec.version(data);
        List<RecurringBill> bills = new ArrayList<>();
        for (Object row : rows(data, "bills")) bills.add(bill(row));
        return new RecurringBillPage(IdentityCodec.revision(data.get("revision")), bills,
                IdentityCodec.string(data, "nextCursor"));
    }

    static RecurringBillDetail detail(Object value) {
        Map<?, ?> data = IdentityCodec.map(value);
        IdentityCodec.version(data);
        List<RecurringOccurrence> occurrences = new ArrayList<>();
        for (Object row : rows(data, "occurrences")) occurrences.add(occurrence(row));
        return new RecurringBillDetail(IdentityCodec.revision(data.get("revision")), bill(data.get("bill")),
                occurrences, IdentityCodec.string(data, "nextCursor"));
    }

    static RecurringBill bill(Object value) {
        Map<?, ?> data = IdentityCodec.map(value);
        long dueCount = IdentityCodec.integer(data.get("dueCount"));
        if (dueCount < 0 || dueCount > 1000) throw new IllegalArgumentException("Invalid due count");
        // The server validates IANA names and can have newer time-zone data than the device.
        String zone = IdentityCodec.string(data, "timeZone");
        if (zone.trim().isEmpty() || zone.length() > 128) throw new IllegalArgumentException("Invalid time zone");
        return new RecurringBill(id(data, "billId"), id(data, "groupId"), id(data, "creatorId"),
                draft(data.get("defaultDraft")),
                RecurrenceFrequency.valueOf(IdentityCodec.string(data, "frequency")), date(data, "anchorDate"),
                zone, RecurringBillState.valueOf(IdentityCodec.string(data, "state")),
                IdentityCodec.revision(data.get("templateVersion")),
                data.containsKey("nextDueDate") ? date(data, "nextDueDate") : null, date(data, "today"),
                (int) dueCount, IdentityCodec.time(data.get("createdAt")), IdentityCodec.time(data.get("updatedAt")));
    }

    static RecurringOccurrence occurrence(Object value) {
        Map<?, ?> data = IdentityCodec.map(value);
        OccurrenceState state = OccurrenceState.valueOf(IdentityCodec.string(data, "state"));
        String expenseId = data.containsKey("expenseId") ? id(data, "expenseId") : null;
        Object deleted = data.get("expenseDeleted");
        if (data.containsKey("expenseDeleted") && !(deleted instanceof Boolean)) {
            throw new IllegalArgumentException("Invalid expense deletion flag");
        }
        boolean expenseDeleted = Boolean.TRUE.equals(deleted);
        if ((state == OccurrenceState.POSTED) != (expenseId != null) || (expenseDeleted && expenseId == null)) {
            throw new IllegalArgumentException("Invalid occurrence expense link");
        }
        return new RecurringOccurrence(date(data, "scheduledDate"), draft(data.get("defaultDraft")),
                state, expenseId, expenseDeleted, IdentityCodec.revision(data.get("templateVersion")));
    }

    private static ExpenseDraft draft(Object value) {
        Map<?, ?> data = IdentityCodec.map(value);
        List<SplitInput> inputs = new ArrayList<>();
        for (Object row : rows(data, "splitInputs")) {
            Map<?, ?> input = IdentityCodec.map(row);
            Long amount = input.containsKey("amountCents") ? ExpenseCodec.cents(input, true) : null;
            Integer basisPoints = input.containsKey("basisPoints")
                    ? Math.toIntExact(IdentityCodec.integer(input.get("basisPoints"))) : null;
            inputs.add(new SplitInput(id(input, "participantId"), amount, basisPoints));
        }
        ExpenseDraft draft = new ExpenseDraft(IdentityCodec.string(data, "title"), ExpenseCodec.cents(data, false),
                id(data, "payerId"), IdentityCodec.ids(data.get("participantIds")),
                SplitMethod.valueOf(IdentityCodec.string(data, "splitMethod")),
                Category.valueOf(IdentityCodec.string(data, "category")), IdentityCodec.optional(data, "note"), inputs);
        if (ExpenseValidation.expense(draft) != null) throw new IllegalArgumentException("Invalid saved draft");
        return draft;
    }

    private static List<?> rows(Map<?, ?> data, String key) {
        if (!(data.get(key) instanceof List<?> values)) throw new IllegalArgumentException("Invalid " + key);
        return values;
    }

    private static String id(Map<?, ?> data, String key) {
        String value = IdentityCodec.string(data, key);
        if (value.trim().isEmpty()) throw new IllegalArgumentException("Invalid " + key);
        return value;
    }

    private static LocalDate date(Map<?, ?> data, String key) {
        String value = IdentityCodec.string(data, key);
        if (!value.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || value.startsWith("0000")) {
            throw new IllegalArgumentException("Invalid " + key);
        }
        try {
            return LocalDate.parse(value);
        } catch (DateTimeException cause) {
            throw new IllegalArgumentException("Invalid " + key, cause);
        }
    }
}
