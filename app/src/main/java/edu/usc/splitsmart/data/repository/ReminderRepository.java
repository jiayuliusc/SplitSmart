package edu.usc.splitsmart.data.repository;

import java.util.List;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.PaymentReminder;

public interface ReminderRepository {
    AsyncOperation send(String groupId, String recipientId, long revision, String requestId, Callback<MutationResult<PaymentReminder>> callback);
    AsyncOperation received(Callback<ReadResult<List<PaymentReminder>>> callback);
    AsyncOperation setRead(String reminderId, boolean isRead, String requestId, Callback<MutationResult<PaymentReminder>> callback);
}
