package app.mailbridge.store;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.Instant;

@Data
@TableName("mail_message")
public class MailMessage {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String mailbox;
    private String sourceId;
    private String rfcMessageId;
    private String sender;
    private String subject;
    private String applicationName;
    private String category;
    private String documentNo;
    private String action;
    private String additionalInfo;
    private String remarks;
    private State state;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String reason;
    private Integer attemptCount;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Instant nextAttemptAt;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private String leaseOwner;
    @TableField(updateStrategy = FieldStrategy.ALWAYS)
    private Instant leaseUntil;
    private Boolean labelPending;
    private Boolean clearErrorLabel;
    @Version
    private Integer version;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant createdAt;
    private Instant updatedAt;
}
