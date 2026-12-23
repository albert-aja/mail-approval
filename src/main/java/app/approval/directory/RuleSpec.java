package app.approval.directory;

import java.math.BigDecimal;
import java.util.List;

/** levels: approver addresses, one inner list per level. Without a currency the rule ignores amounts. */
public record RuleSpec(String type, String currency, BigDecimal min, BigDecimal max, List<List<String>> levels) {
}
