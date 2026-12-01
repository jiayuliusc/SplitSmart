package edu.usc.splitsmart.data.repository;

import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;

import java.time.LocalDate;

public interface RecurringBillRepository {
    AsyncOperation list(String groupId, String cursor, Callback<ReadResult<RecurringBillPage>> callback);

    AsyncOperation detail(String groupId, String billId, String cursor,
            Callback<ReadResult<RecurringBillDetail>> callback);

    AsyncOperation create(String groupId, ExpenseDraft draft, LocalDate firstDueDate,
            RecurrenceFrequency frequency, String timeZone, long revision, String requestId,
            Callback<MutationResult<RecurringBill>> callback);

    AsyncOperation update(String groupId, String billId, ExpenseDraft draft, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringBill>> callback);

    AsyncOperation setState(String groupId, String billId, String action, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringBill>> callback);

    AsyncOperation prepare(String groupId, String billId, LocalDate date, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringOccurrence>> callback);

    AsyncOperation skip(String groupId, String billId, LocalDate date, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringOccurrence>> callback);

    AsyncOperation post(String groupId, String billId, LocalDate date, ExpenseDraft draft,
            long templateVersion, long revision, String requestId, Callback<MutationResult<Expense>> callback);
}
