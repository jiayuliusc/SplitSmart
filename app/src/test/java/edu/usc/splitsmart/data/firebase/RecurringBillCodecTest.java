package edu.usc.splitsmart.data.firebase;

import edu.usc.splitsmart.domain.model.OccurrenceState;
import edu.usc.splitsmart.domain.model.RecurringBillState;
import org.junit.Test;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.Assert.*;

public final class RecurringBillCodecTest {
    private static Map<String, Object> draft() {
        return new HashMap<>(Map.of(
                "title", "Rent", "amountCents", "300",
                "payerId", "alice", "participantIds", List.of("alice", "bob"),
                "splitMethod", "EXACT", "category", "HOUSING",
                "splitInputs", List.of(Map.of("participantId", "alice", "amountCents", "0"),
                        Map.of("participantId", "bob", "amountCents", "300"))));
    }

    private static Map<String, Object> bill() {
        Map<String, Object> bill = new HashMap<>();
        bill.put("billId", "rent");
        bill.put("groupId", "apartment");
        bill.put("creatorId", "alice");
        bill.put("defaultDraft", draft());
        bill.put("frequency", "MONTHLY");
        bill.put("anchorDate", "2024-01-31");
        bill.put("timeZone", "America/Los_Angeles");
        bill.put("state", "PAUSED");
        bill.put("templateVersion", "2");
        bill.put("today", "2024-02-29");
        bill.put("dueCount", 0);
        bill.put("createdAt", Map.of("seconds", 123, "nanoseconds", 1000));
        bill.put("updatedAt", bill.get("createdAt"));
        return bill;
    }

    @Test public void listDecodesPausedBillAndPreservesExactSplitDraft() {
        var page = RecurringBillCodec.page(Map.of(
                "schemaVersion", 1, "revision", "3", "bills", List.of(bill()), "nextCursor", "continue"));
        assertEquals(3, page.revision());
        assertEquals("continue", page.nextCursor());
        var paused = page.bills().get(0);
        assertEquals(RecurringBillState.PAUSED, paused.state());
        assertEquals(LocalDate.of(2024, 2, 29), paused.today());
        assertNull(paused.nextDueDate());
        assertEquals(draft(), ExpenseCodec.wireDraft(paused.defaultDraft()));
        assertThrows(UnsupportedOperationException.class, () -> page.bills().clear());
    }

    @Test public void detailDecodesDeletedExpenseLink() {
        var posted = Map.of("scheduledDate", "2024-01-31", "state", "POSTED", "expenseId", "expense",
                "expenseDeleted", true, "templateVersion", "1", "defaultDraft", draft());
        var response = Map.of("schemaVersion", 1, "revision", "3", "bill", bill(),
                "occurrences", List.of(posted), "nextCursor", "");
        var detail = RecurringBillCodec.detail(response);
        var occurrence = detail.occurrences().get(0);
        assertEquals(OccurrenceState.POSTED, occurrence.state());
        assertEquals("expense", occurrence.expenseId());
        assertTrue(occurrence.expenseDeleted());
        assertThrows(UnsupportedOperationException.class, () -> detail.occurrences().clear());
    }

    @Test public void rejectsInvalidCalendarCountAndRevision() {
        var malformed = bill();
        malformed.put("today", "2024-02-30");
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.bill(malformed));
        malformed.put("today", "2024-02-29");
        malformed.put("dueCount", 1001);
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.bill(malformed));
        malformed.put("dueCount", 0);
        malformed.put("templateVersion", "02");
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.bill(malformed));
    }

    @Test public void preservesServerTimeZoneWithoutConsultingTheDeviceDatabase() {
        var wire = bill();
        // The server can know an IANA name that has yet to reach the device's time-zone database.
        wire.put("timeZone", "America/Coyhaique");
        assertEquals("America/Coyhaique", RecurringBillCodec.bill(wire).timeZone());
    }

    @Test public void rejectsBlankAndOversizedTimeZoneNames() {
        var malformed = bill();
        malformed.put("timeZone", " ");
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.bill(malformed));
        malformed.put("timeZone", new String(new char[129]).replace('\0', 'A'));
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.bill(malformed));
    }

    @Test public void rejectsWrongSchemaAndNonCanonicalCents() {
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.page(
                Map.of("schemaVersion", 2, "revision", "3", "bills", List.of(), "nextCursor", "")));
        var malformed = bill();
        var badDraft = draft();
        badDraft.put("amountCents", "0300");
        malformed.put("defaultDraft", badDraft);
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.bill(malformed));
    }

    @Test public void rejectsMalformedExpenseDeletionFlag() {
        var malformed = Map.of("scheduledDate", "2024-01-31", "state", "POSTED", "expenseId", "expense",
                "expenseDeleted", "true", "templateVersion", "1", "defaultDraft", draft());
        assertThrows(IllegalArgumentException.class, () -> RecurringBillCodec.occurrence(malformed));
    }
}
