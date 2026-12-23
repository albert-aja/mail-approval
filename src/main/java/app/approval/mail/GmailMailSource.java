package app.approval.mail;

import app.approval.config.ApprovalProperties;
import com.google.api.client.http.HttpResponseException;
import com.google.api.services.gmail.Gmail;
import com.google.api.services.gmail.model.*;

import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public class GmailMailSource implements MailSource, MailSender {

    private static final String ME = "me";

    private final Gmail gmail;
    private final ApprovalProperties.Mail config;
    private final Map<String, String> labelIds = new ConcurrentHashMap<>();

    private volatile boolean accountChecked;

    public GmailMailSource(Gmail gmail, ApprovalProperties.Mail config) {
        this.gmail = gmail;
        this.config = config;
    }

    @Override
    public List<String> listCandidates() throws IOException {
        checkAccount();
        Instant window = Instant.now().minus(config.window());
        Instant after = window.isAfter(config.ingestNotBefore()) ? window : config.ingestNotBefore();
        String query = "-in:trash -in:sent -in:drafts after:" + after.getEpochSecond()
                + " -label:\"" + config.processedLabel() + "\" -label:\"" + config.errorLabel() + "\"";
        List<String> ids = new ArrayList<>();
        String page = null;
        do {
            ListMessagesResponse response = gmail.users().messages().list(ME)
                    .setQ(query).setIncludeSpamTrash(true).setPageToken(page).execute();
            if (response.getMessages() != null) {
                response.getMessages().forEach(m -> ids.add(m.getId()));
            }
            page = response.getNextPageToken();
        } while (page != null);
        return ids;
    }

    /** A token for another mailbox (QA's in production, say) must not be acted on. */
    private void checkAccount() throws IOException {
        if (accountChecked) {
            return;
        }
        String address = gmail.users().getProfile(ME).execute().getEmailAddress();
        if (!config.mailbox().equalsIgnoreCase(address)) {
            throw new IOException("The Gmail token belongs to a different account than approval.mail.mailbox");
        }
        accountChecked = true;
    }

    @Override
    public void send(byte[] rawMime) throws IOException {
        gmail.users().messages().send(ME, new Message().encodeRaw(rawMime)).execute();
    }

    @Override
    public byte[] fetchRaw(String sourceId) throws IOException {
        try {
            return gmail.users().messages().get(ME, sourceId).setFormat("raw").execute().decodeRaw();
        } catch (HttpResponseException e) {
            if (e.getStatusCode() == 404) {
                throw new MailGone(sourceId);
            }
            throw e;
        }
    }

    @Override
    public void addLabel(String sourceId, String label) throws IOException {
        String id = labelId(label);
        if (id == null) {
            id = gmail.users().labels().create(ME, new Label().setName(label)
                    .setLabelListVisibility("labelShow").setMessageListVisibility("show")).execute().getId();
            labelIds.put(label, id);
        }
        gmail.users().messages().modify(ME, sourceId, new ModifyMessageRequest().setAddLabelIds(List.of(id))).execute();
    }

    @Override
    public void removeLabel(String sourceId, String label) throws IOException {
        String id = labelId(label);
        if (id != null) {
            gmail.users().messages().modify(ME, sourceId,
                    new ModifyMessageRequest().setRemoveLabelIds(List.of(id))).execute();
        }
    }

    private String labelId(String name) throws IOException {
        String cached = labelIds.get(name);
        if (cached != null) {
            return cached;
        }
        List<Label> labels = gmail.users().labels().list(ME).execute().getLabels();
        if (labels != null) {
            labels.stream().filter(l -> name.equalsIgnoreCase(l.getName())).findFirst()
                    .ifPresent(l -> labelIds.put(name, l.getId()));
        }
        return labelIds.get(name);
    }
}
