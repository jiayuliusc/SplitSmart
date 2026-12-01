package edu.usc.splitsmart.presentation.recurring;

import android.content.Intent;
import android.os.*;
import android.view.View;
import android.widget.*;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import edu.usc.splitsmart.R;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.presentation.common.*;
import edu.usc.splitsmart.presentation.expenses.ExpenseDetailScreen;
import edu.usc.splitsmart.presentation.navigation.NavigationContract;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;

public final class RecurringBillsScreen extends ProtectedScreen {
    static final String BILL = "edu.usc.splitsmart.recurringBillId", DATE = "edu.usc.splitsmart.occurrenceDate";
    private static final String OPEN_REVIEW = "edu.usc.splitsmart.openReview";
    private RecurringViewModel vm;
    private final Map<String,String> names = new HashMap<>();
    private AsyncOperation members;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable rollover = () -> { if (vm != null) vm.refresh(); };
    private final ActivityResultLauncher<Intent> child = registerForActivityResult(
        new ActivityResultContracts.StartActivityForResult(), result -> {
            if (result.getResultCode() == RESULT_OK) setResult(RESULT_OK);
        });
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state); screen(R.layout.screen_recurring_bills);
        String group = getIntent().getStringExtra(NavigationContract.GROUP_ID);
        String bill = getIntent().getStringExtra(BILL);
        if (!valid(group) || (bill != null && !valid(bill))) { finish(); return; }
        vm = new ViewModelProvider(this, new FeatureFactory(this, getIntent().getExtras(), saved ->
            new RecurringViewModel(saved, services().recurringBills(), group, bill))).get(RecurringViewModel.class);
        bind(vm, R.id.recurring_refresh, R.id.recurring_review, R.id.recurring_skip, R.id.recurring_edit,
            R.id.recurring_pause, R.id.recurring_end, R.id.recurring_more);
        findViewById(R.id.identity_retry).setOnClickListener(v -> {
            if (vm.pending()) vm.retry(); else vm.refresh();
        });
        findViewById(R.id.recurring_add).setOnClickListener(v -> openForm(null));
        findViewById(R.id.recurring_refresh).setOnClickListener(v -> vm.refresh());
        findViewById(R.id.recurring_more).setOnClickListener(v -> vm.more());
        ((CheckBox)findViewById(R.id.recurring_ended)).setOnCheckedChangeListener((v, on) -> render());
        findViewById(R.id.recurring_edit).setOnClickListener(v -> openForm(null));
        findViewById(R.id.recurring_review).setOnClickListener(v -> vm.act("PREPARE", bill().nextDueDate(), null));
        findViewById(R.id.recurring_skip).setOnClickListener(v -> confirm("Skip this occurrence",
            "Skip the bill scheduled for " + bill().nextDueDate() + "?", "SKIP"));
        findViewById(R.id.recurring_pause).setOnClickListener(v -> {
            if (bill().state() == RecurringBillState.PAUSED) vm.act("RESUME", null, null);
            else confirm("Pause schedule", "Future dates while paused will be skipped. Existing bills waiting for review will remain.", "PAUSE");
        });
        findViewById(R.id.recurring_end).setOnClickListener(v -> confirm("End schedule",
            "End this schedule and skip bills still waiting for review? Expenses already posted will stay.", "END"));
        vm.bills.observe(this, ignored -> render()); vm.detail.observe(this, detail -> {
            render();
            if (detail != null && currentUid != null && vm.creator() && detail.bill().dueCount() > 0
                && getIntent().getBooleanExtra(OPEN_REVIEW, false) && vm.draft("openedReview","").isEmpty()) {
                vm.editDraft("openedReview","yes"); vm.act("PREPARE", detail.bill().nextDueDate(), null);
            }
        });
        vm.busy.observe(this, ignored -> render());
        vm.completed.observe(this, action -> {
            if (action == null) return;
            vm.completed.setValue(null); setResult(RESULT_OK);
            if (action.equals("PREPARE")) openForm(vm.draft("preparedDate", ""));
            else vm.refresh();
        });
        protect();
    }
    static boolean valid(String id) { return id != null && id.matches("[A-Za-z0-9_-]{1,128}"); }
    private void openForm(String date) {
        Intent intent = new Intent(this, RecurringFormScreen.class).putExtra(NavigationContract.GROUP_ID, vm.groupId);
        if (vm.billId != null) intent.putExtra(BILL, vm.billId);
        if (date != null) intent.putExtra(DATE, date);
        child.launch(intent);
    }
    private RecurringBill bill() { return vm.detail.getValue() == null ? null : vm.detail.getValue().bill(); }
    private void confirm(String title, String message, String action) {
        LocalDate date = action.equals("SKIP") ? bill().nextDueDate() : null;
        new MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(title, (d,w) -> vm.act(action, date, null)).show();
    }
    @Override protected void onAuthorized(User user) {
        vm.bindUser(user.uid()); vm.activate(services().groupUpdates());
        if (members != null) members.cancel();
        members = services().groups().getMemberProfiles(vm.groupId, ReadPolicy.FRESH, new Callback<>() {
            public void onSuccess(ReadResult<List<MemberProfile>> result) {
                names.clear(); for (MemberProfile member : result.value()) names.put(member.uid(), member.name()); render();
            }
            public void onError(AppError error) { showError(error.message()); }
        });
    }
    @Override protected void onAccessLost() {
        if (members != null) members.cancel();
        names.clear(); if (vm != null) vm.clearAccess(); handler.removeCallbacks(rollover);
    }
    @Override protected void onPause() { if (vm != null) vm.pause(); super.onPause(); }
    @Override protected void onStop() { super.onStop(); handler.removeCallbacks(rollover); }
    private void scheduleRollover(List<RecurringBill> bills) {
        handler.removeCallbacks(rollover);
        Instant now = Instant.now(), earliest = null;
        for (RecurringBill bill : bills) {
            Instant midnight;
            try {
                ZoneId zone = ZoneId.of(bill.timeZone());
                midnight = now.atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant();
            } catch (DateTimeException olderDeviceZoneDatabase) {
                midnight = now.plus(Duration.ofHours(1));
            }
            if (earliest == null || midnight.isBefore(earliest)) earliest = midnight;
        }
        if (earliest != null) handler.postDelayed(rollover, Duration.between(now, earliest).toMillis() + 200);
    }
    private void render() {
        boolean list = vm.billId == null;
        RecurringBill bill = bill();
        boolean owner = vm.creator(), due = owner && bill.dueCount() > 0;
        show(R.id.recurring_add, list); show(R.id.recurring_ended, list);
        findViewById(R.id.recurring_add).setEnabled(vm.fresh && !vm.isBusy() && !vm.pending());
        show(R.id.recurring_edit, owner); show(R.id.recurring_end, owner); show(R.id.recurring_pause, owner);
        show(R.id.recurring_skip, due); show(R.id.recurring_review, due);
        show(R.id.recurring_more, vm.hasMore()); show(R.id.recurring_defaults, !list && bill != null);
        LinearLayout rows = findViewById(R.id.recurring_rows); rows.removeAllViews();
        if (list) {
            text(R.id.feature_title, getString(R.string.recurring_title)); text(R.id.feature_intro, getString(R.string.recurring_intro));
            List<RecurringBill> bills = vm.bills.getValue(); scheduleRollover(bills);
            int count = 0;
            for (String section : List.of("Needs review","Upcoming","Paused","Ended")) {
                if (section.equals("Ended") && !((CheckBox)findViewById(R.id.recurring_ended)).isChecked()) continue;
                boolean header = false;
                for (RecurringBill item : bills) if (section.equals(section(item))) {
                    if (!header) { label(rows, section, true); header = true; }
                    String status = status(item);
                    View row = getLayoutInflater().inflate(R.layout.row_recurring_bill, rows, false);
                    ((TextView)row.findViewById(R.id.row_name)).setText(item.defaultDraft().title());
                    ((TextView)row.findViewById(R.id.row_detail)).setText(getString(R.string.recurring_summary_status, summary(item), status));
                    Intent target = new Intent(this, RecurringBillsScreen.class)
                        .putExtra(NavigationContract.GROUP_ID, vm.groupId).putExtra(BILL,item.billId());
                    row.setEnabled(vm.fresh); row.setOnClickListener(v -> child.launch(target));
                    boolean review = item.dueCount()>0 && item.creatorId().equals(currentUid);
                    Button action = row.findViewById(R.id.recurring_row_action);
                    action.setText(review ? R.string.recurring_review_short : R.string.recurring_view);
                    action.setEnabled(vm.fresh); action.setOnClickListener(v -> child.launch(new Intent(target).putExtra(OPEN_REVIEW, review)));
                    rows.addView(row); count++;
                }
            }
            if (count == 0 && vm.fresh) label(rows, "Make rent, utilities, and subscriptions easier to track.", false);
        } else if (bill != null) {
            text(R.id.feature_title, bill.defaultDraft().title()); text(R.id.feature_intro, status(bill));
            ExpenseDraft draft = bill.defaultDraft();
            List<String> people = new ArrayList<>();
            for (String person : draft.participantIds()) people.add(name(person));
            text(R.id.recurring_defaults, summary(bill) + "\nFirst due " + bill.anchorDate() + " · " + bill.timeZone()
                + "\n" + draft.category() + " · " + draft.splitMethod() + " split\n" + String.join(", ", people)
                + (draft.note() == null ? "" : "\n" + draft.note()));
            text(R.id.recurring_pause, bill.state() == RecurringBillState.PAUSED ? "Resume schedule" : "Pause schedule");
            scheduleRollover(List.of(bill));
            label(rows, "Occurrence history", true);
            for (RecurringOccurrence occurrence : vm.detail.getValue().occurrences()) {
                TextView item = label(rows, occurrence.scheduledDate() + " · " + occurrence.state()
                    + (occurrence.expenseDeleted() ? " · Expense deleted" : ""), false);
                if (occurrence.expenseId() != null && !occurrence.expenseDeleted()) {
                    item.append(" · View expense"); item.setFocusable(true); item.setMinHeight(dp(48));
                    item.setEnabled(vm.fresh); item.setOnClickListener(v -> child.launch(new Intent(this, ExpenseDetailScreen.class)
                        .putExtra(NavigationContract.GROUP_ID, vm.groupId).putExtra(NavigationContract.EXPENSE_ID, occurrence.expenseId())));
                }
            }
            if (vm.detail.getValue().occurrences().isEmpty()) label(rows, "No occurrences yet.", false);
        } else { text(R.id.feature_title, getString(R.string.recurring_title)); text(R.id.feature_intro,""); }
    }
    private String section(RecurringBill b) {
        if (b.state()==RecurringBillState.ENDED) return "Ended";
        if (b.dueCount()>0) return "Needs review";
        return b.state()==RecurringBillState.PAUSED ? "Paused" : "Upcoming";
    }
    private String status(RecurringBill b) {
        String status = switch (b.state()) {
            case ACTIVE -> "Active"; case PAUSED -> "Paused"; case ENDED -> "Ended";
        };
        if (b.dueCount()>0) status += " · " + (b.dueCount() >= 1000 ? "1000+" : b.dueCount())
            + (b.dueCount()==1 ? " occurrence needs review" : " occurrences need review")
            + (b.nextDueDate().isBefore(b.today()) ? " · Overdue" : " · Due today");
        if (!b.creatorId().equals(currentUid)) status += "\n" + name(b.creatorId()) + " reviews and posts this bill.";
        return status;
    }
    private String name(String uid) { return names.getOrDefault(uid, Objects.equals(uid, currentUid) ? "You" : "Group member"); }
    private String summary(RecurringBill b) {
        return "$" + BigDecimal.valueOf(b.defaultDraft().amountCents(),2).toPlainString() + " · " + (b.frequency() == RecurrenceFrequency.MONTHLY ? "Monthly" : "Weekly")
            + (b.nextDueDate()==null ? "" : " · Next " + b.nextDueDate()) + "\nCreated by " + name(b.creatorId())
            + " · Paid by " + name(b.defaultDraft().payerId());
    }
    private int dp(int amount) { return Math.round(getResources().getDisplayMetrics().density * amount); }
    private TextView label(LinearLayout rows, String value, boolean heading) {
        TextView label = new TextView(this); label.setText(value); label.setTextSize(heading ? 20 : 16);
        label.setTextColor(0xFF30292A);
        androidx.core.view.ViewCompat.setAccessibilityHeading(label, heading);
        label.setPadding(0,dp(12),0,dp(8)); rows.addView(label); return label;
    }
}
