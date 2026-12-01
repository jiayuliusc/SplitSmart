package edu.usc.splitsmart.presentation.recurring;

import androidx.arch.core.executor.ArchTaskExecutor;
import androidx.arch.core.executor.TaskExecutor;
import androidx.lifecycle.SavedStateHandle;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.service.RecurringBillService;
import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.*;
import org.junit.*;
import static org.junit.Assert.*;

public class RecurringViewModelTest {
    private final List<Object[]> writes = new ArrayList<>();
    private Callback<?> pending;
    private final SavedStateHandle state = new SavedStateHandle();
    @Before public void setup() {
        ArchTaskExecutor.getInstance().setDelegate(new TaskExecutor() {
            public boolean isMainThread() { return true; }
            public void executeOnDiskIO(Runnable action) { action.run(); }
            public void postToMainThread(Runnable action) { action.run(); }
        });
    }
    @After public void teardown() { ArchTaskExecutor.getInstance().setDelegate(null); }
    private RecurringViewModel model() { return model("g"); }
    private RecurringViewModel model(String group) {
        RecurringBillService service = (RecurringBillService) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{RecurringBillService.class}, (proxy, method, args) -> {
                assertEquals("create", method.getName()); writes.add(args);
                pending = (Callback<?>) args[args.length - 1];
                return (AsyncOperation) () -> {};
            });
        return new RecurringViewModel(state, service, group, null);
    }
    private void submit(RecurringViewModel vm) {
        vm.create(new ExpenseDraft("Power", 112, "a", List.of("a"), SplitMethod.EQUAL, Category.OTHER,
            null, List.of()), LocalDate.of(2026, 2, 1), RecurrenceFrequency.MONTHLY, "America/New_York", 7);
    }
    @Test public void ambiguousCreateRetainsExactInputAndIdentityAcrossRecreation() {
        RecurringViewModel first = model(); first.bindUser("a"); submit(first);
        pending.onError(new AppError(ErrorCode.UNAVAILABLE, "Retry", null, true));
        RecurringViewModel restored = model(); restored.bindUser("a"); restored.retry();
        assertArrayEquals(Arrays.copyOf(writes.get(0), 7), Arrays.copyOf(writes.get(1), 7));
    }
    @Test public void immutableIntentIsNeverReplayedInAnotherGroup() {
        RecurringViewModel first = model(); first.bindUser("a"); submit(first);
        pending.onError(new AppError(ErrorCode.UNAVAILABLE, "Retry", null, true));
        RecurringViewModel scoped = model("other"); scoped.bindUser("a"); scoped.retry();
        assertEquals(1, writes.size()); assertFalse(scoped.pending());
    }
    @Test public void definitiveConflictPreservesUserInputAndNextSubmissionGetsNewId() {
        RecurringViewModel vm = model(); vm.bindUser("a"); vm.editDraft("date", "2026-02-01");
        submit(vm); pending.onError(new AppError(ErrorCode.CONFLICT, "Refresh", null, false));
        assertFalse(vm.pending()); assertEquals("2026-02-01", vm.draft("date", ""));
        submit(vm); assertNotEquals(writes.get(0)[6], writes.get(1)[6]);
    }
    @SuppressWarnings("unchecked")
    @Test public void newRevisionDuringReadReloadsAndDefinitiveLossClearsPriorPage() {
        List<Callback<ReadResult<RecurringBillPage>>> reads = new ArrayList<>();
        GroupRevisionObserver[] observer = new GroupRevisionObserver[1];
        RecurringBillService service = (RecurringBillService) Proxy.newProxyInstance(getClass().getClassLoader(),
            new Class<?>[]{RecurringBillService.class}, (proxy, method, args) -> {
                assertEquals("list", method.getName());
                reads.add((Callback<ReadResult<RecurringBillPage>>) args[2]);
                return (AsyncOperation) () -> {};
            });
        RecurringViewModel vm = new RecurringViewModel(state, service, "g", null); vm.bindUser("a");
        vm.activate((id, listener) -> {
            observer[0] = listener;
            return new GroupObservation() {
                public void cancel() {}
                public boolean isCurrent(String uid) { return uid.equals("a"); }
            };
        });
        observer[0].onRevision(4);
        assertEquals(1,reads.size());
        LocalDate date = LocalDate.of(2026,2,1);
        ExpenseDraft draft = new ExpenseDraft("Power",112,"a",List.of("a","b"),SplitMethod.EQUAL,Category.OTHER,null,List.of());
        RecurringBill bill = new RecurringBill("bill","g","a",draft,RecurrenceFrequency.MONTHLY,date,"UTC",
            RecurringBillState.ACTIVE,1,date,date,1,java.time.Instant.EPOCH,java.time.Instant.EPOCH);
        reads.get(0).onSuccess(new ReadResult<>(new RecurringBillPage(3,List.of(bill),"next"),ReadSource.SERVER));
        assertEquals(2,reads.size());
        reads.get(1).onError(new AppError(ErrorCode.UNAVAILABLE,"offline",null,true));
        assertEquals(List.of(bill),vm.bills.getValue()); assertFalse(vm.fresh);
        vm.refresh();
        reads.get(2).onError(new AppError(ErrorCode.NOT_FOUND,"removed",null,false));
        assertTrue(vm.bills.getValue().isEmpty()); assertFalse(vm.hasMore()); assertFalse(vm.fresh);
    }
    @Test public void terminalGroupLossReleasesNavigationAfterAmbiguousWrite() {
        RecurringViewModel vm = model(); vm.bindUser("a"); submit(vm);
        pending.onError(new AppError(ErrorCode.UNAVAILABLE,"unknown outcome",null,true)); assertTrue(vm.pending());
        vm.retry(); pending.onError(new AppError(ErrorCode.GROUP_DELETING,"Group deleting",null,true));
        assertFalse(vm.pending()); assertTrue(vm.denied.getValue()); assertFalse(vm.isBusy());
        vm.retry(); assertEquals(2,writes.size());
    }
    @Test public void newUserCannotReplayPriorAccountsIntent() {
        RecurringViewModel first = model(); first.bindUser("a"); submit(first);
        pending.onError(new AppError(ErrorCode.UNAVAILABLE, "Retry", null, true));
        first.bindUser("b"); first.retry(); assertEquals(1, writes.size());
    }
}
