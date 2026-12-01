package edu.usc.splitsmart.presentation.reminders;

import android.os.Bundle;
import android.view.View;
import android.widget.*;
import androidx.lifecycle.*;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.*;
import edu.usc.splitsmart.R;
import edu.usc.splitsmart.domain.model.*;
import edu.usc.splitsmart.presentation.common.*;

public final class RemindersScreen extends ProtectedScreen {
    private RemindersViewModel model;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state); screen(R.layout.screen_reminders);
        androidx.core.view.ViewCompat.setAccessibilityHeading(findViewById(R.id.reminders_heading), true);
        model = new ViewModelProvider(this, new FeatureFactory(this, null,
            saved -> new RemindersViewModel(saved, services().reminders()))).get(RemindersViewModel.class);
        bind(model, R.id.reminders_refresh);
        model.rows.observe(this, rows -> render());
        model.loaded.observe(this, loaded -> render());
        model.busy.observe(this, busy -> render());
        findViewById(R.id.reminders_refresh).setOnClickListener(v -> model.refresh());
        findViewById(R.id.identity_retry).setOnClickListener(v -> model.retry());
        protect();
    }
    private void render() {
        List<PaymentReminder> rows = model.rows.getValue();
        LinearLayout host = findViewById(R.id.reminders_rows); host.removeAllViews();
        show(R.id.reminders_empty, Boolean.TRUE.equals(model.loaded.getValue()) && rows != null && rows.isEmpty());
        if (rows == null) return;
        for (PaymentReminder reminder : rows) {
            View row = getLayoutInflater().inflate(R.layout.row_reminder, host, false);
            String amount = NumberFormat.getCurrencyInstance(Locale.US).format(BigDecimal.valueOf(reminder.amountCents(), 2));
            ((TextView) row.findViewById(R.id.reminder_sender)).setText(reminder.senderName());
            ((TextView) row.findViewById(R.id.reminder_group)).setText(getString(R.string.reminder_group, reminder.groupName()));
            ((TextView) row.findViewById(R.id.reminder_amount)).setText(getString(R.string.reminder_amount, amount));
            ((TextView) row.findViewById(R.id.reminder_date)).setText(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM)
                .withLocale(Locale.getDefault()).withZone(ZoneId.systemDefault()).format(reminder.createdAt()));
            ((TextView) row.findViewById(R.id.reminder_status)).setText(reminder.isRead() ? R.string.reminder_read : R.string.reminder_unread);
            Button action = row.findViewById(R.id.reminder_read_action);
            action.setText(reminder.isRead() ? R.string.reminder_mark_unread : R.string.reminder_mark_read);
            action.setContentDescription(getString(reminder.isRead() ? R.string.reminder_unread_accessibility : R.string.reminder_read_accessibility,
                reminder.senderName(), reminder.groupName()));
            action.setEnabled(!model.isBusy() && !model.pending());
            action.setOnClickListener(v -> model.setRead(reminder)); host.addView(row);
        }
    }
    @Override protected void onAuthorized(User user) {
        if (getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) model.activate(user.uid());
    }
    @Override protected void onPause() { super.onPause(); if (model != null) model.pause(); }
    @Override protected void onAccessLost() {
        if (model == null) return;
        var access = session.access.getValue();
        if (access != null && (access.signedOut() || access.incomplete())) model.clear();
        else model.hide();
    }
}
