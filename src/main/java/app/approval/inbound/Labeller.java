package app.approval.inbound;

import app.approval.config.ApprovalProperties;
import app.approval.mail.MailSource;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/** Labels handled mails, apart from handling them, so a label error never repeats a decision. */
@Slf4j
@Component
public class Labeller {

    private final MailSource source;
    private final InboundMapper inbound;
    private final ApprovalProperties.Mail config;

    Labeller(MailSource source, InboundMapper inbound, ApprovalProperties properties) {
        this.source = source;
        this.inbound = inbound;
        this.config = properties.mail();
    }

    public void apply() {
        for (Inbound row : inbound.selectList(new LambdaQueryWrapper<Inbound>()
                .eq(Inbound::getLabelPending, true).orderByDesc(Inbound::getId).last("limit 100"))) {
            try {
                source.addLabel(row.getSourceId(),
                        row.getState().equals("APPLIED") ? config.processedLabel() : config.errorLabel());
                Inbound done = new Inbound();
                done.setId(row.getId());
                done.setLabelPending(false);
                inbound.updateById(done);
            } catch (Exception e) {
                log.warn("Cannot label mail {}: {}", row.getId(), e.getClass().getSimpleName());
            }
        }
    }
}
