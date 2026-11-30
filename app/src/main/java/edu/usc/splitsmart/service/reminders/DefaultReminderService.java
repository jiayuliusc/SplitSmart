package edu.usc.splitsmart.service.reminders;

import java.util.List;
import edu.usc.splitsmart.data.repository.ReminderRepository;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.PaymentReminder;
import edu.usc.splitsmart.service.ReminderService;

public final class DefaultReminderService implements ReminderService {
    private final ReminderRepository repository;
    public DefaultReminderService(ReminderRepository repository) { this.repository = repository; }
    @Override public AsyncOperation send(String groupId, String recipientId, long revision, String requestId, Callback<MutationResult<PaymentReminder>> callback) {
        return repository.send(groupId, recipientId, revision, requestId, callback);
    }
    @Override public AsyncOperation received(Callback<ReadResult<List<PaymentReminder>>> callback) { return repository.received(callback); }
    @Override public AsyncOperation setRead(String reminderId, boolean isRead, String requestId, Callback<MutationResult<PaymentReminder>> callback) {
        return repository.setRead(reminderId, isRead, requestId, callback);
    }
}
