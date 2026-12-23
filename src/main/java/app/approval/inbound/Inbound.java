package app.approval.inbound;

import com.baomidou.mybatisplus.annotation.*;
import lombok.Data;

import java.time.Instant;

@Data
@TableName("inbound")
public class Inbound {
    @TableId(type = IdType.AUTO)
    private Long id;
    private String mailbox;
    private String sourceId;
    private String sender;
    private String subject;
    private String state;
    private String reason;
    private Boolean unverified;
    private Boolean labelPending;
    @TableField(insertStrategy = FieldStrategy.NEVER, updateStrategy = FieldStrategy.NEVER)
    private Instant at;
}
