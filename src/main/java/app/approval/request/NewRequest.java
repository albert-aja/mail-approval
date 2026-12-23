package app.approval.request;

import java.math.BigDecimal;

/** applicationId and appReference are null for requests not sent by an application. */
public record NewRequest(String typeCode, String title, String details, BigDecimal amount, String currency,
                         String requesterEmail, Long applicationId, String appReference) {
}
