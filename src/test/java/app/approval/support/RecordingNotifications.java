package app.approval.support;

import app.approval.directory.User;
import app.approval.request.Notifications;
import app.approval.request.Request;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class RecordingNotifications implements Notifications {

    public record Asked(long requestId, String email, String reference) {
    }

    public final List<Asked> asked = Collections.synchronizedList(new ArrayList<>());
    public final List<String> finished = Collections.synchronizedList(new ArrayList<>());
    public final List<Long> stuck = Collections.synchronizedList(new ArrayList<>());
    public boolean fails;

    @Override
    public void approvalNeeded(Request request, User approver, String reference) {
        if (fails) {
            throw new IllegalStateException("cannot notify");
        }
        asked.add(new Asked(request.getId(), approver.getEmail(), reference));
    }

    @Override
    public void finished(Request request, User requester) {
        finished.add(request.getState() + " " + requester.getEmail());
    }

    @Override
    public void stuck(Request request) {
        stuck.add(request.getId());
    }

    public String referenceFor(String email) {
        return asked.stream().filter(a -> a.email().equals(email)).reduce((x, y) -> y).orElseThrow().reference();
    }
}
