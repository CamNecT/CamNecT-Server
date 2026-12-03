package CamNecT.server.domain.verification.email.event;

import CamNecT.server.global.mail.EmailSender;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.context.event.EventListener;

@Component
@RequiredArgsConstructor
public class EmailVerificationMailListener {

    private final EmailSender emailSender;

    @EventListener
    public void on(EmailVerificationCodeIssuedEvent e) {
        emailSender.sendEmailVerificationCode(e.email(), e.code(), e.expiresMinutes(), e.purpose());
    }
}
