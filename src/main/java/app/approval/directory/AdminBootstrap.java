package app.approval.directory;

import app.approval.config.ApprovalProperties;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

/** Creates the configured administrators so there is someone to start with. */
@Component
class AdminBootstrap implements ApplicationRunner {

    private final DirectoryService directory;
    private final ApprovalProperties properties;

    AdminBootstrap(DirectoryService directory, ApprovalProperties properties) {
        this.directory = directory;
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) {
        for (String email : properties.admin().emails()) {
            if (!email.isBlank() && directory.findUser(email).isEmpty()) {
                directory.createUser(email, email.split("@")[0].trim(), true);
            }
        }
    }
}
