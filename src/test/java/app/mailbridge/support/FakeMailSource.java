package app.mailbridge.support;

import app.mailbridge.source.MailSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class FakeMailSource implements MailSource {

    public final Map<String, byte[]> mails = new LinkedHashMap<>();
    public final Map<String, Set<String>> labels = new HashMap<>();
    public final Set<String> unreadable = new HashSet<>();
    public boolean labelFails;
    public boolean listFails;

    public void add(String id, String subject) {
        mails.put(id, ("""
                Received: from out.example.com by mx.google.com with ESMTPS id x1
                Authentication-Results: mx.google.com; dmarc=pass header.from=example.com
                From: a@example.com
                Subject: %s
                Content-Type: text/plain; charset=utf-8

                fine
                """.formatted(subject)).replace("\n", "\r\n").getBytes(StandardCharsets.UTF_8));
    }

    public void reset() {
        mails.clear();
        labels.clear();
        unreadable.clear();
        labelFails = false;
        listFails = false;
    }

    public Set<String> labelsOf(String id) {
        return labels.getOrDefault(id, Set.of());
    }

    @Override
    public List<String> listCandidates() throws IOException {
        if (listFails) {
            throw new IOException("token expired");
        }
        return List.copyOf(mails.keySet());
    }

    @Override
    public byte[] fetchRaw(String id) throws IOException {
        if (unreadable.contains(id)) {
            throw new IOException("cannot fetch");
        }
        return mails.get(id);
    }

    @Override
    public void addLabel(String id, String label) throws IOException {
        if (labelFails) {
            throw new IOException("label failed");
        }
        labels.computeIfAbsent(id, k -> new HashSet<>()).add(label);
    }

    @Override
    public void removeLabel(String id, String label) throws IOException {
        if (labelFails) {
            throw new IOException("label failed");
        }
        labels.computeIfAbsent(id, k -> new HashSet<>()).remove(label);
    }

    @TestConfiguration
    public static class Config {
        @Bean
        FakeMailSource mailSource() {
            return new FakeMailSource();
        }
    }
}
