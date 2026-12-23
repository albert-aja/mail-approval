package app.approval.directory;

/** The secret is returned once and only its hash is kept. */
public record ApplicationCreated(long id, String clientId, String secret) {
    @Override
    public String toString() {
        return "ApplicationCreated[" + clientId + "]";
    }
}
