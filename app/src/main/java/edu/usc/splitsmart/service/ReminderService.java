package edu.usc.splitsmart.service;

import java.util.List;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.PaymentReminder;

/** Reminder operations use fresh server data and the current authenticated account. */
public interface ReminderService {
    AsyncOperation send(String groupId, String recipientId, long revision, String requestId, Callback<MutationResult<PaymentReminder>> callback);
    AsyncOperation received(Callback<ReadResult<List<PaymentReminder>>> callback);
    AsyncOperation setRead(String reminderId, boolean isRead, String requestId, Callback<MutationResult<PaymentReminder>> callback);
}
