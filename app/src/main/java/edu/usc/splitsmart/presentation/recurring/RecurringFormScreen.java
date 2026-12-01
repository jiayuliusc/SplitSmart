package edu.usc.splitsmart.presentation.recurring;

import android.content.Intent;
import android.os.Bundle;
import android.text.*;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;
import androidx.activity.OnBackPressedCallback;
import androidx.lifecycle.ViewModelProvider;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import edu.usc.splitsmart.R;
import edu.usc.splitsmart.domain.calculation.RecurringSchedule;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.presentation.common.FeatureFactory;
import edu.usc.splitsmart.presentation.expenses.*;
import edu.usc.splitsmart.presentation.navigation.NavigationContract;
import java.time.*;
import java.util.*;

/** Expense field bindings are shared with the ordinary expense editor. */
public final class RecurringFormScreen extends CreateExpenseScreen {
    private RecurringViewModel vm;
    private LocalDate reviewDate;
    private boolean resolved, versionChanged;
    private final Map<View,Boolean> lockedFields = new IdentityHashMap<>();
    private ExpenseDraft initial;
    private Spinner frequency;
    private EditText date, zone;
    @Override protected int editorLayout() { return R.layout.screen_recurring_form; }
    @Override protected void configureEditor(String groupId) {
        String billId = getIntent().getStringExtra(RecurringBillsScreen.BILL);
        String occurrence = getIntent().getStringExtra(RecurringBillsScreen.DATE);
        if (billId != null && !RecurringBillsScreen.valid(billId)) { finish(); return; }
        if (occurrence != null) {
            try { reviewDate = LocalDate.parse(occurrence); } catch (DateTimeException invalid) { finish(); return; }
            if (billId == null) { finish(); return; }
        }
        vm = new ViewModelProvider(this, new FeatureFactory(this, getIntent().getExtras(), saved ->
            new RecurringViewModel(saved, services().recurringBills(), groupId, billId))).get(RecurringViewModel.class);

        frequency = findViewById(R.id.recurring_frequency); date = findViewById(R.id.recurring_date);
        zone = findViewById(R.id.recurring_zone);
        ArrayAdapter<String> options = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, List.of("Weekly","Monthly"));
        options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); frequency.setAdapter(options);
        frequency.setSelection(RecurrenceFrequency.valueOf(vm.draft("frequency","MONTHLY")).ordinal());
        zone.setText(vm.draft("zone",ZoneId.systemDefault().getId()));
        date.setText(vm.draft("date",LocalDate.now().toString()));
        bindDraft(vm,R.id.recurring_date,"date"); bindDraft(vm,R.id.recurring_zone,"zone");
        TextWatcher scheduleChanged = new TextWatcher() {
            public void beforeTextChanged(CharSequence s,int start,int count,int after) {}
            public void onTextChanged(CharSequence s,int start,int before,int count) {}
            public void afterTextChanged(Editable e) { updateSubmitState(); }
        };
        zone.addTextChangedListener(scheduleChanged); date.addTextChangedListener(scheduleChanged);
        frequency.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent,View v,int position,long id) {
                vm.editDraft("frequency",cadence().name()); updateSubmitState();
            }
            public void onNothingSelected(AdapterView<?> parent) {}
        });
        String heading = reviewDate != null ? "Review bill" : billId == null ? "Create recurring bill" : "Edit schedule";
        text(R.id.feature_title,heading);
        text(R.id.feature_intro,reviewDate != null ? "Changes here apply only to this bill." :
            billId == null ? "Set the defaults for this shared expense." :
            "Applies to future bills. Bills already opened for review keep their saved details.");
        text(R.id.expense_submit, reviewDate != null ? "Post expense" : billId == null ? heading : "Save schedule");
        findViewById(R.id.recurring_compare).setOnClickListener(v -> compareDefaults());
        show(R.id.recurring_skip, reviewDate != null);
        findViewById(R.id.recurring_skip).setOnClickListener(v -> new MaterialAlertDialogBuilder(this)
            .setTitle("Skip this occurrence").setMessage("Skip the bill scheduled for " + reviewDate + "?")
            .setNegativeButton(android.R.string.cancel,null).setPositiveButton("Skip", (d,w) -> vm.act("SKIP",reviewDate,null)).show());
        vm.detail.observe(this,this::renderDetail);
        vm.denied.observe(this, denied -> { if (Boolean.TRUE.equals(denied)) finish(); });
        model.message.observe(this, ignored -> updateSubmitState());
        model.group.observe(this, ignored -> updateSubmitState());
        vm.busy.observe(this, ignored -> updateSubmitState());
        vm.message.observe(this, message -> { if (!message.isEmpty()) text(R.id.feature_message,message); });
        vm.error.observe(this, failure -> {
            if (failure != null && vm.billId == null && failure.code() == edu.usc.splitsmart.domain.contract.ErrorCode.CONFLICT)
                model.loadEditorGroup();
        });
        bindErrors(vm);
        vm.completed.observe(this, action -> {
            if (action == null) return;
            vm.completed.setValue(null); setResult(RESULT_OK);
            if ("POST".equals(action)) {
                resolved = true; updateSubmitState();
                new MaterialAlertDialogBuilder(this).setTitle("Expense added for " + reviewDate)
                    .setPositiveButton("Done",(d,w) -> finish())
                    .setNeutralButton("View expense",(d,w) -> { startActivity(new Intent(this,ExpenseDetailScreen.class)
                        .putExtra(NavigationContract.GROUP_ID,groupId).putExtra(NavigationContract.EXPENSE_ID,vm.draft("postedExpense",""))); finish(); })
                    .setOnCancelListener(d -> finish()).show();
            } else finish();
        });
        findViewById(R.id.identity_retry).setOnClickListener(v -> {
            if (vm.pending()) vm.retry();
            else { vm.refresh(); model.loadEditorGroup(); }
        });
        getOnBackPressedDispatcher().addCallback(this,new OnBackPressedCallback(true) {
            public void handleOnBackPressed() {
                if (vm.pending()) { text(R.id.feature_message,getString(R.string.identity_pending_navigation)); return; }
                if (!resolved && changed()) new MaterialAlertDialogBuilder(RecurringFormScreen.this)
                    .setTitle("Discard unsaved changes?").setNegativeButton("Keep editing",null)
                    .setPositiveButton("Discard",(d,w) -> finish()).show();
                else finish();
            }
        });
        updateSubmitState();
    }
    private void renderDetail(RecurringBillDetail detail) {
        if (detail == null || currentUid == null) return;
        RecurringBill bill = detail.bill();
        if (!bill.creatorId().equals(currentUid)) { finish(); return; }
        if (reviewDate == null) {
            String version = Long.toString(bill.templateVersion());
            String accepted = vm.draft("editVersion", "");
            if (accepted.isEmpty()) vm.editDraft("editVersion", version);
            versionChanged = !accepted.isEmpty() && !accepted.equals(version);
            show(R.id.recurring_compare, versionChanged);
            if (versionChanged) text(R.id.feature_intro,
                "This schedule changed while you were editing. Compare its latest defaults before saving your changes.");
        }
        initial = bill.defaultDraft();
        if (reviewDate != null) {
            RecurringOccurrence found = null;
            for (RecurringOccurrence o : detail.occurrences()) if (o.scheduledDate().equals(reviewDate)) found = o;
            if (found == null && vm.hasMore()) { vm.more(); return; }
            if (found == null || found.state() != OccurrenceState.PENDING || !reviewDate.equals(bill.nextDueDate())) {
                resolved = true; updateSubmitState();
                text(R.id.feature_intro,found == null ? "This occurrence is no longer available for review." :
                    "This occurrence was " + found.state().name().toLowerCase(Locale.ROOT) + ".");
                show(R.id.recurring_skip,false); show(R.id.expense_submit,false);
                if (found != null && found.expenseId() != null && !found.expenseDeleted()) {
                    String expenseId = found.expenseId();
                    show(R.id.expense_submit,true); text(R.id.expense_submit,"View expense");
                    findViewById(R.id.expense_submit).setEnabled(true);
                    findViewById(R.id.expense_submit).setOnClickListener(v -> startActivity(new Intent(this,ExpenseDetailScreen.class)
                        .putExtra(NavigationContract.GROUP_ID, vm.groupId).putExtra(NavigationContract.EXPENSE_ID, expenseId)));
                }
                return;
            }
            initial = found.defaultDraft();
            text(R.id.feature_intro,initial.title() + "\nScheduled for " + reviewDate + (reviewDate.isBefore(bill.today())
                ? " · Overdue\nPosting today, " + bill.today() : " · Due today") + "\nChanges here apply only to this bill.");
        }
        model.initializeDraft(initial); renderDraft();
        frequency.setSelection(bill.frequency().ordinal()); date.setText(bill.anchorDate().toString()); zone.setText(bill.timeZone());
        updateSubmitState();
    }
    private void compareDefaults() {
        RecurringBillDetail detail = vm.detail.getValue();
        if (detail == null || !vm.fresh) return;
        RecurringBill snapshot = detail.bill();
        ExpenseDraft draft = snapshot.defaultDraft();
        Map<String,String> names = new HashMap<>();
        for (MemberProfile member : model.members.getValue()) names.put(member.uid(),member.name());
        StringBuilder description = new StringBuilder(draft.title()).append("\n$")
            .append(java.math.BigDecimal.valueOf(draft.amountCents(),2)).append(" · ").append(draft.category())
            .append("\nPaid by ").append(names.getOrDefault(draft.payerId(),draft.payerId()))
            .append("\n").append(draft.splitMethod()).append(" split");
        for (ExpenseShare share : edu.usc.splitsmart.domain.calculation.ExpenseCalculation.computeShares(draft)) {
            description.append("\n").append(names.getOrDefault(share.participantId(),share.participantId()))
                .append(" · $").append(java.math.BigDecimal.valueOf(share.amountCents(),2));
        }
        if (draft.note() != null) description.append("\n").append(draft.note());
        new MaterialAlertDialogBuilder(this).setTitle("Latest saved defaults").setMessage(description.toString())
            .setNegativeButton("Keep reviewing",null)
            .setPositiveButton("Keep my edits",(dialog,which) -> {
                vm.editDraft("editVersion",Long.toString(snapshot.templateVersion()));
                renderDetail(vm.detail.getValue());
                if (!versionChanged) text(R.id.feature_intro,"Your draft is ready to review and save.");
            }).show();
    }
    private RecurrenceFrequency cadence() { return frequency.getSelectedItemPosition()==0 ? RecurrenceFrequency.WEEKLY : RecurrenceFrequency.MONTHLY; }
    private boolean calendarValid() {
        if (vm == null || zone == null) return false;
        try {
            LocalDate first = LocalDate.parse(date.getText().toString().trim());
            if (vm.billId == null) {
                ZoneId scheduleZone = ZoneId.of(zone.getText().toString().trim());
                if (first.isBefore(LocalDate.now(scheduleZone))) throw new IllegalArgumentException();
            }
            List<LocalDate> dates = RecurringSchedule.preview(first,cadence());
            text(R.id.recurring_schedule_preview,(cadence()==RecurrenceFrequency.MONTHLY && first.getDayOfMonth()>28 ?
                "On day " + first.getDayOfMonth() + ", or the last day of shorter months.\n" : "")
                + "Scheduled dates: " + dates.get(0) + ", " + dates.get(1) + ", " + dates.get(2));
            date.setError(null); zone.setError(null); return true;
        } catch (DateTimeException | IllegalArgumentException invalid) {
            try { ZoneId.of(zone.getText().toString().trim()); date.setError("Enter a valid first due date from today onward."); }
            catch (DateTimeException badZone) { zone.setError("Enter a time zone such as America/Los_Angeles."); }
            text(R.id.recurring_schedule_preview,""); return false;
        }
    }
    @Override protected void updateSubmitState() {
        if (vm == null || zone == null) { super.updateSubmitState(); return; }
        boolean editing = vm.billId == null;
        boolean lock = vm.pending() || vm.isBusy() || resolved;
        boolean valid = !versionChanged && calendarValid() && Boolean.TRUE.equals(model.splitValid.getValue()) && model.group.getValue()!=null
            && !model.isBusy() && vm.fresh && (editing || (initial!=null && vm.creator()));
        show(R.id.recurring_fields, !resolved && model.group.getValue() != null && (editing || initial != null));
        if (vm.pending()) lockFields(findViewById(R.id.recurring_fields));
        else if (!lockedFields.isEmpty()) {
            lockedFields.forEach(View::setEnabled); lockedFields.clear();
        }
        if (!resolved) findViewById(R.id.expense_submit).setEnabled(!lock && valid);
        date.setEnabled(editing && !lock); zone.setEnabled(editing && !lock); frequency.setEnabled(editing && !lock);
        findViewById(R.id.recurring_skip).setEnabled(!lock && vm.creator());
        for (int id : new int[]{R.id.recurring_frequency_label,R.id.recurring_frequency,R.id.recurring_date_layout,
            R.id.recurring_zone_layout,R.id.recurring_schedule_preview,R.id.recurring_footer}) show(id,reviewDate == null);
        show(R.id.identity_retry, vm.pending() || (!vm.isBusy() && !model.isBusy()
            && (model.group.getValue()==null || !vm.fresh)));
        findViewById(R.id.identity_retry).setEnabled(!vm.isBusy() && !model.isBusy());
        show(R.id.feature_progress,vm.isBusy() || model.isBusy());
    }
    private void lockFields(ViewGroup fields) {
        for (int i = 0; i < fields.getChildCount(); i++) {
            View child = fields.getChildAt(i);
            if (child instanceof EditText || child instanceof Spinner || child instanceof CheckBox) {
                lockedFields.putIfAbsent(child, child.isEnabled()); child.setEnabled(false);
            } else if (child instanceof ViewGroup nested) lockFields(nested);
        }
    }
    @Override protected void submit() {
        if (vm==null || vm.isBusy() || vm.pending() || !calendarValid() || resolved || versionChanged) return;
        try {
            ExpenseDraft draft = currentDraft();
            if (vm.billId == null) vm.create(draft,LocalDate.parse(date.getText().toString().trim()),cadence(),
                zone.getText().toString().trim(), vm.revision());
            else vm.act(reviewDate==null ? "UPDATE" : "POST",reviewDate,draft);
        } catch (IllegalArgumentException invalid) { showError(invalid.getMessage()); }
    }
    private boolean changed() {
        if ((vm.billId != null && initial == null) || model.group.getValue() == null) return false;
        if (initial != null) {
            try { return !initial.equals(currentDraft()); } catch (RuntimeException ignored) { return true; }
        }
        return !input(R.id.expense_title).isBlank() || !input(R.id.expense_amount).isBlank() || !input(R.id.expense_note).isBlank()
            || !date.getText().toString().equals(LocalDate.now().toString()) || !zone.getText().toString().equals(ZoneId.systemDefault().getId())
            || cadence()!=RecurrenceFrequency.MONTHLY || !"EQUAL".equals(model.draft("splitMethod","EQUAL"))
            || !"OTHER".equals(model.draft("category","OTHER")) || !Objects.equals(model.draft("payer",currentUid),currentUid)
            || model.members.getValue().size() != model.draft("participants","").split(",").length;
    }
    @Override protected void onAuthorized(User user) {
        if (vm == null) return;
        String priorUser = vm.draft("editorUser", "");
        vm.bindUser(user.uid()); model.bindUser(user.uid());
        if (!priorUser.isEmpty() && !priorUser.equals(user.uid())) {
            finish(); return;
        }
        vm.editDraft("editorUser", user.uid());
        if (vm.billId==null && model.draft("payer","").isEmpty()) model.editDraft("payer",user.uid());
        model.loadEditorGroup(); vm.activate(services().groupUpdates());
        renderDetail(vm.detail.getValue());
    }
    @Override protected void onPause() { if (vm != null) vm.pause(); super.onPause(); }
    @Override protected void onAccessLost() {
        super.onAccessLost();
        if (model != null) { model.group.setValue(null); model.members.setValue(List.of()); }
        initial = null;
        if (vm!=null) vm.clearAccess();
    }
}
