package CamNecT.server.domain.alumni.service;

import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class InMemoryAlumniVisitStoreTest {
    @Test
    void rotatingOnAnIdleFirstPageKeepsScrollingAndOtherViewersIndependent() {
        var clock = mock(Clock.class);
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        var start = Instant.parse("2026-12-06T01:00:00Z");
        when(clock.instant()).thenReturn(start);
        var visits = new InMemoryAlumniVisitStore(clock);
        var first = visits.visitStart(1, true);
        visits.visitStart(2, true);

        when(clock.instant()).thenReturn(start.plus(Duration.ofHours(1)));
        assertThat(visits.visitStart(1, false)).isEqualTo(first);
        assertThat(visits.visitStart(2, true)).isAfter(first);

        when(clock.instant()).thenReturn(start.plus(Duration.ofHours(2)).minusSeconds(1));
        assertThat(visits.visitStart(1, true)).isEqualTo(first);
        when(clock.instant()).thenReturn(start.plus(Duration.ofHours(3)).minusSeconds(1));
        assertThat(visits.visitStart(1, true)).isAfter(first);
    }
}
