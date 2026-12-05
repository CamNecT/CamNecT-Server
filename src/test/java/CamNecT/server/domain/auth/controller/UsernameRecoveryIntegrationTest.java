package CamNecT.server.domain.auth.controller;

import CamNecT.server.domain.auth.service.UsernameRecoveryDelivery;
import CamNecT.server.domain.auth.repository.UsernameRecoveryMailRepository;
import CamNecT.server.domain.users.model.Users;
import CamNecT.server.domain.users.model.UserStatus;
import CamNecT.server.domain.users.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.util.Map;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest(properties = "app.auth.username-recovery.initial-delay-ms=3600000")
@AutoConfigureMockMvc
@ActiveProfiles("test")
class UsernameRecoveryIntegrationTest {
    @Autowired MockMvc http;
    @Autowired ObjectMapper json;
    @Autowired UserRepository users;
    @Autowired UsernameRecoveryMailRepository queue;
    @Autowired UsernameRecoveryDelivery delivery;
    @MockitoBean JavaMailSenderImpl mail;

    @Test
    void identicalPublicResponsesAndOneDeliveryToRegisteredMailbox() throws Exception {
        String id = UUID.randomUUID().toString();
        String email = id + "@example.com";
        var user = users.saveAndFlush(Users.builder().name("Recovery").username(id).email(email)
                .passwordHash("test").status(UserStatus.ACTIVE).build());

        var accepted = request("Other", email);
        assertThat(queue.findById(user.getUserId())).isEmpty();
        assertThat(request("Recovery", email)).isEqualTo(accepted);
        assertThat(request("Recovery", email)).isEqualTo(accepted);
        assertThat(json.readTree(accepted)).isEqualTo(json.readTree("{\"accepted\":true}"));

        delivery.dispatch();
        delivery.dispatch();
        var sent = org.mockito.ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mail).send(sent.capture());
        assertThat(sent.getValue().getTo()).containsExactly(email);
        assertThat(sent.getValue().getText()).contains(id);
        assertThat(queue.findById(user.getUserId()).orElseThrow().isDelivered()).isTrue();
    }

    private String request(String name, String email) throws Exception {
        return http.perform(post("/api/auth/username/find").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsBytes(Map.of("name", name, "email", email))))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }
}
