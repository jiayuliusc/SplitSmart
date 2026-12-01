package edu.usc.splitsmart.domain.calculation;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import edu.usc.splitsmart.domain.model.RecurrenceFrequency;
import org.junit.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

public final class RecurringScheduleTest {
    @Test public void previewsSharedCalendarCases() throws Exception {
        try (var reader = new InputStreamReader(getClass().getResourceAsStream("/recurring-fixtures.json"),
                StandardCharsets.UTF_8)) {
            JsonObject fixtures = JsonParser.parseReader(reader).getAsJsonObject();
            for (var value : fixtures.getAsJsonArray("dateCases")) {
                var fixture = value.getAsJsonObject();
                var anchor = LocalDate.parse(fixture.get("anchorDate").getAsString());
                var frequency = RecurrenceFrequency.valueOf(fixture.get("frequency").getAsString());
                List<LocalDate> dates = new ArrayList<>();
                fixture.getAsJsonArray("dates").forEach(date -> dates.add(LocalDate.parse(date.getAsString())));
                assertEquals(dates, RecurringSchedule.preview(anchor, frequency));
            }
        }
    }

    @Test public void distantOccurrenceUsesOriginalAnchor() {
        assertEquals(LocalDate.of(2032, 2, 29),
                RecurringSchedule.dateAt(LocalDate.of(2024, 1, 31), RecurrenceFrequency.MONTHLY, 97));
    }

    @Test public void rejectsIndicesBeforeTheAnchor() {
        assertThrows(IllegalArgumentException.class,
                () -> RecurringSchedule.dateAt(LocalDate.of(2024, 1, 31), RecurrenceFrequency.MONTHLY, -1));
    }
}
