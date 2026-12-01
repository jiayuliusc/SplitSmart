package edu.usc.splitsmart.data.firebase;

import java.util.*;
import edu.usc.splitsmart.data.repository.ReminderRepository;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.PaymentReminder;

public final class FirebaseReminderRepository implements ReminderRepository {
    private final FirebaseRepositoryContext context;
    public FirebaseReminderRepository(FirebaseRepositoryContext context) { this.context = context; }
    @Override public AsyncOperation send(String groupId, String recipientId, long revision, String requestId, Callback<MutationResult<PaymentReminder>> callback) {
        return context.call("sendPaymentReminder", Map.of("schemaVersion", 1, "requestId", requestId,
            "groupId", groupId, "recipientId", recipientId, "expectedRevision", Long.toString(revision)),
            value -> context.mutation(value, requestId, false, ReminderCodec::reminder), callback);
    }
    @Override public AsyncOperation received(Callback<ReadResult<List<PaymentReminder>>> callback) {
        String uid = context.scope.uid();
        return context.call("getReceivedReminders", Map.of("schemaVersion", 1),
            value -> new ReadResult<>(ReminderCodec.received(value, uid), ReadSource.SERVER), callback);
    }
    @Override public AsyncOperation setRead(String reminderId, boolean isRead, String requestId, Callback<MutationResult<PaymentReminder>> callback) {
        return context.call("setReminderReadState", Map.of("schemaVersion", 1, "requestId", requestId,
            "reminderId", reminderId, "isRead", isRead),
            value -> context.mutation(value, requestId, false, ReminderCodec::reminder), callback);
    }
}
