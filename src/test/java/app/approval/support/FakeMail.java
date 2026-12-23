package app.approval.support;

import app.approval.mail.MailGone;
import app.approval.mail.MailSender;
import app.approval.mail.MailSource;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

import java.io.IOException;
import java.util.*;

public class FakeMail implements MailSource, MailSender {

    public final Map<String, byte[]> mails = new LinkedHashMap<>();
    public final Map<String, Set<String>> labels = new HashMap<>();
    public final Set<String> unreadable = new HashSet<>();
    public final List<byte[]> sent = new ArrayList<>();
    public final Set<String> gone = new HashSet<>();
    public boolean sendFails;
    public boolean labelFails;
    public boolean listFails;

    public void reset() {
        mails.clear();
        labels.clear();
        unreadable.clear();
        gone.clear();
        sent.clear();
        sendFails = false;
        labelFails = false;
        listFails = false;
    }

    public Set<String> labelsOf(String id) {
        return labels.getOrDefault(id, Set.of());
    }

    @Override
    public void send(byte[] rawMime) throws IOException {
        if (sendFails) {
            throw new IOException("send failed");
        }
        sent.add(rawMime);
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
        if (gone.contains(id)) {
            throw new MailGone(id);
        }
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
        labels.computeIfAbsent(id, k -> new HashSet<>()).remove(label);
    }

    @TestConfiguration
    public static class Config {
        @Bean
        FakeMail fakeMail() {
            return new FakeMail();
        }
    }
}
