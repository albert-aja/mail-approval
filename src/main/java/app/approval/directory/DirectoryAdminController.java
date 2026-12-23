package app.approval.directory;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.net.URI;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/admin")
class DirectoryAdminController {

    record NewUser(String email, String name, boolean admin) {
    }

    record NewType(String code, String name) {
    }

    record NewApplication(String name, List<String> types, URI callbackUrl) {
    }

    private final DirectoryService directory;

    DirectoryAdminController(DirectoryService directory) {
        this.directory = directory;
    }

    @GetMapping("/users")
    List<User> users() {
        return directory.users();
    }

    @PostMapping("/users")
    @ResponseStatus(HttpStatus.CREATED)
    User createUser(@RequestBody NewUser body) {
        return directory.createUser(body.email(), body.name(), body.admin());
    }

    @PostMapping("/users/{id}/deactivate")
    Map<String, List<Long>> deactivate(@PathVariable long id) {
        return Map.of("waitingRequests", directory.deactivate(id));
    }

    @PostMapping("/users/{id}/activate")
    void activate(@PathVariable long id) {
        directory.activate(id);
    }

    @GetMapping("/applications")
    List<Application> applications() {
        return directory.applications();
    }

    @PostMapping("/applications/{id}/secret")
    ApplicationCreated rotateSecret(@PathVariable long id) {
        return directory.rotateSecret(id);
    }

    @PostMapping("/applications/{id}/deactivate")
    void deactivateApplication(@PathVariable long id) {
        directory.deactivateApplication(id);
    }

    @GetMapping("/rules")
    List<Rule> rules() {
        return directory.rules();
    }

    @PostMapping("/rules/{id}/deactivate")
    void deactivateRule(@PathVariable long id) {
        directory.deactivateRule(id);
    }

    @GetMapping("/types")
    List<RequestType> types() {
        return directory.types();
    }

    @PostMapping("/types")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> createType(@RequestBody NewType body) {
        return Map.of("id", directory.createType(body.code(), body.name()));
    }

    @PostMapping("/applications")
    @ResponseStatus(HttpStatus.CREATED)
    ApplicationCreated createApplication(@RequestBody NewApplication body) {
        return directory.createApplication(body.name(), body.types(), body.callbackUrl());
    }

    @PostMapping("/rules")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, Long> createRule(@RequestBody RuleSpec body) {
        return Map.of("id", directory.createRule(body));
    }
}
