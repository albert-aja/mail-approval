package app.mailbridge.parse;

public record Approval(String applicationName, String category, String documentNo, String action,
                       String additionalInfo, String remarks, String senderAddress) {
}
