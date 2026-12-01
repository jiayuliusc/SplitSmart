package edu.usc.splitsmart.presentation.recurring;

import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.SavedStateHandle;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.presentation.common.FeatureViewModel;
import edu.usc.splitsmart.presentation.expenses.ExpenseIntent;
import edu.usc.splitsmart.service.RecurringBillService;
import edu.usc.splitsmart.service.GroupUpdatesService;
import java.time.LocalDate;
import java.util.*;
import java.util.function.Consumer;

/** Server-backed schedule pages and immutable, account-scoped mutation retries. */
public final class RecurringViewModel extends FeatureViewModel {
    final MutableLiveData<List<RecurringBill>> bills = new MutableLiveData<>(List.of());
    final MutableLiveData<RecurringBillDetail> detail = new MutableLiveData<>();
    final MutableLiveData<String> completed = new MutableLiveData<>();
    final MutableLiveData<Boolean> denied = new MutableLiveData<>(false);
    final String groupId, billId;
    private final RecurringBillService service;
    private String cursor = "";
    private long generation;
    private long listRevision = -1;
    private long requestedRevision = -1, watchGeneration;
    private GroupObservation observation;
    private GroupUpdatesService updates;
    boolean fresh;
    public RecurringViewModel(SavedStateHandle state, RecurringBillService service, String groupId, String billId) {
        super(state); this.service = service; this.groupId = groupId; this.billId = billId;
        String scope = groupId + "/" + (billId == null ? "" : billId);
        String prior = state.get("scheduleScope");
        if (prior != null && !prior.equals(scope)) {
            resolved();
            for (String key : new HashSet<>(state.keys())) if (key.startsWith("draft:")) state.remove(key);
        }
        state.set("scheduleScope", scope);
    }
    void activate(GroupUpdatesService source) {
        updates = source;
        refresh();
    }
    void pause() {
        ++watchGeneration;
        if (observation != null) observation.cancel();
        observation = null; updates = null; requestedRevision = -1;
    }
    private void subscribe() {
        if (updates == null || observation != null) return;
        long token = ++watchGeneration;
        observation = updates.observe(groupId, new GroupRevisionObserver() {
            public void onRevision(long revision) {
                if (token != watchGeneration || !currentAccount()) return;
                requestedRevision = Math.max(requestedRevision, revision);
                reloadIfNewer();
            }
            public void onError(AppError failure) {
                if (token != watchGeneration) return;
                ++watchGeneration; observation = null;
                if (definitive(failure)) cancelOperations();
                readFailed(failure);
            }
        });
    }
    private boolean currentAccount() {
        return observation == null || observation.isCurrent(saved.get("scopeUid"));
    }
    private void reloadIfNewer() {
        if (updates != null && requestedRevision > revision() && !isBusy() && !pending()) refresh();
    }
    long revision() {
        return billId == null ? listRevision : detail.getValue() == null ? -1 : detail.getValue().revision();
    }
    public void refresh() { read(""); }
    public void more() { if (!cursor.isEmpty()) read(cursor); }
    boolean hasMore() { return !cursor.isEmpty(); }
    private void read(String page) {
        if (isBusy()) return;
        long token = ++generation;
        fresh = false; start(); subscribe();
        if (billId == null) track(service.list(groupId, page, readResult(token, result -> {
            if (!page.isEmpty() && listRevision != result.revision()) {
                refresh(); return;
            }
            listRevision = result.revision();
            List<RecurringBill> rows = new ArrayList<>(page.isEmpty() ? List.of() : bills.getValue());
            rows.addAll(result.bills()); cursor = result.nextCursor(); bills.setValue(List.copyOf(rows));
        })));
        else track(service.detail(groupId, billId, page, readResult(token, result -> {
            if (!page.isEmpty() && detail.getValue() != null && detail.getValue().revision() != result.revision()) {
                busy.setValue(false); refresh(); return;
            }
            List<RecurringOccurrence> history = new ArrayList<>(page.isEmpty() ? List.of() : detail.getValue().occurrences());
            history.addAll(result.occurrences()); cursor = result.nextCursor();
            detail.setValue(new RecurringBillDetail(result.revision(), result.bill(), history, cursor));
        })));
    }
    private <T> Callback<ReadResult<T>> readResult(long token, Consumer<T> apply) {
        return new Callback<>() {
            public void onSuccess(ReadResult<T> result) {
                if (generation != token) return;
                if (!currentAccount()) return;
                fresh = true; denied.setValue(false); busy.setValue(false); apply.accept(result.value());
                if (generation == token) reloadIfNewer();
            }
            public void onError(AppError failure) {
                if (generation != token) return;
                readFailed(failure);
            }
        };
    }
    static boolean definitive(AppError failure) {
        return switch (failure.code()) {
            case PERMISSION_DENIED, UNAUTHENTICATED, NOT_FOUND, GROUP_DELETING -> true;
            default -> false;
        };
    }
    private void readFailed(AppError failure) {
        fresh = false;
        if (definitive(failure)) {
            // The authenticated scope has closed; the server receipt still protects an applied mutation.
            resolved();
            cursor = ""; listRevision = -1; bills.setValue(List.of()); detail.setValue(null); denied.setValue(true);
        }
        busy.setValue(false); error.setValue(failure); message.setValue(failure.message());
    }
    boolean creator() {
        RecurringBillDetail current = detail.getValue();
        return fresh && current != null && current.bill().creatorId().equals(saved.get("scopeUid"))
            && current.bill().state() != RecurringBillState.ENDED;
    }
    public void create(ExpenseDraft draft, LocalDate date, RecurrenceFrequency frequency, String zone, long revision) {
        if (!saved.contains("scopeUid") || billId != null) return;
        begin("CREATE", draft, date, frequency.name(), zone, 0, revision);
    }
    void act(String action, LocalDate date, ExpenseDraft draft) {
        if (!creator()) return;
        RecurringBillDetail current = detail.getValue();
        if (date != null && (!date.equals(current.bill().nextDueDate()) || current.bill().dueCount() == 0)) return;
        begin(action, draft, date, null, null, current.bill().templateVersion(), current.revision());
    }
    private void begin(String action, ExpenseDraft draft, LocalDate date, String frequency, String zone,
                       long version, long revision) {
        if (pending() || isBusy() || !currentAccount() || Boolean.TRUE.equals(denied.getValue())) return;
        List<String> payload = new ArrayList<>(Arrays.asList(frequency, zone, Long.toString(version)));
        payload.addAll(new ExpenseIntent(action, revision, billId, date, draft).save());
        intent(action, payload.toArray(new String[0])); retry();
    }
    public void retry() {
        if (isBusy() || !pending() || !currentAccount() || Boolean.TRUE.equals(denied.getValue())) return;
        List<String> fields = values();
        ExpenseIntent input = ExpenseIntent.restore(fields.subList(3, fields.size()));
        long version = Long.parseLong(fields.get(2)), revision = input.revision();
        String key = requestId(), action = operation();
        long token = ++generation;
        start();
        switch (action) {
            case "CREATE" -> track(service.create(groupId, input.draft(), input.date(), RecurrenceFrequency.valueOf(fields.get(0)),
                fields.get(1), revision, key, mutation(token, action)));
            case "UPDATE" -> track(service.update(groupId, billId, input.draft(), version, revision, key, mutation(token, action)));
            case "PREPARE" -> track(service.prepare(groupId, billId, input.date(), version, revision, key, mutation(token, action)));
            case "SKIP" -> track(service.skip(groupId, billId, input.date(), version, revision, key, mutation(token, action)));
            case "POST" -> track(service.post(groupId, billId, input.date(), input.draft(), version, revision, key, mutation(token, action)));
            case "PAUSE", "RESUME", "END" -> track(service.setState(groupId, billId, action, version, revision, key, mutation(token, action)));
            default -> throw new IllegalStateException("Unknown schedule action");
        }
    }
    private <T> Callback<MutationResult<T>> mutation(long token, String action) {
        return new Callback<>() {
            public void onSuccess(MutationResult<T> result) {
                if (token != generation) return;
                if (result.value() instanceof RecurringOccurrence occurrence) editDraft("preparedDate", occurrence.scheduledDate().toString());
                if (result.value() instanceof Expense expense) editDraft("postedExpense", expense.expenseId());
                fresh = false; done(""); completed.setValue(action);
                if (generation == token) reloadIfNewer();
            }
            public void onError(AppError failure) {
                if (token != generation) return;
                boolean conflict = failure.code() == ErrorCode.CONFLICT;
                if (conflict) fresh = false;
                failed(failure);
                if (definitive(failure)) readFailed(failure);
                else if (conflict && updates != null) refresh();
                else reloadIfNewer();
                message.setValue(failure.message());
            }
        };
    }
    @Override public void cancelOperations() {
        generation++; fresh = false; super.cancelOperations();
    }
    @Override public void bindUser(String uid) {
        String previous = saved.get("scopeUid");
        super.bindUser(uid);
        if (previous != null && !previous.equals(uid)) clearAccess();
    }
    @Override protected void onCleared() { pause(); super.onCleared(); }
    void clearAccess() {
        pause(); cancelOperations(); cursor = ""; listRevision = -1;
        bills.setValue(List.of()); detail.setValue(null); completed.setValue(null);
        error.setValue(null); message.setValue("");
    }
}
