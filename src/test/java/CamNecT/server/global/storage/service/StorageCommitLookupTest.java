package CamNecT.server.global.storage.service;

import CamNecT.server.domain.activity.model.external_activity.ExternalActivity;
import CamNecT.server.domain.activity.repository.external_activity.ExternalActivityRepository;
import CamNecT.server.global.storage.model.UploadTicket;
import CamNecT.server.global.storage.repository.UploadTicketRepository;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.transaction.support.TransactionSynchronization.*;

class StorageCommitLookupTest {
    private final UploadTicketRepository tickets = mock(UploadTicketRepository.class);
    private final ExternalActivityRepository activities = mock(ExternalActivityRepository.class);
    private final StorageCommitLookup lookup = new StorageCommitLookup(tickets, activities);

    @Test
    void reconcilesOnlyWhenTheLockedTicketStillConfirmsEitherVersion() {
        var ticket = mock(UploadTicket.class);
        when(tickets.findByIdForUpdate(1L)).thenReturn(Optional.of(ticket));
        when(ticket.getStorageKey()).thenReturn("before", "after", "replacement");
        assertThat(lookup.upload(1L, "before", "after")).isEqualTo(STATUS_ROLLED_BACK);
        assertThat(lookup.upload(1L, "before", "after")).isEqualTo(STATUS_COMMITTED);
        assertThat(lookup.upload(1L, "before", "after")).isEqualTo(STATUS_UNKNOWN);
        assertThat(lookup.upload(2L, "before", "after")).isEqualTo(STATUS_UNKNOWN);
    }

    @Test
    void reconcilesAnExistingThumbnailAndKeepsBothObjectsForAnUncertainOwner() {
        var activity = mock(ExternalActivity.class);
        when(activities.findByIdForUpdate(1L)).thenReturn(Optional.of(activity));
        when(activity.getThumbnailKey()).thenReturn("before", "after", "replacement");
        assertThat(lookup.thumbnail(1L, "before", "after")).isEqualTo(STATUS_ROLLED_BACK);
        assertThat(lookup.thumbnail(1L, "before", "after")).isEqualTo(STATUS_COMMITTED);
        assertThat(lookup.thumbnail(1L, "before", "after")).isEqualTo(STATUS_UNKNOWN);
        assertThat(lookup.thumbnail(2L, "before", "after")).isEqualTo(STATUS_UNKNOWN);
    }
}
