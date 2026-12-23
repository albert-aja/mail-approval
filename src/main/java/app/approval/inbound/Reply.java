package app.approval.inbound;

/** failure is null exactly when approve and reference are set; requestId may be known either way. */
public record Reply(String sender, String subject, Boolean approve, Long requestId, String reference, String remarks,
                    String failure, boolean senderVerified, boolean auto) {
    @Override
    public String toString() {
        return "Reply[" + sender + "]";
    }
}
