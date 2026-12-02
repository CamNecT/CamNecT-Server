package CamNecT.server.global.notification.service;

import CamNecT.server.domain.users.repository.UserRepository;
import CamNecT.server.global.common.exception.CustomException;
import CamNecT.server.global.common.response.errorcode.ErrorCode;
import CamNecT.server.global.notification.dto.request.AdminAnnouncementRequest;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;

@Service
@RequiredArgsConstructor
public class AdminAnnouncementJobService {
    private static final int BATCH_SIZE = 500;
    private final NamedParameterJdbcTemplate jdbc;
    private final UserRepository users;
    private final AdminAnnouncementBatchService batches;
    private final TransactionTemplate transaction;
    private final ObjectMapper json;

    public long send(Long adminId, String key, AdminAnnouncementRequest request) {
        if (!key.matches("[A-Za-z0-9._:-]{1,128}")) throw new CustomException(ErrorCode.BAD_REQUEST);
        String job = hash((adminId + "/" + key).getBytes(StandardCharsets.UTF_8));
        var selected = request.targetType() == AdminAnnouncementRequest.TargetType.USERS
                ? request.targetUserIds().stream().distinct().sorted().toList() : List.<Long>of();
        String fingerprint = fingerprint(request, selected);
        transaction.executeWithoutResult(tx -> prepare(adminId, job, fingerprint, selected));
        Progress progress;
        do {
            progress = transaction.execute(tx -> dispatchNext(adminId, job, request));
        } while (!progress.complete());
        return progress.total();
    }

    private void prepare(Long adminId, String job, String fingerprint, List<Long> selected) {
        users.lockUserRow(adminId);
        var args = Map.of("job", job, "fingerprint", fingerprint);
        var existing = jdbc.queryForList("SELECT fingerprint FROM admin_announcement_jobs WHERE job_key = :job FOR UPDATE",
                args, String.class);
        if (!existing.isEmpty()) {
            if (!existing.getFirst().equals(fingerprint)) throw new CustomException(ErrorCode.CONFLICT);
            return;
        }
        jdbc.update("INSERT INTO admin_announcement_jobs(job_key, fingerprint, total) VALUES (:job, :fingerprint, 0)", args);
        String insert = """
                INSERT INTO admin_announcement_recipients(job_key, recipient_id, processed)
                SELECT :job, user_id, false FROM users WHERE status = 'ACTIVE'
                """;
        if (selected.isEmpty()) {
            jdbc.update(insert, args);
            return;
        }
        for (int start = 0; start < selected.size(); start += BATCH_SIZE) {
            var ids = selected.subList(start, Math.min(selected.size(), start + BATCH_SIZE));
            jdbc.update(insert + " AND user_id IN (:ids)", Map.of("job", job, "ids", ids));
        }
    }

    private record Progress(boolean complete, long total) {}
    private record Recipient(long id, boolean active) {}

    private Progress dispatchNext(Long adminId, String job, AdminAnnouncementRequest request) {
        var args = Map.of("job", job);
        long total = jdbc.queryForObject("SELECT total FROM admin_announcement_jobs WHERE job_key = :job FOR UPDATE",
                args, Long.class);
        var page = jdbc.query("""
                SELECT r.recipient_id, CASE WHEN u.status = 'ACTIVE' THEN 1 ELSE 0 END
                FROM admin_announcement_recipients r LEFT JOIN users u ON u.user_id = r.recipient_id
                WHERE r.job_key = :job AND r.processed = false ORDER BY r.recipient_id LIMIT 500
                """, args, (rs, n) -> new Recipient(rs.getLong(1), rs.getBoolean(2)));
        if (page.isEmpty()) return new Progress(true, total);
        var active = page.stream().filter(Recipient::active).map(Recipient::id).toList();
        long queued = active.isEmpty() ? 0L : batches.dispatch(adminId, request, active);
        var ids = page.stream().map(Recipient::id).toList();
        jdbc.update("UPDATE admin_announcement_recipients SET processed = true WHERE job_key = :job AND recipient_id IN (:ids)",
                Map.of("job", job, "ids", ids));
        jdbc.update("UPDATE admin_announcement_jobs SET total = total + :queued WHERE job_key = :job",
                Map.of("job", job, "queued", queued));
        return new Progress(page.size() < BATCH_SIZE, total + queued);
    }

    private String fingerprint(AdminAnnouncementRequest request, List<Long> selected) {
        try {
            String link = request.link() == null ? "" : request.link().trim();
            return hash(json.writeValueAsBytes(List.of(request.targetType().name(), request.message(), link, selected)));
        } catch (JsonProcessingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String hash(byte[] value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
