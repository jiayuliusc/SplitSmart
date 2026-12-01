package edu.usc.splitsmart.presentation.reminders;

import androidx.arch.core.executor.*;
import androidx.lifecycle.SavedStateHandle;
import java.time.Instant;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.PaymentReminder;
import edu.usc.splitsmart.service.ReminderService;

public class ReminderViewModelTest {
    private final Fake service = new Fake();
    private final PaymentReminder reminder = new PaymentReminder("r", "alice", "bob", "g", "Alice", "Home", 2500, "USD", false, Instant.EPOCH, Instant.EPOCH);
    private static final AppError OFFLINE = new AppError(ErrorCode.UNAVAILABLE, "Offline", null, true);
    private static final class Fake implements ReminderService {
        final List<List<Object>> sends = new ArrayList<>(), reads = new ArrayList<>();
        Callback<MutationResult<PaymentReminder>> mutation;
        Callback<ReadResult<List<PaymentReminder>>> inbox;
        @Override public AsyncOperation send(String group, String recipient, long revision, String id, Callback<MutationResult<PaymentReminder>> cb) {
            sends.add(List.of(group, recipient, revision, id)); mutation = cb; return () -> { };
        }
        @Override public AsyncOperation received(Callback<ReadResult<List<PaymentReminder>>> cb) { inbox = cb; return () -> { }; }
        @Override public AsyncOperation setRead(String reminder, boolean read, String id, Callback<MutationResult<PaymentReminder>> cb) {
            reads.add(List.of(reminder, read, id)); mutation = cb; return () -> { };
        }
    }
    @Before public void setup() {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            @Override public void executeOnDiskIO(Runnable r) { r.run(); }
            @Override public void postToMainThread(Runnable r) { r.run(); }
            @Override public boolean isMainThread() { return true; }
        });
    }
    @After public void teardown() { ArchTaskExecutor.getInstance().setDelegate(null); }
    private SavedStateHandle copy(SavedStateHandle state) {
        Map<String, Object> values = new HashMap<>(); for (String key : state.keys()) values.put(key, state.get(key));
        return new SavedStateHandle(values);
    }
    @Test public void sendDeduplicatesTapsAndRestoresExactIntentAfterRotation() {
        SavedStateHandle state = new SavedStateHandle();
        var first = new ReminderSendViewModel(state, service); first.activate("alice"); first.send("g", "bob", 3);
        first.send("g", "bob", 9); assertEquals(1, service.sends.size());
        service.mutation.onError(OFFLINE); first.pause();
        var next = new ReminderSendViewModel(copy(state), service); next.activate("alice"); next.retry();
        assertEquals(service.sends.get(0), service.sends.get(1));
        service.mutation.onSuccess(new MutationResult<>((String) service.sends.get(1).get(3), null, reminder));
        assertFalse(next.pending()); assertEquals(reminder, next.sent.getValue());
    }
    @Test public void accountChangeDropsPendingSendAndIgnoresOldCallback() {
        var model = new ReminderSendViewModel(new SavedStateHandle(), service); model.activate("alice"); model.send("g", "bob", 3);
        var old = service.mutation; model.activate("bob");
        old.onSuccess(new MutationResult<>("old", null, reminder));
        assertNull(model.sent.getValue()); assertFalse(model.pending());
    }
    @Test public void conflictResolvesSendSoFreshInputGetsNewRequestId() {
        var model = new ReminderSendViewModel(new SavedStateHandle(), service); model.activate("alice"); model.send("g", "bob", 3);
        service.mutation.onError(new AppError(ErrorCode.CONFLICT, "Refresh", null, false));
        assertFalse(model.pending()); model.send("g", "bob", 4);
        assertNotEquals(service.sends.get(0).get(3), service.sends.get(1).get(3));
    }
    @Test public void readRetryIsExplicitAndRefreshCannotDiscardPendingMutation() {
        var model = new RemindersViewModel(new SavedStateHandle(), service); model.activate("bob");
        service.inbox.onSuccess(new ReadResult<>(List.of(reminder), ReadSource.SERVER)); model.setRead(reminder);
        assertEquals(true, service.reads.get(0).get(1)); service.mutation.onError(OFFLINE);
        model.refresh(); assertTrue(model.pending()); model.setRead(reminder); assertEquals(1, service.reads.size());
        model.retry(); assertEquals(service.reads.get(0), service.reads.get(1));
        service.mutation.onSuccess(new MutationResult<>((String) service.reads.get(1).get(2), null, reminder));
        service.inbox.onSuccess(new ReadResult<>(List.of(reminder), ReadSource.SERVER)); assertFalse(model.pending());
    }
    @Test public void refreshFailurePreservesVisibleRowsAndAccountChangeClearsThem() {
        var model = new RemindersViewModel(new SavedStateHandle(), service); model.activate("bob");
        service.inbox.onSuccess(new ReadResult<>(List.of(reminder), ReadSource.SERVER)); model.refresh();
        service.inbox.onError(OFFLINE); assertEquals(List.of(reminder), model.rows.getValue());
        model.refresh(); var old = service.inbox; model.clear(); model.activate("alice");
        old.onSuccess(new ReadResult<>(List.of(reminder), ReadSource.SERVER)); assertTrue(model.rows.getValue().isEmpty());
    }
    @Test public void profileRevalidationHidesContentButPreservesExactReadRetry() {
        SavedStateHandle saved = new SavedStateHandle();
        var model = new RemindersViewModel(saved, service); model.activate("bob");
        service.inbox.onSuccess(new ReadResult<>(List.of(reminder), ReadSource.SERVER)); model.setRead(reminder);
        service.mutation.onError(OFFLINE); model.hide();
        assertTrue(model.rows.getValue().isEmpty()); assertTrue(model.pending());
        var restored = new RemindersViewModel(copy(saved), service); restored.hide(); restored.activate("bob"); restored.retry();
        assertEquals(service.reads.get(0), service.reads.get(1));
    }
}
