package CamNecT.server.domain.verification.document.event;

import jakarta.mail.internet.AddressException;
import org.eclipse.angus.mail.smtp.SMTPAddressFailedException;
import org.springframework.mail.MailSendException;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

final class PermanentRecipientFailure {
    private PermanentRecipientFailure() {}

    static boolean matches(Throwable failure) {
        var pending = new ArrayDeque<Throwable>();
        Set<Throwable> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        pending.add(failure);
        while (!pending.isEmpty()) {
            Throwable current = pending.remove();
            if (!seen.add(current)) continue;
            if (current instanceof AddressException) return true;
            if (current instanceof SMTPAddressFailedException address && address.getReturnCode() >= 500
                    && address.getReturnCode() < 600) return true;
            if (current.getCause() != null) pending.add(current.getCause());
            if (current instanceof MailSendException send) Collections.addAll(pending, send.getMessageExceptions());
            if (current instanceof jakarta.mail.MessagingException mail && mail.getNextException() != null) {
                pending.add(mail.getNextException());
            }
        }
        return false;
    }
}
