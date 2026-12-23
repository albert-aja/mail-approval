package app.approval.mail;

import app.approval.directory.User;
import app.approval.request.Notifications;
import app.approval.request.Request;
import org.springframework.stereotype.Component;

@Component
class LogNotifications implements Notifications {
    @Override
    public void approvalNeeded(Request request, User approver, String reference) {
    }

    @Override
    public void finished(Request request, User requester) {
    }
}
