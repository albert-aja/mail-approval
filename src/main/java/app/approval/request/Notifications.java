package app.approval.request;

import app.approval.directory.User;

/** Called inside the transaction that makes the change, so a failure here undoes it. */
public interface Notifications {

    void approvalNeeded(Request request, User approver, String reference);

    void finished(Request request, User requester);

    /** A level opened with nobody able to decide it. */
    void stuck(Request request);
}
