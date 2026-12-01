package edu.usc.splitsmart.data.firebase;

import edu.usc.splitsmart.data.repository.RecurringBillRepository;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

public final class FirebaseRecurringBillRepository implements RecurringBillRepository {
    private final FirebaseRepositoryContext context;

    public FirebaseRecurringBillRepository(FirebaseRepositoryContext context) {
        this.context = context;
    }

    @Override
    public AsyncOperation list(String groupId, String cursor, Callback<ReadResult<RecurringBillPage>> callback) {
        return context.call("getRecurringBills", Map.of("schemaVersion", ContractVersion.SCHEMA_VERSION,
                "groupId", groupId, "cursor", cursor),
                value -> new ReadResult<>(RecurringBillCodec.page(value), ReadSource.SERVER), callback);
    }

    @Override
    public AsyncOperation detail(String groupId, String billId, String cursor,
            Callback<ReadResult<RecurringBillDetail>> callback) {
        return context.call("getRecurringBillDetail", Map.of("schemaVersion", ContractVersion.SCHEMA_VERSION,
                "groupId", groupId, "billId", billId, "cursor", cursor),
                value -> new ReadResult<>(RecurringBillCodec.detail(value), ReadSource.SERVER), callback);
    }

    @Override
    public AsyncOperation create(String groupId, ExpenseDraft draft, LocalDate firstDueDate,
            RecurrenceFrequency frequency, String timeZone, long revision, String requestId,
            Callback<MutationResult<RecurringBill>> callback) {
        Map<String, Object> payload = mutationRequest(groupId, revision, requestId);
        payload.put("draft", ExpenseCodec.wireDraft(draft));
        payload.put("firstDueDate", firstDueDate.toString());
        payload.put("frequency", frequency.name());
        payload.put("timeZone", timeZone);
        return mutate("createRecurringBill", payload, requestId, RecurringBillCodec::bill, callback);
    }

    @Override
    public AsyncOperation update(String groupId, String billId, ExpenseDraft draft, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringBill>> callback) {
        Map<String, Object> payload = billRequest(groupId, billId, templateVersion, revision, requestId);
        payload.put("defaultDraft", ExpenseCodec.wireDraft(draft));
        return mutate("updateRecurringBill", payload, requestId, RecurringBillCodec::bill, callback);
    }

    @Override
    public AsyncOperation setState(String groupId, String billId, String action, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringBill>> callback) {
        Map<String, Object> payload = billRequest(groupId, billId, templateVersion, revision, requestId);
        payload.put("action", action);
        return mutate("setRecurringBillState", payload, requestId, RecurringBillCodec::bill, callback);
    }

    @Override
    public AsyncOperation prepare(String groupId, String billId, LocalDate date, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringOccurrence>> callback) {
        return mutate("prepareRecurringOccurrence", occurrenceRequest(groupId, billId, date, templateVersion,
                revision, requestId), requestId, RecurringBillCodec::occurrence, callback);
    }

    @Override
    public AsyncOperation skip(String groupId, String billId, LocalDate date, long templateVersion,
            long revision, String requestId, Callback<MutationResult<RecurringOccurrence>> callback) {
        return mutate("skipRecurringOccurrence", occurrenceRequest(groupId, billId, date, templateVersion,
                revision, requestId), requestId, RecurringBillCodec::occurrence, callback);
    }

    @Override
    public AsyncOperation post(String groupId, String billId, LocalDate date, ExpenseDraft draft,
            long templateVersion, long revision, String requestId, Callback<MutationResult<Expense>> callback) {
        Map<String, Object> payload = occurrenceRequest(groupId, billId, date, templateVersion, revision, requestId);
        payload.put("reviewedDraft", ExpenseCodec.wireDraft(draft));
        return mutate("postRecurringOccurrence", payload, requestId, ExpenseCodec::expense, callback);
    }

    private <T> AsyncOperation mutate(String callable, Map<String, Object> payload, String requestId,
            Function<Object, T> decode, Callback<MutationResult<T>> callback) {
        return context.call(callable, payload, value -> context.mutation(value, requestId, true, decode), callback);
    }

    private static Map<String, Object> mutationRequest(String groupId, long revision, String requestId) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("schemaVersion", ContractVersion.SCHEMA_VERSION);
        payload.put("groupId", groupId);
        payload.put("expectedRevision", Long.toString(revision));
        payload.put("requestId", requestId);
        return payload;
    }

    private static Map<String, Object> billRequest(String groupId, String billId, long templateVersion,
            long revision, String requestId) {
        Map<String, Object> payload = mutationRequest(groupId, revision, requestId);
        payload.put("billId", billId);
        payload.put("expectedTemplateVersion", Long.toString(templateVersion));
        return payload;
    }

    private static Map<String, Object> occurrenceRequest(String groupId, String billId, LocalDate date,
            long templateVersion, long revision, String requestId) {
        Map<String, Object> payload = billRequest(groupId, billId, templateVersion, revision, requestId);
        payload.put("scheduledDate", date.toString());
        return payload;
    }
}
