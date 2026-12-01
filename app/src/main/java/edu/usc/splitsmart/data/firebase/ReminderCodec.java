package edu.usc.splitsmart.data.firebase;

import java.util.*;
import edu.usc.splitsmart.domain.contract.ContractVersion;
import edu.usc.splitsmart.domain.model.PaymentReminder;

final class ReminderCodec {
    private ReminderCodec() { }
    static PaymentReminder reminder(Object value) {
        Map<?, ?> data = IdentityCodec.map(value);
        String cents = IdentityCodec.string(data, "amountCents");
        if (!cents.matches("[1-9][0-9]*")) throw new IllegalArgumentException("Invalid reminder amount");
        long amount = Long.parseLong(cents);
        if (amount > ContractVersion.MAX_ABSOLUTE_CENTS || !"USD".equals(data.get("currency")) ||
                !(data.get("isRead") instanceof Boolean isRead)) throw new IllegalArgumentException("Invalid reminder");
        return new PaymentReminder(IdentityCodec.string(data, "reminderId"), IdentityCodec.string(data, "senderId"),
            IdentityCodec.string(data, "recipientId"), IdentityCodec.string(data, "groupId"),
            IdentityCodec.string(data, "senderName"), IdentityCodec.string(data, "groupName"), amount, "USD", isRead,
            IdentityCodec.time(data.get("createdAt")), IdentityCodec.time(data.get("updatedAt")));
    }
    static List<PaymentReminder> received(Object value, String recipientId) {
        Map<?, ?> data = IdentityCodec.map(value); IdentityCodec.version(data);
        if (!(data.get("reminders") instanceof List<?> rows)) throw new IllegalArgumentException("Invalid inbox");
        List<PaymentReminder> result = new ArrayList<>();
        for (Object row : rows) {
            PaymentReminder reminder = reminder(row);
            if (!recipientId.equals(reminder.recipientId())) throw new IllegalArgumentException("Wrong recipient");
            result.add(reminder);
        }
        return List.copyOf(result);
    }
}
