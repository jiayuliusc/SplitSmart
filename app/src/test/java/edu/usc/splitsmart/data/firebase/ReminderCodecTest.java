package edu.usc.splitsmart.data.firebase;

import org.junit.Test;
import java.util.*;
import static org.junit.Assert.*;

public class ReminderCodecTest {
    private Map<String, Object> reminder() {
        Map<String, Object> row = new HashMap<>();
        row.put("reminderId", "r"); row.put("senderId", "alice"); row.put("recipientId", "bob"); row.put("groupId", "g");
        row.put("senderName", "Alice"); row.put("groupName", "Apartment"); row.put("amountCents", "2500");
        row.put("currency", "USD"); row.put("isRead", false);
        row.put("createdAt", Map.of("seconds", 123, "nanoseconds", 1000)); row.put("updatedAt", row.get("createdAt"));
        return row;
    }
    @Test public void decodesHistoricalAmountAndExplicitState() {
        var rows = ReminderCodec.received(Map.of("schemaVersion", 1, "reminders", List.of(reminder())), "bob");
        assertEquals(2500, rows.get(0).amountCents()); assertEquals("Alice", rows.get(0).senderName());
        assertEquals("Apartment", rows.get(0).groupName()); assertFalse(rows.get(0).isRead());
        assertThrows(UnsupportedOperationException.class, () -> rows.clear());
    }
    @Test public void rejectsWrongAccountAndMalformedInbox() {
        assertThrows(IllegalArgumentException.class, () -> ReminderCodec.received(Map.of("schemaVersion", 1, "reminders", List.of(reminder())), "alice"));
        assertThrows(IllegalArgumentException.class, () -> ReminderCodec.received(Map.of("schemaVersion", 2, "reminders", List.of()), "bob"));
        assertThrows(IllegalArgumentException.class, () -> ReminderCodec.received(Map.of("schemaVersion", 1, "reminders", "invalid"), "bob"));
    }
    @Test public void rejectsMalformedAmountsCurrencyAndState() {
        for (String cents : List.of("0", "-1", "02500", "+2500", "9007199254740992")) {
            var row = reminder(); row.put("amountCents", cents);
            assertThrows(IllegalArgumentException.class, () -> ReminderCodec.reminder(row));
        }
        var row = reminder(); row.put("isRead", "false");
        assertThrows(IllegalArgumentException.class, () -> ReminderCodec.reminder(row));
        row.put("isRead", false); row.put("currency", "EUR");
        assertThrows(IllegalArgumentException.class, () -> ReminderCodec.reminder(row));
    }
}
