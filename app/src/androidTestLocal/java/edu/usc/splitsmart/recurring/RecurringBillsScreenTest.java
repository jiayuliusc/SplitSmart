package edu.usc.splitsmart.recurring;

import static org.junit.Assert.*;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import edu.usc.splitsmart.R;
import edu.usc.splitsmart.config.*;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.presentation.groups.GroupDetailScreen;
import edu.usc.splitsmart.presentation.navigation.NavigationContract;
import edu.usc.splitsmart.presentation.recurring.*;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Real Auth/callable/Android flow: schedule alone creates no debt; review posts exactly once. */
@RunWith(AndroidJUnit4.class)
public final class RecurringBillsScreenTest {
    private final android.app.Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final FeatureServices services = ((SplitSmartApplication) instrumentation.getTargetContext().getApplicationContext()).getContainer();
    private Activity screen;
    private static final class Result<T> implements Callback<T> {
        final CountDownLatch latch = new CountDownLatch(1); T value; AppError error;
        @Override public void onSuccess(T result) { value = result; latch.countDown(); }
        @Override public void onError(AppError failure) { error = failure; latch.countDown(); }
    }
    private <T> T ok(Function<Callback<T>, AsyncOperation> call) throws Exception {
        Result<T> result = new Result<>(); instrumentation.runOnMainSync(() -> call.apply(result));
        assertTrue("Server callback deadline", result.latch.await(30, TimeUnit.SECONDS));
        assertNull(String.valueOf(result.error), result.error); return result.value;
    }
    private void await(String label, BooleanSupplier condition) throws Exception {
        for (int i = 0; i < 600; i++) {
            boolean[] ready = {false}; instrumentation.runOnMainSync(() -> ready[0] = condition.getAsBoolean());
            if (ready[0]) return;
            Thread.sleep(50);
        }
        capture("timeout"); fail("Timed out: " + label);
    }
    private void activity(Class<?> type) throws Exception { activity(type, null); }
    private void activity(Class<?> type, Boolean detail) throws Exception {
        await(type.getSimpleName(), () -> {
            for (Activity candidate : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                View content = candidate.findViewById(R.id.feature_content), progress = candidate.findViewById(R.id.feature_progress);
                boolean correctMode = detail == null || candidate.getIntent().hasExtra("edu.usc.splitsmart.recurringBillId") == detail;
                if (candidate.getClass() == type && correctMode && content != null && content.isShown() && progress != null && progress.getVisibility() != View.VISIBLE) {
                    screen = candidate; return true;
                }
            }
            return false;
        });
    }
    private void launchGroup(String groupId) throws Exception {
        instrumentation.startActivitySync(new Intent(instrumentation.getTargetContext(), GroupDetailScreen.class)
            .putExtra(NavigationContract.GROUP_ID, groupId).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        activity(GroupDetailScreen.class); click(R.id.groups_recurring); activity(RecurringBillsScreen.class, false);
    }
    private void click(int id) throws Exception {
        await("enabled " + id, () -> screen.findViewById(id) != null && screen.findViewById(id).isShown() && screen.findViewById(id).isEnabled());
        instrumentation.runOnMainSync(() -> assertTrue(screen.findViewById(id).performClick()));
    }
    private void enter(int id, String text) { instrumentation.runOnMainSync(() -> ((TextView) screen.findViewById(id)).setText(text)); }
    private void openBill() throws Exception {
        await("bill row", () -> ((ViewGroup) screen.findViewById(R.id.recurring_rows)).getChildCount() > 0);
        instrumentation.runOnMainSync(() -> {
            ViewGroup rows = screen.findViewById(R.id.recurring_rows);
            for (int i = 0; i < rows.getChildCount(); i++) if (rows.getChildAt(i).isClickable()) {
                assertTrue(rows.getChildAt(i).performClick()); return;
            }
            fail("No clickable bill row");
        });
        activity(RecurringBillsScreen.class, true);
    }
    private void confirm() throws Exception {
        await("confirmation", () -> {
            var root = instrumentation.getUiAutomation().getRootInActiveWindow();
            if (root == null) return false;
            var buttons = root.findAccessibilityNodeInfosByViewId("android:id/button1");
            return !buttons.isEmpty() && buttons.get(0).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
        });
    }
    private void capture(String name) throws Exception {
        instrumentation.waitForIdleSync();
        instrumentation.getUiAutomation().waitForIdle(500, 5000);
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        File file = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "recurring-" + name + ".png");
        try (FileOutputStream out = new FileOutputStream(file)) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); }
        bitmap.recycle();
        try (InputStream copy = new android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.getUiAutomation()
                .executeShellCommand("cp " + file.getAbsolutePath() + " /sdcard/Download/" + file.getName()))) {
            byte[] buffer = new byte[256]; while (copy.read(buffer) != -1) { }
        }
    }
    private void captureBottom(String name) throws Exception {
        instrumentation.runOnMainSync(() -> ((android.widget.ScrollView) screen.findViewById(R.id.feature_root)).fullScroll(View.FOCUS_DOWN));
        instrumentation.waitForIdleSync(); capture(name);
        instrumentation.runOnMainSync(() -> ((android.widget.ScrollView) screen.findViewById(R.id.feature_root)).fullScroll(View.FOCUS_UP));
    }
    @Test public void reviewPostsOneExpenseAndMembersCannotPost() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String aliceEmail = "alice-recurring-" + suffix + "@usc.edu", bobEmail = "bob-recurring-" + suffix + "@usc.edu";
        long numeric = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 8_000_000_000L);
        ok(services.auth()::signOut);
        User alice = this.<MutationResult<User>>ok(cb -> services.auth().register(aliceEmail, "demo-password",
            new ProfileDraft("Alice", String.format(Locale.ROOT, "%010d", numeric)), UUID.randomUUID().toString(), cb)).value();
        ok(services.auth()::signOut);
        User bob = this.<MutationResult<User>>ok(cb -> services.auth().register(bobEmail, "demo-password",
            new ProfileDraft("Bob", String.format(Locale.ROOT, "%010d", numeric + 1)), UUID.randomUUID().toString(), cb)).value();
        ok(services.auth()::signOut);
        this.<Session>ok(cb -> services.auth().signIn(aliceEmail, "demo-password", cb));
        Group group = this.<MutationResult<Group>>ok(cb -> services.groups().createGroup(new GroupDraft("Recurring demo apartment", null), UUID.randomUUID().toString(), cb)).value();
        this.<MutationResult<Group>>ok(cb -> services.groups().addMember(group.groupId(), 1, bobEmail, UUID.randomUUID().toString(), cb));
        launchGroup(group.groupId()); capture("empty"); click(R.id.recurring_add); activity(RecurringFormScreen.class);
        enter(R.id.expense_title, "Monthly rent"); enter(R.id.expense_amount, "2400.00");
        await("valid bill", () -> screen.findViewById(R.id.expense_submit).isEnabled()); capture("create"); captureBottom("schedule");
        // Recreating the real Activity must retain an unfinished schedule draft.
        Activity prior = screen; instrumentation.runOnMainSync(prior::recreate);
        await("new form Activity", () -> !ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).contains(prior));
        activity(RecurringFormScreen.class);
        instrumentation.runOnMainSync(() -> assertEquals("Monthly rent", ((TextView) screen.findViewById(R.id.expense_title)).getText().toString()));
        click(R.id.expense_submit); activity(RecurringBillsScreen.class, false); capture("due-list");
        RecurringBillPage page = this.<ReadResult<RecurringBillPage>>ok(cb -> services.recurringBills().list(group.groupId(), "", cb)).value();
        assertEquals(1, page.bills().size()); RecurringBill bill = page.bills().get(0);
        LedgerSnapshot before = this.<ReadResult<LedgerSnapshot>>ok(cb -> services.expenses().getLedger(group.groupId(), ReadPolicy.FRESH, cb)).value();
        assertTrue("Schedule must not create debt", before.expenses().isEmpty());
        openBill(); click(R.id.recurring_review); activity(RecurringFormScreen.class);
        enter(R.id.expense_amount, "2500.00");
        Activity review = screen; instrumentation.runOnMainSync(review::recreate);
        await("new review Activity", () -> !ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).contains(review));
        activity(RecurringFormScreen.class);
        instrumentation.runOnMainSync(() -> assertEquals("2500.00", ((TextView) screen.findViewById(R.id.expense_amount)).getText().toString()));
        capture("review"); captureBottom("review-shares"); click(R.id.expense_submit); confirm();
        activity(RecurringBillsScreen.class, true); capture("posted");
        LedgerSnapshot after = this.<ReadResult<LedgerSnapshot>>ok(cb -> services.expenses().getLedger(group.groupId(), ReadPolicy.FRESH, cb)).value();
        assertEquals(1, after.expenses().size()); assertEquals(250000, after.expenses().get(0).amountCents());
        assertEquals(bill.nextDueDate(), after.expenses().get(0).localDate());
        RecurringBillDetail detail = this.<ReadResult<RecurringBillDetail>>ok(cb -> services.recurringBills().detail(group.groupId(), bill.billId(), "", cb)).value();
        assertEquals(240000, detail.bill().defaultDraft().amountCents());
        assertEquals(1, detail.occurrences().size()); assertEquals(OccurrenceState.POSTED, detail.occurrences().get(0).state());
        click(R.id.recurring_pause); confirm();
        await("paused", () -> screen.findViewById(R.id.recurring_pause).isEnabled()
            && ((TextView) screen.findViewById(R.id.recurring_pause)).getText().toString().toLowerCase(Locale.ROOT).contains("resume"));
        capture("paused"); click(R.id.recurring_pause);
        await("resumed", () -> screen.findViewById(R.id.recurring_pause).isEnabled()
            && ((TextView) screen.findViewById(R.id.recurring_pause)).getText().toString().toLowerCase(Locale.ROOT).contains("pause"));
        // A second client creates a schedule while this list is already visible.
        launchGroup(group.groupId());
        RecurringBillPage latest = this.<ReadResult<RecurringBillPage>>ok(cb -> services.recurringBills().list(group.groupId(), "", cb)).value();
        ExpenseDraft internet = new ExpenseDraft("Internet", 10000, alice.uid(), List.of(alice.uid(), bob.uid()),
            SplitMethod.EQUAL, Category.HOUSING, null, List.of());
        String zone = java.time.ZoneId.systemDefault().getId();
        RecurringBill second = this.<MutationResult<RecurringBill>>ok(cb -> services.recurringBills().create(group.groupId(), internet,
            java.time.LocalDate.now(java.time.ZoneId.of(zone)), RecurrenceFrequency.MONTHLY, zone, latest.revision(), UUID.randomUUID().toString(), cb)).value();
        await("live list receives new schedule", () -> {
            ViewGroup rows = screen.findViewById(R.id.recurring_rows); int count = 0;
            for (int i = 0; i < rows.getChildCount(); i++) if (rows.getChildAt(i).isClickable()) count++;
            return count == 2;
        });
        openBill(); click(R.id.recurring_review); activity(RecurringFormScreen.class);
        enter(R.id.expense_amount, "110.00");
        // Posting through another service client must resolve the open review without a stale submit.
        RecurringBillDetail prepared = this.<ReadResult<RecurringBillDetail>>ok(cb -> services.recurringBills().detail(group.groupId(), second.billId(), "", cb)).value();
        this.<MutationResult<Expense>>ok(cb -> services.recurringBills().post(group.groupId(), second.billId(), second.nextDueDate(),
            internet, prepared.bill().templateVersion(), prepared.revision(), UUID.randomUUID().toString(), cb));
        await("second client resolves review", () -> ((TextView) screen.findViewById(R.id.expense_submit)).getText().toString().equals("View expense")
            && !screen.findViewById(R.id.recurring_skip).isShown());
        capture("conflict");
        // Keep a due, unposted bill so the member-only controls are checked when
        // the creator really would have a Review action available.
        RecurringBillPage beforeReadOnly = this.<ReadResult<RecurringBillPage>>ok(cb -> services.recurringBills().list(group.groupId(), "", cb)).value();
        ExpenseDraft water = new ExpenseDraft("Unposted water", 12000, alice.uid(), List.of(alice.uid(), bob.uid()),
            SplitMethod.EQUAL, Category.HOUSING, null, List.of());
        this.<MutationResult<RecurringBill>>ok(cb -> services.recurringBills().create(group.groupId(), water,
            java.time.LocalDate.now(java.time.ZoneId.of(zone)), RecurrenceFrequency.MONTHLY, zone, beforeReadOnly.revision(), UUID.randomUUID().toString(), cb));
        ok(services.auth()::signOut); this.<Session>ok(cb -> services.auth().signIn(bobEmail, "demo-password", cb));
        launchGroup(group.groupId()); openBill();
        await("due bill detail for member", () -> ((TextView) screen.findViewById(R.id.feature_title)).getText().toString().equals("Unposted water"));
        capture("member");
        instrumentation.runOnMainSync(() -> {
            assertFalse(screen.findViewById(R.id.recurring_edit).isShown());
            assertFalse(screen.findViewById(R.id.recurring_review).isShown());
        });
        LedgerSnapshot bobLedger = this.<ReadResult<LedgerSnapshot>>ok(cb -> services.expenses().getLedger(group.groupId(), ReadPolicy.FRESH, cb)).value();
        var balance = edu.usc.splitsmart.domain.calculation.BalanceCalculator.calculate(bobLedger, bob.uid());
        assertEquals(130000, balance.totalToPayCents());
    }
}
