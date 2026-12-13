package com.hbsisms.feature.production;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import org.junit.jupiter.api.Test;

class PreorderDueDatesTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 13);

    @Test
    void suggest_isOneDayBeforePromised() {
        assertThat(PreorderDueDates.suggest(TODAY.plusDays(2), TODAY)).isEqualTo(TODAY.plusDays(1));
    }

    @Test
    void suggest_promisedToday_isToday() {
        assertThat(PreorderDueDates.suggest(TODAY, TODAY)).isEqualTo(TODAY);
    }

    @Test
    void suggest_promisedPassedOrMissing_isNull() {
        assertThat(PreorderDueDates.suggest(TODAY.minusDays(1), TODAY)).isNull();
        assertThat(PreorderDueDates.suggest(null, TODAY)).isNull();
    }
}
