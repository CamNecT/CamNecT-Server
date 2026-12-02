package CamNecT.server.global.storage.service;

import CamNecT.server.domain.activity.repository.external_activity.ExternalActivityRepository;
import CamNecT.server.global.storage.model.UploadTicket;
import CamNecT.server.global.storage.repository.UploadTicketRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Objects;

import static org.springframework.transaction.support.TransactionSynchronization.*;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.REQUIRES_NEW)
public class StorageCommitLookup {
    private final UploadTicketRepository tickets;
    private final ExternalActivityRepository activities;

    public int upload(Long ticketId, String before, String after) {
        return tickets.findByIdForUpdate(ticketId).map(UploadTicket::getStorageKey)
                .map(key -> outcome(key, before, after)).orElse(STATUS_UNKNOWN);
    }

    public int thumbnail(Long activityId, String before, String after) {
        return activities.findByIdForUpdate(activityId)
                .map(activity -> outcome(activity.getThumbnailKey(), before, after)).orElse(STATUS_UNKNOWN);
    }

    private int outcome(String current, String before, String after) {
        if (Objects.equals(before, after)) return STATUS_UNKNOWN;
        if (Objects.equals(current, after)) return STATUS_COMMITTED;
        if (Objects.equals(current, before)) return STATUS_ROLLED_BACK;
        return STATUS_UNKNOWN;
    }
}
