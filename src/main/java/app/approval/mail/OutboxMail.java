package app.approval.mail;

import com.baomidou.mybatisplus.annotation.*;
import com.fasterxml.jackson.annotation.JsonIgnore;
import lombok.Data;

import java.time.Instant;

@Data
@TableName("outbox")
public class OutboxMail {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String kind;
    private String recipient;
    private String subject;
    /** Bodies carry approval references, so no API returns them and they are cleared once sent. */
    @JsonIgnore
    private String bodyText;
    @JsonIgnore
    private String bodyHtml;
    @TableField(insertStrategy = FieldStrategy.NEVER)
    private String state;
    @TableField(insertStrategy = FieldStrategy.NEVER)
    private Integer attempts;
    @TableField(insertStrategy = FieldStrategy.NEVER)
    private Instant nextAttemptAt;
    @TableField(insertStrategy = FieldStrategy.NEVER)
    private Instant leaseUntil;
    private Long requestId;
}
