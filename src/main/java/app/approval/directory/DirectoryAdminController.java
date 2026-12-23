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
