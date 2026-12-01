package edu.usc.splitsmart.service.recurring;

import edu.usc.splitsmart.data.repository.RecurringBillRepository;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;
import org.junit.Test;

import java.lang.reflect.Proxy;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public final class DefaultRecurringBillServiceTest {
    private final AsyncOperation underlying = () -> {};
    private final ArrayList<Runnable> deliveries = new ArrayList<>();
    private final Result<MutationResult<Expense>> result = new Result<>();
    private final LocalDate scheduledDate = LocalDate.of(2026, 12, 1);
    private final ArrayList<List<Object>> posts = new ArrayList<>();

    private DefaultRecurringBillService service() {
        RecurringBillRepository repository = (RecurringBillRepository) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[]{RecurringBillRepository.class},
                (proxy, method, args) -> {
                    assertEquals("post", method.getName());
                    posts.add(List.of(args));
                    return underlying;
                });
        return new DefaultRecurringBillService(repository, deliveries::add);
    }

    @Test public void invalidExactSplitReportsValidationThroughDeliveryExecutor() {
        service().post("g", "rent", scheduledDate, invalidDraft(), 4, 9, "request-id", result);
        assertNull(result.error);
        assertTrue(posts.isEmpty());
        deliveries.forEach(Runnable::run);
        assertEquals(ErrorCode.VALIDATION, result.error.code());
    }

    @Test public void cancellationSuppressesQueuedValidationError() {
        var operation = service().post("g", "rent", scheduledDate, invalidDraft(), 4, 9, "request-id", result);
        operation.cancel();
        deliveries.forEach(Runnable::run);
        assertNull(result.error);
    }

    @Test public void postForwardsConfirmedPayloadAndRepositoryOperationWithoutReplacement() {
        var draft = new ExpenseDraft("Rent", 300, "alice", List.of("alice", "bob"),
                SplitMethod.EQUAL, Category.HOUSING, null, List.of());
        var service = service();
        for (int i = 0; i < 2; i++) {
            assertSame(underlying, service.post("g", "rent", scheduledDate, draft, 4, 9, "request-id", result));
        }
        var expected = List.of("g", "rent", scheduledDate, draft, 4L, 9L, "request-id", result);
        assertEquals(List.of(expected, expected), posts);
    }

    private static ExpenseDraft invalidDraft() {
        return new ExpenseDraft("Rent", 300, "alice", List.of("alice", "bob"),
                SplitMethod.EXACT, Category.HOUSING, null,
                List.of(new SplitInput("alice", 100L, null), new SplitInput("bob", 100L, null)));
    }

    private static final class Result<T> implements Callback<T> {
        AppError error;
        @Override public void onSuccess(T value) { fail("Expected a failure"); }
        @Override public void onError(AppError error) { this.error = error; }
    }
}
