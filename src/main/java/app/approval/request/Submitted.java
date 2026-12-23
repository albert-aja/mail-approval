package app.approval.request;

/** created is false when an identical request with the same application reference already existed. */
public record Submitted(Request request, boolean created) {
}
