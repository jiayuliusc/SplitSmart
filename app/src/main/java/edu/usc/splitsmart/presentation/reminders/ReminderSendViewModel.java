package edu.usc.splitsmart.presentation.reminders;

import androidx.lifecycle.*;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.PaymentReminder;
import edu.usc.splitsmart.presentation.common.FeatureViewModel;
import edu.usc.splitsmart.service.ReminderService;

/** Keeps the exact send intent through rotation and ambiguous network failures. */
public final class ReminderSendViewModel extends FeatureViewModel {
    public final MutableLiveData<PaymentReminder> sent = new MutableLiveData<>();
    private final ReminderService reminders;
    private boolean active;
    private String viewer;
    private int generation;
    public ReminderSendViewModel(SavedStateHandle saved, ReminderService reminders) { super(saved); this.reminders = reminders; }
    public void activate(String uid) {
        if (!java.util.Objects.equals(viewer, uid)) { pause(); sent.setValue(null); }
        bindUser(uid); viewer = uid; active = true;
    }
    public void send(String groupId, String recipientId, long revision) {
        if (!active || isBusy() || pending()) return;
        intent("send", groupId, recipientId, Long.toString(revision)); retry();
    }
    public void retry() {
        if (!active || isBusy() || !pending()) return;
        int attempt = ++generation; start();
        var input = values();
        track(reminders.send(input.get(0), input.get(1), Long.parseLong(input.get(2)), requestId(), new Callback<>() {
            @Override public void onSuccess(MutationResult<PaymentReminder> result) {
                if (!active || attempt != generation) return;
                done(""); sent.setValue(result.value());
            }
            @Override public void onError(AppError error) { if (active && attempt == generation) failed(error); }
        }));
    }
    public void pause() { active = false; ++generation; cancelOperations(); }
    public void clear() { pause(); resolved(); sent.setValue(null); }
}
