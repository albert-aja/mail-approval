package app.mailbridge.store;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.Instant;

@Data
@TableName("mail_audit")
public class MailAudit {
    @TableId(type = IdType.AUTO)
    private Long id;
    private Long messageId;
    private String fromState;
    private String toState;
    private String detail;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant at;
}
