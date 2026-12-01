package edu.usc.splitsmart.service.recurring;

import edu.usc.splitsmart.data.repository.RecurringBillRepository;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.domain.validation.ExpenseValidation;
import edu.usc.splitsmart.service.RecurringBillService;
import edu.usc.splitsmart.util.PendingOperation;

import java.time.LocalDate;
import java.util.concurrent.Executor;

public final class DefaultRecurringBillService implements RecurringBillService {
    private final RecurringBillRepository repository;
    private final Executor delivery;

    public DefaultRecurringBillService(RecurringBillRepository repository, Executor delivery) {
        this.repository = repository;
        this.delivery = delivery;
    }

    @Override
    public AsyncOperation list(String groupId, String cursor, Callback<ReadResult<RecurringBillPage>> callback) {
        return repository.list(groupId, cursor, callback);
    }

    @Override
    public AsyncOperation detail(String groupId, String billId, String cursor,
            Callback<ReadResult<RecurringBillDetail>> callback) {
        return repository.detail(groupId, billId, cursor, callback);
    }

    @Override
    public AsyncOperation create(String groupId, ExpenseDraft draft, LocalDate firstDueDate,
            RecurrenceFrequency frequency, String timeZone, long revision, String requestId,
            Callback<MutationResult<RecurringBill>> callback) {
        AppError error = ExpenseValidation.expense(draft);
        return error == null ? repository.create(groupId, draft, firstDueDate, frequency, timeZone, revision,
                requestId, callback) : invalid(error, callback);
    }

    @Override
    public AsyncOperation update(String groupId, String billId, ExpenseDraft draft, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringBill>> callback) {
        AppError error = ExpenseValidation.expense(draft);
        return error == null ? repository.update(groupId, billId, draft, templateVersion, revision, requestId,
                callback) : invalid(error, callback);
    }

    @Override
    public AsyncOperation setState(String groupId, String billId, String action, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringBill>> callback) {
        return repository.setState(groupId, billId, action, templateVersion, revision, requestId, callback);
    }

    @Override
    public AsyncOperation prepare(String groupId, String billId, LocalDate date, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringOccurrence>> callback) {
        return repository.prepare(groupId, billId, date, templateVersion, revision, requestId, callback);
    }

    @Override
    public AsyncOperation skip(String groupId, String billId, LocalDate date, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringOccurrence>> callback) {
        return repository.skip(groupId, billId, date, templateVersion, revision, requestId, callback);
    }

    @Override
    public AsyncOperation post(String groupId, String billId, LocalDate date, ExpenseDraft draft,
            long templateVersion, long revision, String requestId, Callback<MutationResult<Expense>> callback) {
        AppError error = ExpenseValidation.expense(draft);
        return error == null ? repository.post(groupId, billId, date, draft, templateVersion, revision,
                requestId, callback) : invalid(error, callback);
    }

    private <T> AsyncOperation invalid(AppError error, Callback<T> callback) {
        PendingOperation<T> operation = new PendingOperation<>(delivery, callback);
        operation.onError(error);
        return operation;
    }
}
