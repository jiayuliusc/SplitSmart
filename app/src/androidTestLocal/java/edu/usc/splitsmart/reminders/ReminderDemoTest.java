package edu.usc.splitsmart.reminders;

import static org.junit.Assert.*;
import android.app.*;
import android.content.Intent;
import android.graphics.Bitmap;
import android.view.*;
import android.widget.*;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.*;
import edu.usc.splitsmart.R;
import edu.usc.splitsmart.config.*;
import edu.usc.splitsmart.domain.contract.*;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.presentation.balances.BalancesScreen;
import edu.usc.splitsmart.presentation.groups.GroupListScreen;
import edu.usc.splitsmart.presentation.reminders.RemindersScreen;
import edu.usc.splitsmart.presentation.navigation.NavigationContract;
import java.io.*;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.*;
import org.junit.Test;
import org.junit.runner.RunWith;

/** Reproducible two-account demo using real screens, Auth, Firestore and callable functions. */
@RunWith(AndroidJUnit4.class)
public final class ReminderDemoTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final FeatureServices services = ((SplitSmartApplication) instrumentation.getTargetContext().getApplicationContext()).getContainer();
    private Activity screen;
    private static final class Result<T> implements Callback<T> {
        final CountDownLatch latch = new CountDownLatch(1); T value; AppError error;
        @Override public void onSuccess(T result) { value = result; latch.countDown(); }
        @Override public void onError(AppError failure) { error = failure; latch.countDown(); }
    }
    private <T> T ok(Function<Callback<T>, AsyncOperation> operation) throws Exception {
        Result<T> result = new Result<>(); instrumentation.runOnMainSync(() -> operation.apply(result));
        assertTrue("Server callback deadline", result.latch.await(30, TimeUnit.SECONDS));
        assertNull(String.valueOf(result.error), result.error); return result.value;
    }
    private void await(String label, BooleanSupplier condition) throws Exception {
        for (int i = 0; i < 400; i++) {
            boolean[] done = {false}; instrumentation.runOnMainSync(() -> done[0] = condition.getAsBoolean());
            if (done[0]) return; Thread.sleep(50);
        }
        capture("timeout"); fail("Timed out: " + label);
    }
    private void activity(Class<?> type) throws Exception {
        await(type.getSimpleName(), () -> {
            for (Activity candidate : ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)) {
                View content = candidate.findViewById(R.id.feature_content), progress = candidate.findViewById(R.id.feature_progress);
                if (candidate.getClass() == type && content != null && content.isShown() && progress.getVisibility() != View.VISIBLE) {
                    screen = candidate; return true;
                }
            }
            return false;
        });
    }
    private void launch(Class<?> type, String group) throws Exception {
        Intent intent = new Intent(instrumentation.getTargetContext(), type).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK);
        if (group != null) intent.putExtra(NavigationContract.GROUP_ID, group);
        instrumentation.startActivitySync(intent); activity(type);
    }
    private void click(int id) throws Exception {
        await("enabled control", () -> screen.findViewById(id) != null && screen.findViewById(id).isEnabled());
        instrumentation.runOnMainSync(() -> assertTrue(screen.findViewById(id).performClick()));
    }
    private TextView field(int id) { return screen.findViewById(id); }
    private void state(String expected) throws Exception {
        await("reminder " + expected, () -> screen.findViewById(R.id.reminder_status) != null && field(R.id.reminder_status).getText().toString().equals(expected)
            && screen.findViewById(R.id.reminder_read_action).isEnabled());
    }
    private void capture(String name) throws Exception {
        instrumentation.waitForIdleSync();
        Bitmap bitmap = instrumentation.getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        File file = new File(instrumentation.getTargetContext().getExternalFilesDir(null), "reminder-" + name + ".png");
        try (FileOutputStream out = new FileOutputStream(file)) { bitmap.compress(Bitmap.CompressFormat.PNG, 100, out); }
        bitmap.recycle();
        try (InputStream copy = new android.os.ParcelFileDescriptor.AutoCloseInputStream(instrumentation.getUiAutomation()
                .executeShellCommand("cp " + file.getAbsolutePath() + " /sdcard/Download/" + file.getName()))) {
            byte[] buffer = new byte[256]; while (copy.read(buffer) != -1) { }
        }
    }
    @Test public void sendsReceivesAndPersistsReadState() throws Exception {
        String suffix = UUID.randomUUID().toString().replace("-", "");
        String aliceEmail = "alice-reminder-" + suffix + "@usc.edu", bobEmail = "bob-reminder-" + suffix + "@usc.edu";
        long numeric = Math.floorMod(UUID.randomUUID().getMostSignificantBits(), 8_000_000_000L);
        ok(services.auth()::signOut);
        User alice = this.<MutationResult<User>>ok(cb -> services.auth().register(aliceEmail, "demo-password",
            new ProfileDraft("Alice", String.format(Locale.ROOT, "%010d", numeric)), UUID.randomUUID().toString(), cb)).value();
        ok(services.auth()::signOut);
        User bob = this.<MutationResult<User>>ok(cb -> services.auth().register(bobEmail, "demo-password",
            new ProfileDraft("Bob", String.format(Locale.ROOT, "%010d", numeric + 1)), UUID.randomUUID().toString(), cb)).value();
        ok(services.auth()::signOut);
        this.<Session>ok(cb -> services.auth().signIn(aliceEmail, "demo-password", cb));
        Group group = this.<MutationResult<Group>>ok(cb -> services.groups().createGroup(new GroupDraft("Reminder demo apartment", null), UUID.randomUUID().toString(), cb)).value();
        this.<MutationResult<Group>>ok(cb -> services.groups().addMember(group.groupId(), 1, bobEmail, UUID.randomUUID().toString(), cb));
        ExpenseDraft draft = new ExpenseDraft("Shared dinner", 5000, alice.uid(), List.of(alice.uid(), bob.uid()), SplitMethod.EQUAL, Category.FOOD, null, List.of());
        this.<MutationResult<Expense>>ok(cb -> services.expenses().createExpense(group.groupId(), 2, draft, LocalDate.now(), UUID.randomUUID().toString(), cb));
        launch(BalancesScreen.class, group.groupId());
        await("Alice receives 25", () -> field(R.id.balances_receive_amount).getText().toString().equals("$25.00") && screen.findViewById(R.id.balance_send_reminder).isShown());
        capture("send"); click(R.id.balance_send_reminder);
        await("confirmation dialog", () -> {
            var root = instrumentation.getUiAutomation().getRootInActiveWindow();
            if (root == null) return false;
            var buttons = root.findAccessibilityNodeInfosByViewId("android:id/button1");
            return !buttons.isEmpty() && buttons.get(0).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK);
        });
        await("send confirmation", () -> field(R.id.feature_message).getText().toString().equals("Reminder sent."));
        ReadResult<List<PaymentReminder>> aliceInbox = ok(services.reminders()::received); assertTrue(aliceInbox.value().isEmpty());
        ok(services.auth()::signOut);
        this.<Session>ok(cb -> services.auth().signIn(bobEmail, "demo-password", cb));
        launch(GroupListScreen.class, null); click(R.id.groups_reminders); activity(RemindersScreen.class); state("Unread");
        instrumentation.runOnMainSync(() -> {
            assertEquals("Alice", field(R.id.reminder_sender).getText().toString());
            assertEquals("Group: Reminder demo apartment", field(R.id.reminder_group).getText().toString());
            assertEquals("Amount when sent: $25.00", field(R.id.reminder_amount).getText().toString());
        });
        capture("unread"); click(R.id.reminder_read_action); state("Read"); capture("read");
        Activity prior = screen; instrumentation.runOnMainSync(prior::recreate);
        await("Activity recreated", () -> !ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).contains(prior));
        activity(RemindersScreen.class); state("Read");
        ok(services.auth()::signOut); this.<Session>ok(cb -> services.auth().signIn(bobEmail, "demo-password", cb));
        launch(GroupListScreen.class, null); click(R.id.groups_reminders); activity(RemindersScreen.class); state("Read");
        click(R.id.reminder_read_action); state("Unread");
        ReadResult<List<PaymentReminder>> persisted = ok(services.reminders()::received);
        assertEquals(1, persisted.value().size()); assertFalse(persisted.value().get(0).isRead());
        ReadResult<LedgerSnapshot> ledger = ok(cb -> services.expenses().getLedger(group.groupId(), ReadPolicy.FRESH, cb));
        assertEquals(3, ledger.value().revision()); assertEquals(1, ledger.value().expenses().size()); assertTrue(ledger.value().settlements().isEmpty());
        launch(BalancesScreen.class, group.groupId());
        await("Bob owes 25", () -> field(R.id.balances_owe_amount).getText().toString().equals("$25.00"));
        instrumentation.runOnMainSync(() -> assertEquals(View.GONE, screen.findViewById(R.id.balance_send_reminder).getVisibility()));
        launch(GroupListScreen.class, null); click(R.id.groups_reminders); activity(RemindersScreen.class); state("Unread");
        // Leave Bob's demo inbox open for inspection and a separate force-stop/relaunch persistence check.
    }
}
