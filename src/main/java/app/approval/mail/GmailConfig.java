package app.approval.mail;

import app.approval.config.ApprovalProperties;
import com.google.api.client.googleapis.javanet.GoogleNetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import com.google.api.services.gmail.Gmail;
import com.google.auth.http.HttpCredentialsAdapter;
import com.google.auth.oauth2.UserCredentials;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.io.IOException;
import java.security.GeneralSecurityException;

/** OAuth refresh token consented as the service mailbox, so the worker can reach that mailbox only. */
@Configuration
@ConditionalOnProperty(name = "approval.mail.source", havingValue = "gmail", matchIfMissing = true)
class GmailConfig {

    @Bean
    GmailMailSource gmailMailSource(ApprovalProperties properties) throws GeneralSecurityException, IOException {
        ApprovalProperties.Gmail config = properties.mail().gmail();
        if (blank(config.clientId()) || blank(config.clientSecret()) || blank(config.refreshToken())) {
            throw new IllegalStateException("approval.mail.gmail client-id, client-secret and refresh-token are required");
        }
        UserCredentials credentials = UserCredentials.newBuilder()
                .setClientId(config.clientId())
                .setClientSecret(config.clientSecret())
                .setRefreshToken(config.refreshToken())
                .build();
        Gmail gmail = new Gmail.Builder(GoogleNetHttpTransport.newTrustedTransport(),
                GsonFactory.getDefaultInstance(), new HttpCredentialsAdapter(credentials))
                .setApplicationName("mail-bridge").build();
        return new GmailMailSource(gmail, properties.mail());
    }

    private static boolean blank(String value) {
        return value == null || value.isBlank();
    }
}
