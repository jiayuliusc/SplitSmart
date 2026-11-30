package edu.usc.splitsmart.presentation.reminders;

import androidx.lifecycle.*;
import java.util.*;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.PaymentReminder;
import edu.usc.splitsmart.presentation.common.FeatureViewModel;
import edu.usc.splitsmart.service.ReminderService;

public final class RemindersViewModel extends FeatureViewModel {
    public final MutableLiveData<List<PaymentReminder>> rows = new MutableLiveData<>(List.of());
    public final MutableLiveData<Boolean> loaded = new MutableLiveData<>(false);
    private final ReminderService reminders;
    private String viewer;
    private boolean active;
    private int generation;
    public RemindersViewModel(SavedStateHandle saved, ReminderService reminders) { super(saved); this.reminders = reminders; }
    public void activate(String uid) {
        if (active && Objects.equals(viewer, uid)) return;
        if (!Objects.equals(viewer, uid)) { rows.setValue(List.of()); loaded.setValue(false); }
        bindUser(uid); viewer = uid; active = true; refresh();
    }
    public void refresh() {
        if (!active || isBusy() || pending()) return;
        int read = ++generation; start();
        track(reminders.received(new Callback<>() {
            @Override public void onSuccess(ReadResult<List<PaymentReminder>> result) {
                if (!current(read)) return;
                rows.setValue(result.value()); loaded.setValue(true); done("");
            }
            @Override public void onError(AppError error) { if (current(read)) failed(error); }
        }));
    }
    public void setRead(PaymentReminder reminder) {
        if (!active || isBusy() || pending() || !Objects.equals(viewer, reminder.recipientId())) return;
        intent("read", reminder.reminderId(), Boolean.toString(!reminder.isRead())); retry();
    }
    public void retry() {
        if (!active || isBusy()) return;
        if (!pending()) { refresh(); return; }
        int attempt = ++generation; start();
        var input = values();
        track(reminders.setRead(input.get(0), Boolean.parseBoolean(input.get(1)), requestId(), new Callback<>() {
            @Override public void onSuccess(MutationResult<PaymentReminder> result) {
                if (!current(attempt)) return;
                done(""); refresh();
            }
            @Override public void onError(AppError error) { if (current(attempt)) failed(error); }
        }));
    }
    private boolean current(int attempt) { return active && attempt == generation; }
    public void pause() { active = false; ++generation; cancelOperations(); }
    /** Hide private rows during profile revalidation without discarding an ambiguous write. */
    public void hide() { pause(); rows.setValue(List.of()); loaded.setValue(false); }
    public void clear() { hide(); resolved(); viewer = null; }
}
