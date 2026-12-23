package app.approval.directory;

import app.approval.ApiException;
import app.approval.Tokens;
import app.approval.config.ApprovalProperties;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.net.URI;
import java.util.*;
import java.util.regex.Pattern;

/** Users, calling applications, request types and the rules that pick approvers. */
@Service
public class DirectoryService {

    private static final Pattern EMAIL = Pattern.compile("[^@\\s,;<>\"]+@[^@\\s,;<>\"]+\\.[^@\\s,;<>\"]+");

    private final UserMapper users;
    private final ApplicationMapper applications;
    private final RequestTypeMapper types;
    private final RuleMapper rules;
    private final RuleLevelMapper levels;

    private final List<String> senderDomains;

    DirectoryService(UserMapper users, ApplicationMapper applications, RequestTypeMapper types,
                     RuleMapper rules, RuleLevelMapper levels, ApprovalProperties properties) {
        this.senderDomains = properties.sender().allowedDomains().stream()
                .map(d -> d.trim().toLowerCase(Locale.ROOT)).toList();
        this.users = users;
        this.applications = applications;
        this.types = types;
        this.rules = rules;
        this.levels = levels;
    }

    public User createUser(String email, String name, boolean admin) {
        String address = normalise(email);
        if (!EMAIL.matcher(address).matches()) {
            throw ApiException.invalid("Not an email address");
        }
        User user = new User();
        user.setEmail(address);
        user.setName(required(name, "name"));
        user.setAdmin(admin);
        user.setActive(true);
        try {
            users.insert(user);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("A user with this address exists");
        }
        return user;
    }

    public Optional<User> findUser(String email) {
        return Optional.ofNullable(users.selectOne(
                new LambdaQueryWrapper<User>().eq(User::getEmail, normalise(email))));
    }

    public Optional<User> activeUser(String email) {
        return findUser(email).filter(User::getActive);
    }

    public Optional<User> user(long id) {
        return Optional.ofNullable(users.selectById(id));
    }

    public List<User> users() {
        return users.selectList(new LambdaQueryWrapper<User>().orderByAsc(User::getEmail));
    }

    /** Returns the pending requests that were waiting on this user, so someone can act on them. */
    @Transactional
    public List<Long> deactivate(long userId) {
        User user = user(userId).orElseThrow(ApiException::notFound);
        user.setActive(false);
        users.updateById(user);
        return users.requestsWaitingOn(userId);
    }

    /** Whether a reply from this address can ever be accepted. */
    public boolean canReply(String email) {
        return senderDomains.contains(email.substring(email.lastIndexOf('@') + 1));
    }

    public void activate(long userId) {
        User user = user(userId).orElseThrow(ApiException::notFound);
        user.setActive(true);
        users.updateById(user);
    }

    public List<Application> applications() {
        return applications.selectList(new LambdaQueryWrapper<Application>().orderByAsc(Application::getId));
    }

    public ApplicationCreated rotateSecret(long applicationId) {
        Application application = application(applicationId).orElseThrow(ApiException::notFound);
        String secret = Tokens.random(32);
        application.setSecretHash(Tokens.hash(secret));
        applications.updateById(application);
        return new ApplicationCreated(applicationId, application.getClientId(), secret);
    }

    public void deactivateApplication(long applicationId) {
        Application application = application(applicationId).orElseThrow(ApiException::notFound);
        application.setActive(false);
        applications.updateById(application);
    }

    public List<Rule> rules() {
        return rules.selectList(new LambdaQueryWrapper<Rule>().orderByAsc(Rule::getId));
    }

    /** Requests already submitted keep the levels they copied. */
    public void deactivateRule(long ruleId) {
        Rule rule = Optional.ofNullable(rules.selectById(ruleId)).orElseThrow(ApiException::notFound);
        rule.setActive(false);
        rules.updateById(rule);
    }

    public long createType(String code, String name) {
        RequestType type = new RequestType();
        type.setCode(required(code, "code"));
        type.setName(required(name, "name"));
        try {
            types.insert(type);
        } catch (DuplicateKeyException e) {
            throw ApiException.conflict("A request type with this code exists");
        }
        return type.getId();
    }

    public Optional<RequestType> type(String code) {
        return Optional.ofNullable(types.selectOne(new LambdaQueryWrapper<RequestType>().eq(RequestType::getCode, code)));
    }

    public Optional<RequestType> type(long id) {
        return Optional.ofNullable(types.selectById(id));
    }

    public List<RequestType> types() {
        return types.selectList(new LambdaQueryWrapper<RequestType>().orderByAsc(RequestType::getCode));
    }

    @Transactional
    public ApplicationCreated createApplication(String name, List<String> typeCodes, URI callbackUrl) {
        Application application = new Application();
        application.setName(required(name, "name"));
        application.setClientId("app-" + Tokens.random(9));
        String secret = Tokens.random(32);
        application.setSecretHash(Tokens.hash(secret));
        application.setCallbackUrl(callbackUrl == null ? null : callbackUrl.toString());
        application.setActive(true);
        applications.insert(application);
        for (String code : typeCodes == null ? List.<String>of() : typeCodes) {
            applications.allow(application.getId(), requireType(code).getId());
        }
        return new ApplicationCreated(application.getId(), application.getClientId(), secret);
    }

    public Optional<Application> authenticate(String clientId, String secret) {
        if (clientId == null || secret == null) {
            return Optional.empty();
        }
        return Optional.ofNullable(applications.selectOne(
                        new LambdaQueryWrapper<Application>().eq(Application::getClientId, clientId)))
                .filter(a -> a.getActive() && Tokens.same(a.getSecretHash(), Tokens.hash(secret)));
    }

    public Optional<Application> application(long id) {
        return Optional.ofNullable(applications.selectById(id));
    }

    public boolean mayUse(long applicationId, long typeId) {
        return applications.allowed(applicationId, typeId) > 0;
    }

    @Transactional
    public long createRule(RuleSpec spec) {
        RequestType type = requireType(spec.type());
        String currency = currency(spec.currency());
        BigDecimal min = spec.min();
        if (currency == null && (min != null || spec.max() != null)) {
            throw ApiException.invalid("Amount limits need a currency");
        }
        if (currency != null) {
            min = min == null ? BigDecimal.ZERO : min;
            if (spec.max() != null && spec.max().compareTo(min) <= 0) {
                throw ApiException.invalid("max must be greater than min");
            }
        }
        List<List<Long>> approvers = approvers(spec.levels());
        types.lock(type.getId());
        for (Rule other : activeRules(type.getId())) {
            boolean mixed = currency == null || other.getCurrency() == null;
            boolean overlap = !mixed && other.getCurrency().equals(currency)
                    && below(min, other.getMaxAmount()) && below(other.getMinAmount(), spec.max());
            if (mixed || overlap) {
                throw ApiException.conflict("This overlaps rule " + other.getId());
            }
        }
        Rule rule = new Rule();
        rule.setTypeId(type.getId());
        rule.setCurrency(currency);
        rule.setMinAmount(min);
        rule.setMaxAmount(spec.max());
        rule.setActive(true);
        rules.insert(rule);
        for (int level = 0; level < approvers.size(); level++) {
            for (Long userId : approvers.get(level)) {
                RuleLevel row = new RuleLevel();
                row.setRuleId(rule.getId());
                row.setLevel(level + 1);
                row.setUserId(userId);
                levels.insert(row);
            }
        }
        return rule.getId();
    }

    /** Approver ids per level for a request. Refused unless exactly one rule applies. */
    public List<List<Long>> levelsFor(long typeId, BigDecimal amount, String currency) {
        String code = currency(currency);
        List<Rule> matching = activeRules(typeId).stream().filter(r -> r.getCurrency() == null
                || (amount != null && r.getCurrency().equals(code) && amount.compareTo(r.getMinAmount()) >= 0
                && below(amount, r.getMaxAmount()))).toList();
        if (matching.size() != 1) {
            throw ApiException.invalid(matching.isEmpty()
                    ? "No approval rule covers this request type, amount and currency"
                    : "More than one approval rule covers this request");
        }
        Map<Integer, List<Long>> byLevel = new TreeMap<>();
        levels.selectList(new LambdaQueryWrapper<RuleLevel>().eq(RuleLevel::getRuleId, matching.getFirst().getId())
                        .orderByAsc(RuleLevel::getLevel, RuleLevel::getUserId))
                .forEach(l -> byLevel.computeIfAbsent(l.getLevel(), k -> new ArrayList<>()).add(l.getUserId()));
        return List.copyOf(byLevel.values());
    }

    private List<Rule> activeRules(long typeId) {
        return rules.selectList(new LambdaQueryWrapper<Rule>().eq(Rule::getTypeId, typeId).eq(Rule::getActive, true));
    }

    private List<List<Long>> approvers(List<List<String>> levelsOfEmails) {
        if (levelsOfEmails == null || levelsOfEmails.isEmpty()) {
            throw ApiException.invalid("A rule needs at least one level");
        }
        return levelsOfEmails.stream().map(level -> {
            if (level == null || level.isEmpty()) {
                throw ApiException.invalid("Every level needs an approver");
            }
            return level.stream().map(email -> {
                User user = activeUser(email)
                        .orElseThrow(() -> ApiException.invalid("Unknown or inactive approver: " + email));
                if (!canReply(user.getEmail())) {
                    throw ApiException.invalid("Replies from this domain would be refused: " + email);
                }
                return user.getId();
            }).distinct().toList();
        }).toList();
    }

    private RequestType requireType(String code) {
        return type(code).orElseThrow(() -> ApiException.invalid("Unknown request type: " + code));
    }

    /** value < limit, where no limit means unbounded. */
    private static boolean below(BigDecimal value, BigDecimal limit) {
        return limit == null || value.compareTo(limit) < 0;
    }

    public static String currency(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String code = value.trim().toUpperCase(Locale.ROOT);
        if (!code.matches("[A-Z]{3}")) {
            throw ApiException.invalid("Currency must be a three-letter code");
        }
        return code;
    }

    private static String normalise(String email) {
        return email == null ? "" : email.trim().toLowerCase(Locale.ROOT);
    }

    private static String required(String value, String field) {
        if (value == null || value.isBlank()) {
            throw ApiException.invalid(field + " is required");
        }
        return value.trim();
    }
}
