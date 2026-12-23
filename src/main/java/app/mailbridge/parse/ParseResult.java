package app.mailbridge.parse;

/** approval is null exactly when failure is non-null. */
public record ParseResult(String rfcMessageId, String sender, String subject, Approval approval, String failure) {
}
