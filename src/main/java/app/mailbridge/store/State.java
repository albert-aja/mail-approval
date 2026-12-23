package app.mailbridge.store;

public enum State {
    RECEIVED, PARSE_FAILED, SENDING, RETRY_PENDING, BUSINESS_REJECTED, COMPLETED, DEAD_LETTER;

    /** States that need an operator. */
    public boolean isError() {
        return this == PARSE_FAILED || this == BUSINESS_REJECTED || this == DEAD_LETTER;
    }
}
